package com.tradesim.portfolio;

import java.util.*;
import java.math.*;
import java.time.LocalDate;
import static com.tradesim.enums.ErrorCode.INTERNAL_SERVER_ERROR;
import static com.tradesim.order.service.OrderRules.check;
import static com.tradesim.portfolio.PortfolioMapper.*;

/** One ordered pass per account. Retain only open lots and requested allocations. */
final class CostReplay {
    private static final int BATCH_SIZE = Math.max(1,Math.min(8192,
            Integer.getInteger("tradesim.cost-replay.batch-size",1024)));
    record Lot(long quantity,BigDecimal cost) {}
    private final Map<Long,Lot> lots=new HashMap<>();
    private final Map<Long,BigDecimal> allocations=new HashMap<>();
    private BigDecimal realized=BigDecimal.ZERO;
    private long last;
    private long matchedSales;
    record SaleScope(Long security,LocalDate start,LocalDate end) {}

    void post(Fill f,long watermark,Set<Long> requested) {
        check(f.id()>last && f.quantity()>0,INTERNAL_SERVER_ERROR);
        last=f.id();
        var lot=lots.getOrDefault(f.securityId(),new Lot(0,BigDecimal.ZERO));
        if ("BUY".equals(f.side())) {
            check(f.allocation()==null,INTERNAL_SERVER_ERROR);
            lots.put(f.securityId(),new Lot(Math.addExact(lot.quantity(),f.quantity()),
                    lot.cost().add(f.amount()).add(f.commission())));
            return;
        }
        check("SELL".equals(f.side()) && lot.quantity()>=f.quantity(),INTERNAL_SERVER_ERROR);
        if(f.matchedSale()) matchedSales++;
        var expected=lot.quantity()==f.quantity()?lot.cost():lot.cost().multiply(BigDecimal.valueOf(f.quantity()))
                .divide(BigDecimal.valueOf(lot.quantity()),4,RoundingMode.HALF_UP);
        check(f.allocation()==null ? f.id()<=watermark : expected.compareTo(f.allocation())==0,INTERNAL_SERVER_ERROR);
        var allocated=f.allocation()==null?expected:f.allocation();
        if (requested.contains(last)) allocations.put(last,allocated);
        realized=realized.add(f.amount()).subtract(f.commission()).subtract(allocated);
        if (lot.quantity()==f.quantity()) lots.remove(f.securityId());
        else lots.put(f.securityId(),new Lot(lot.quantity()-f.quantity(),lot.cost().subtract(allocated)));
    }

    static CostReplay load(PortfolioMapper db,long account,List<Holding> holdings,Set<Long> requested) {
        return load(db,account,holdings,requested,null);
    }

    static CostReplay load(PortfolioMapper db,long account,List<Holding> holdings,Set<Long> requested,SaleScope scope) {
        var replay=new CostReplay();
        Long watermark=db.watermark();
        check(watermark!=null,INTERNAL_SERVER_ERROR);
        while (true) {
            var batch=db.fills(account,replay.last,BATCH_SIZE,scope!=null,
                    scope==null?null:scope.security(),scope==null?null:scope.start(),scope==null?null:scope.end());
            for (var f:batch) replay.post(f,watermark,requested);
            if (batch.size()<BATCH_SIZE) break;
        }
        check(replay.lots.size()==holdings.size(),INTERNAL_SERVER_ERROR);
        for (var h:holdings) {
            var lot=replay.lots.get(h.securityId());
            check(lot!=null && lot.quantity()==h.quantity() && lot.cost().compareTo(h.cost())==0,INTERNAL_SERVER_ERROR);
        }
        return replay;
    }
    BigDecimal realized(){return realized;}
    long matchedSales(){return matchedSales;}
    BigDecimal allocation(long id){return allocations.get(id);}
    Map<Long,Lot> lots(){return Collections.unmodifiableMap(lots);}
    Lot lot(long security){return lots.get(security);}
}
