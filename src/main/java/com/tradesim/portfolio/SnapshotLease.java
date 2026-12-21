package com.tradesim.portfolio;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import lombok.RequiredArgsConstructor;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;

@Service
@RequiredArgsConstructor
public class SnapshotLease {
    private final JdbcTemplate db;
    private final PlatformTransactionManager manager;
    private final String owner=UUID.randomUUID().toString();
    @Value("${tradesim.snapshot.lease-seconds:90}") int seconds;
    public record Ticket(long id,LocalDate day,String owner,long token,long cursor,int attempts){}
    public static class Lost extends RuntimeException {}
    <T> T tx(Supplier<T> work){
        var template=new TransactionTemplate(manager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(s->work.get());
    }
    public Ticket claim(LocalDate day){
        return tx(()->{
            db.update("""
                insert into portfolio_snapshot_run(valuation_date) values(?)
                on duplicate key update id=id
                """,day);
            if(db.update("""
                update portfolio_snapshot_run set status='RUNNING',lease_owner=?,lease_expires_at=now()+interval ? second,
                heartbeat_at=now(6),fencing_token=fencing_token+1,attempt_count=attempt_count+1,
                candidate_account_count=if(cursor_account_id=0,0,candidate_account_count),
                success_count=if(cursor_account_id=0,0,success_count),
                failure_count=if(cursor_account_id=0,0,failure_count),
                waiting_market_count=if(cursor_account_id=0,0,waiting_market_count),
                skipped_count=if(cursor_account_id=0,0,skipped_count),
                error_summary=if(cursor_account_id=0,null,error_summary),
                started_at=now(),finished_at=null where valuation_date=? and (lease_owner is null or lease_expires_at<=now(6))
                """,owner,seconds,day)!=1)return null;
            return db.queryForObject("""
                select id,valuation_date,lease_owner,fencing_token,cursor_account_id,attempt_count
                from portfolio_snapshot_run where valuation_date=?
                """,(r,i)->new Ticket(r.getLong(1),day,owner,r.getLong(4),r.getLong(5),r.getInt(6)),day);
        });
    }
    static final String VALID=" where id=? and status='RUNNING' and lease_owner=? and fencing_token=? and lease_expires_at>now(6)";
    void guard(Ticket t){
        if(!owner.equals(t.owner) || db.queryForList("select id from portfolio_snapshot_run"+VALID+" for update",
                t.id,owner,t.token).isEmpty())throw new Lost();
        if(db.update("update portfolio_snapshot_run set heartbeat_at=now(6),lease_expires_at=now()+interval ? second"+VALID,
                seconds,t.id,owner,t.token)!=1)throw new Lost();
    }
    public void renew(Ticket t){tx(()->{guard(t);return null;});}
    void progress(Ticket t,long cursor,int success,int failure,int waiting,int skipped,String error){
        if(db.update("""
            update portfolio_snapshot_run set cursor_account_id=?,candidate_account_count=candidate_account_count+?,
            success_count=success_count+?,failure_count=failure_count+?,waiting_market_count=waiting_market_count+?,
            skipped_count=skipped_count+?,error_summary=coalesce(?,error_summary)
            """+VALID,cursor,success+failure+waiting+skipped,success,failure,waiting,skipped,error,t.id,owner,t.token)!=1)
            throw new Lost();
    }
    public void finish(Ticket t,String status,long cursor){
        if(db.update("""
            update portfolio_snapshot_run set status=case when ?<>'COMPLETE' then ?
              when failure_count>0 then 'FAILED' when waiting_market_count>0 then 'WAITING_DATA' else 'COMPLETE' end,
            cursor_account_id=?,lease_owner=null,lease_expires_at=null,
            finished_at=if(status in ('READY','WAITING_DATA'),null,now())
            """+VALID,status,status,cursor,t.id,owner,t.token)!=1)throw new Lost();
    }
}
