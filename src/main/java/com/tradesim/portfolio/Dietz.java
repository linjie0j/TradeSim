package com.tradesim.portfolio;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.math.*;
import static java.math.BigDecimal.*;
import static java.math.RoundingMode.HALF_UP;

final class Dietz {
    static final String RETURN_OUT_OF_RANGE = "RETURN_OUT_OF_RANGE";
    static final BigDecimal MAX_STORED_RETURN = new BigDecimal("999999999999.999999999999");

    record Point(LocalDate day, BigDecimal assets, boolean estimated, LocalDate start,
                 BigDecimal daily, BigDecimal cumulative, boolean dailyEstimated, boolean cumulativeEstimated,
                 String dailyReason, String cumulativeReason) {}
    private final Point previous;
    private BigDecimal external=ZERO, moment=ZERO;
    private final LocalDate day;
    private final LocalDateTime end;

    Dietz(Point previous, LocalDate day) {
        this.previous=previous;
        this.day=day;
        this.end=day.atTime(15,0);
    }
    void add(LocalDateTime time, BigDecimal amount) {
        if (time.isAfter(end) || previous!=null && !time.isAfter(previous.day.atTime(15,0)))
            throw new IllegalArgumentException("outside period");
        external=external.add(amount);
        moment=moment.add(amount.multiply(valueOf(ChronoUnit.MICROS.between(time,end))));
    }
    BigDecimal external(){return external;}
    private BigDecimal span(){
        return valueOf(ChronoUnit.MICROS.between(previous.day.atTime(15,0),end));
    }
    BigDecimal weighted(){return previous==null?null:moment.divide(span(),14,HALF_UP);}
    Point close(BigDecimal assets, boolean estimated, boolean contiguous) {
        if (contiguous && assets!=null && previous!=null && previous.assets!=null && previous.assets.signum()>0) {
            // Common denominator in microseconds. Round only the final ratio and each stored chain link.
            var denominator=previous.assets.multiply(span()).add(moment);
            if (denominator.signum()>0) {
                var r=assets.subtract(previous.assets).subtract(external).multiply(span())
                        .divide(denominator,12,HALF_UP);
                boolean stale=estimated || previous.estimated;
                if (!inRange(r)) {
                    return new Point(day,assets,estimated,assets.signum()>0?day:null,null,null,false,false,
                            RETURN_OUT_OF_RANGE,RETURN_OUT_OF_RANGE);
                }
                var cumulative=previous.cumulative==null?r:
                        ONE.add(previous.cumulative).multiply(ONE.add(r)).subtract(ONE).setScale(12,HALF_UP);
                if (!inRange(cumulative)) {
                    return new Point(day,assets,estimated,assets.signum()>0?day:null,r,null,stale,false,
                            null,RETURN_OUT_OF_RANGE);
                }
                return new Point(day,assets,estimated,previous.start,r,cumulative,stale,
                        stale || previous.cumulativeEstimated,null,null);
            }
        }
        return new Point(day,assets,estimated,assets!=null && assets.signum()>0?day:null,
                null,null,false,false,null,null);
    }

    private static boolean inRange(BigDecimal value) {
        return value.abs().compareTo(MAX_STORED_RETURN) <= 0;
    }
}
