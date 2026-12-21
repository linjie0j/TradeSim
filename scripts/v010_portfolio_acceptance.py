"""Historical Phase 2 reproducer. Use phase21.py test for current acceptance."""
import json
import os
import sys
import uuid
from pathlib import Path

if __name__ == "__main__":
    raise SystemExit("Historical script. Use scripts/phase21.py test instead.")
import pymysql

ROOT = Path(__file__).resolve().parents[1]
OUT = Path(os.environ.get("TRADESIM_EVIDENCE_DIR", os.environ.get("TEMP", "."))) / "fixture-acceptance.json"
DB_PASSWORD = os.environ["DB_PASSWORD"]

def main():
    c = pymysql.connect(host="127.0.0.1", port=3306, user="root",
                        password=DB_PASSWORD, database="trade_sim_test",
                        cursorclass=pymysql.cursors.DictCursor,
                        autocommit=False)
    ids = {}
    results = {"reconcile": [], "probes": []}
    try:
        with c.cursor() as q:
            q.execute("SELECT DATABASE() db, @@port port, @@foreign_key_checks fk, @@sql_mode mode")
            identity = q.fetchone()
            if identity["db"] != "trade_sim_test" or identity["port"] != 3306 or identity["fk"] != 1:
                raise RuntimeError("database identity guard failed")

        def run(sql, args=()):
            with c.cursor() as q:
                q.execute(sql, args)
                return q.lastrowid

        run("INSERT INTO security(code,name,exchange,board,security_type,listing_status,current_st_status,st_status_date) VALUES('600000','Fixture A','SSE','MAIN','STOCK','LISTED','NORMAL','2026-01-01')")
        ids["security_a"] = run("SELECT id FROM security WHERE code='600000'")
        run("INSERT INTO security(code,name,exchange,board,security_type,listing_status,current_st_status,st_status_date) VALUES('000001','Fixture B','SZSE','MAIN','STOCK','LISTED','NORMAL','2026-01-01')")
        ids["security_b"] = run("SELECT id FROM security WHERE code='000001'")
        uid = run("INSERT INTO sys_user(username,password_hash,status) VALUES(%s,'dummy','DISABLED')",
                  ("pf" + uuid.uuid4().hex[:10],))
        aid = run("INSERT INTO trade_account(user_id,account_name) VALUES(%s,'Portfolio fixture')", (uid,))
        ids["user"] = uid
        ids["account"] = aid
        run("INSERT INTO fund_account(account_id,available_balance,frozen_balance) VALUES(%s,998995.00,0.00)", (aid,))
        run("INSERT INTO fund_flow(account_id,flow_type,amount,settlement_amount,balance_before,balance_after,request_id,accounting_event_at,frozen_before,frozen_after) VALUES(%s,'INIT',1000000.00,0,0,1000000,'INIT','2026-12-19 08:00:00',0,0)", (aid,))
        run("INSERT INTO trade_position(account_id,security_id,total_quantity,available_quantity,frozen_quantity,t1_locked_quantity,cost_amount) VALUES(%s,%s,100,100,0,0,1005)", (aid, ids["security_a"]))
        run("INSERT INTO market_sync_log(task_type,data_source,trigger_type,target_start_date,target_end_date,status,source_record_count,imported_count,rejected_count,filtered_count,started_at,finished_at) VALUES('DAILY_BAR','BAOSTOCK','MANUAL','2026-12-19','2026-12-19','SUCCESS',1,1,0,0,'2026-12-19 14:00:00','2026-12-19 15:00:00')")
        sync_id = run("SELECT id FROM market_sync_log ORDER BY id DESC LIMIT 1")
        run("INSERT INTO portfolio_snapshot_run(valuation_date,status,fencing_token,candidate_account_count,success_count,started_at,finished_at,created_at) VALUES('2026-12-19','COMPLETE',1,1,1,'2026-12-19 15:01:00','2026-12-19 15:02:00','2026-12-19 08:00:00')")
        run_id = run("SELECT id FROM portfolio_snapshot_run ORDER BY id DESC LIMIT 1")
        snap = run("""INSERT INTO account_asset_snapshot(account_id,snapshot_run_id,valuation_date,revision,is_current,valuation_status,
            available_balance,frozen_balance,cash_assets,total_market_value,known_market_value,total_assets,remaining_cost,
            realized_pnl,unrealized_pnl,total_pnl,net_capital,external_cash_flow,position_count,unpriced_position_count,
            valuation_cutoff_at,calculated_at,calculation_version,created_at)
            VALUES(%s,%s,'2026-12-19',1,1,'COMPLETE',998995,0,998995,1200,1200,1000195,1005,0,195,195,1000000,0,1,0,
            '2026-12-19 15:00:00','2026-12-19 15:02:00','v010.0','2026-12-19 08:00:00')""", (aid, run_id))
        run("""INSERT INTO position_valuation_snapshot(snapshot_id,account_id,security_id,total_quantity,sellable_quantity,
            frozen_quantity,locked_quantity,remaining_cost,valuation_status,valuation_price,price_date,price_lag_sessions,
            price_source,adjustment_flag,price_basis,market_value,unrealized_pnl,market_sync_log_id)
            VALUES(%s,%s,%s,100,100,0,0,1005,'COMPLETE',12,'2026-12-19',0,'fixture','3','UNADJUSTED',1200,195,%s)""",
            (snap, aid, ids["security_a"], sync_id))
        c.commit()

        queries = {
            "R10": "SELECT f.account_id FROM fund_account f LEFT JOIN (SELECT account_id,SUM(CASE WHEN flow_type IN ('INIT','DEPOSIT','WITHDRAW') THEN amount WHEN flow_type='BUY_SETTLEMENT' THEN -settlement_amount WHEN flow_type='SELL_SETTLEMENT' THEN settlement_amount ELSE 0 END) rebuilt FROM fund_flow GROUP BY account_id) r ON r.account_id=f.account_id WHERE r.rebuilt<>f.available_balance+f.frozen_balance",
            "R11": "SELECT p.snapshot_id FROM position_valuation_snapshot p WHERE p.market_value<>ROUND(p.total_quantity*p.valuation_price,4) OR p.unrealized_pnl<>p.market_value-p.remaining_cost",
            "R13": "SELECT p.snapshot_id FROM position_valuation_snapshot p WHERE p.unrealized_pnl<>p.market_value-p.remaining_cost",
            "R14": "SELECT id FROM account_asset_snapshot WHERE total_assets-net_capital<>realized_pnl+unrealized_pnl",
            "R15": "SELECT account_id,valuation_date FROM account_asset_snapshot GROUP BY account_id,valuation_date HAVING SUM(is_current)<>1",
            "R16": "SELECT s.id FROM account_asset_snapshot s LEFT JOIN trade_account a ON a.id=s.account_id WHERE a.id IS NULL"
        }
        for name, sql in queries.items():
            with c.cursor() as q:
                q.execute(sql)
                results["reconcile"].append({"name": name, "hitCount": len(q.fetchall())})

        with c.cursor() as q:
            q.execute("UPDATE account_asset_snapshot SET known_market_value=1201 WHERE id=%s", (snap,))
        c.commit()
        with c.cursor() as q:
            q.execute("""SELECT s.id FROM account_asset_snapshot s
                JOIN position_valuation_snapshot p ON p.snapshot_id=s.id
                WHERE s.id=%s GROUP BY s.id,s.known_market_value
                HAVING s.known_market_value<>SUM(p.market_value)""", (snap,))
            results["anomalyR11Hits"] = len(q.fetchall())
        with c.cursor() as q:
            q.execute("UPDATE account_asset_snapshot SET known_market_value=1200 WHERE id=%s", (snap,))
        c.commit()

        def probe(name, sql, args=()):
            c.begin()
            try:
                with c.cursor() as q:
                    q.execute(sql, args)
                c.rollback()
                results["probes"].append({"name": name, "result": "UNEXPECTED_PASS"})
            except Exception as e:
                c.rollback()
                results["probes"].append({"name": name, "result": "REJECTED", "mysqlError": e.args[0]})

        probe("duplicate_run", "INSERT INTO portfolio_snapshot_run(valuation_date) VALUES('2026-12-19')")
        probe("negative_detail_quantity", "INSERT INTO position_valuation_snapshot(snapshot_id,account_id,security_id,total_quantity,sellable_quantity,frozen_quantity,locked_quantity,remaining_cost,valuation_status,valuation_reason,price_basis) VALUES(%s,%s,%s,-1,0,0,0,0,'UNAVAILABLE','BAR_MISSING','UNKNOWN')", (snap, aid, ids["security_a"]))
        probe("duplicate_position", "INSERT INTO position_valuation_snapshot(snapshot_id,account_id,security_id,total_quantity,sellable_quantity,frozen_quantity,locked_quantity,remaining_cost,valuation_status,valuation_price,price_date,price_lag_sessions,price_source,adjustment_flag,price_basis,market_value,unrealized_pnl,market_sync_log_id) SELECT snapshot_id,account_id,security_id,total_quantity,sellable_quantity,frozen_quantity,locked_quantity,remaining_cost,valuation_status,valuation_price,price_date,price_lag_sessions,price_source,adjustment_flag,price_basis,market_value,unrealized_pnl,market_sync_log_id FROM position_valuation_snapshot WHERE id=%s", (1,))
        probe("buy_allocated_cost", "UPDATE trade_execution SET allocated_sell_cost=1 WHERE side='BUY'")
        probe("illegal_snapshot_status", "UPDATE account_asset_snapshot SET valuation_status='NOPE' WHERE id=%s", (snap,))
        probe("partial_total_assets", "UPDATE account_asset_snapshot SET valuation_status='PARTIAL',total_assets=1 WHERE id=%s", (snap,))
        c.begin()
        with c.cursor() as q:
            q.execute("INSERT INTO sys_user(username,password_hash,status) VALUES('rollback_probe','dummy','DISABLED')")
        c.rollback()
        results["rollback"] = "PASS"
        results["ids"] = ids
        OUT.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf8")
    finally:
        c.close()

if __name__ == "__main__":
    main()
