package com.tradesim.portfolio;

import java.time.*;
import java.util.*;
import java.math.BigDecimal;
import static com.tradesim.portfolio.PortfolioMapper.*;

final class Valuation {
    record Quote(String status,String reason,Bar bar,int lag) {
        BigDecimal value(long quantity) {
            return bar==null?null:bar.price().multiply(BigDecimal.valueOf(quantity));
        }
    }
    private final List<Session> sessions=new ArrayList<>();
    private final Map<Long,Map<LocalDate,Bar>> bars=new HashMap<>();

    Valuation(LocalDateTime now,List<Session> calendar) {
        LocalDate expected=now.toLocalDate();
        for (var day:calendar) {
            if (!day.day().equals(expected)) break;
            if (day.trading()==1 && !day.day().atTime(15,0).isAfter(now)) sessions.add(day);
            if (sessions.size()==21) break;
            expected=expected.minusDays(1);
        }
    }
    LocalDate date(){return sessions.isEmpty()?null:sessions.get(0).day();}
    LocalDate first(){return sessions.get(sessions.size()-1).day();}
    void add(Bar b){bars.computeIfAbsent(b.securityId(),k->new HashMap<>()).put(b.day(),b);}
    private Quote missing(String reason){return new Quote("UNAVAILABLE",reason,null,0);}

    Quote price(Holding h) {
        if ("DELISTED".equals(h.listingStatus())) return missing("DELISTED");
        Map<LocalDate,Bar> history=bars.getOrDefault(h.securityId(),Map.of());
        for (int i=0;i<sessions.size();i++) {
            var session=sessions.get(i);
            if (!"SUCCESS".equals(session.status())) return missing("SYNC_INCOMPLETE");
            var bar=history.get(session.day());
            if (bar==null) return missing("BAR_MISSING");
            if (!"3".equals(bar.flag())) return missing("PRICE_BASIS_UNKNOWN");
            if (bar.price()==null || bar.price().signum()<=0 || !"BAOSTOCK".equals(bar.source()))
                return missing("INVALID_BAR");
            if (bar.trading()==0) continue;
            if (bar.trading()!=1) return missing("INVALID_BAR");
            return i==0?new Quote("COMPLETE",null,bar,0):new Quote("ESTIMATED","HALTED_STALE",bar,i);
        }
        return missing(sessions.size()>20?"STALE_LIMIT_EXCEEDED":"CALENDAR_GAP");
    }
}
