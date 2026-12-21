package com.tradesim.portfolio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import java.time.LocalDate;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class DietzBoundaryTest {
    private final LocalDate day=LocalDate.of(2026,12,15);

    @ParameterizedTest
    @CsvFileSource(resources="/dietz-boundary.csv")
    void rationalOracle(String name,String start,String end,String flows,String expected){
        var p=new Dietz(null,day).close(new BigDecimal(start),false,true);
        var next=new Dietz(p,day.plusDays(1));
        if(!flows.equals("-")) for(String pair:flows.split(";")){
            String[] parts=pair.split(":");
            next.add(day.atTime(15,0).plusNanos(Long.parseLong(parts[0])*1000),new BigDecimal(parts[1]));
        }
        var result=next.close(new BigDecimal(end),true,true);
        if(expected.equals("-") || name.equals("overflow")){
            assertNull(result.daily());
            assertNull(result.cumulative());
            if(name.equals("overflow")){
                assertEquals(Dietz.RETURN_OUT_OF_RANGE,result.dailyReason());
                assertEquals(Dietz.RETURN_OUT_OF_RANGE,result.cumulativeReason());
            } else {
                assertNull(result.dailyReason());
                assertNull(result.cumulativeReason());
            }
        }else{
            assertEquals(new BigDecimal(expected),result.daily(),name);
            assertEquals(result.daily(),result.cumulative());
            assertTrue(result.cumulativeEstimated());
            assertEquals(name.equals("overflow"),result.daily().precision()>24);
        }
    }
    @Test void finalRoundedStorageLimits(){
        var base=new Dietz(null,day).close(BigDecimal.ONE,false,true);
        var max=new BigDecimal("999999999999.999999999999");
        var exact=new Dietz(base,day.plusDays(1)).close(new BigDecimal("1000000000000.999999999999"),false,true);
        assertEquals(max,exact.daily());
        assertNull(exact.dailyReason());
        var rounded=new Dietz(base,day.plusDays(1)).close(new BigDecimal("1000000000000.9999999999994"),false,true);
        assertEquals(max,rounded.daily());
        var carry=new Dietz(base,day.plusDays(1)).close(new BigDecimal("1000000000001.000000000000"),false,true);
        assertNull(carry.daily());
        assertEquals(Dietz.RETURN_OUT_OF_RANGE,carry.dailyReason());
    }
    @Test void cumulativeOverflowKeepsDailyAndEstimatedFlag(){
        var prior=new Dietz.Point(day,BigDecimal.valueOf(100),false,day,BigDecimal.ZERO,
                Dietz.MAX_STORED_RETURN,false,false,null,null);
        var out=new Dietz(prior,day.plusDays(1)).close(BigDecimal.valueOf(200),true,true);
        assertEquals(0,BigDecimal.ONE.compareTo(out.daily()));
        assertTrue(out.dailyEstimated());
        assertNull(out.cumulative());
        assertNull(out.dailyReason());
        assertEquals(Dietz.RETURN_OUT_OF_RANGE,out.cumulativeReason());
        assertFalse(out.cumulativeEstimated());
    }
    @Test void overflowDateBecomesOnlyNextSegmentBaseline(){
        var base=new Dietz(null,day).close(new BigDecimal("0.01"),false,true);
        var broken=new Dietz(base,day.plusDays(1));
        broken.add(day.atTime(15,0).plusNanos(1000),new BigDecimal("-0.01"));
        var out=broken.close(BigDecimal.ONE,false,true);
        assertEquals(Dietz.RETURN_OUT_OF_RANGE,out.cumulativeReason());
        assertEquals(day.plusDays(1),out.start());
        var recovered=new Dietz(out,day.plusDays(2)).close(BigDecimal.ONE,false,true);
        assertEquals(0,recovered.daily().signum());
        assertEquals(0,recovered.cumulative().signum());
        assertEquals(day.plusDays(1),recovered.start());
        assertNull(recovered.dailyReason());
        assertNull(recovered.cumulativeReason());
    }
    @Test void repeatedGaps(){
        var p=new Dietz(null,day).close(BigDecimal.TEN,false,true);
        for(int i=1;i<=8;i++){
            var next=new Dietz(p,day.plusDays(i));
            p=next.close(BigDecimal.TEN,i==2,i%2==0);
            if(i%2==1){assertNull(p.cumulative());assertEquals(day.plusDays(i),p.start());}
            else {assertEquals(0,p.cumulative().signum());assertEquals(i==2,p.cumulativeEstimated());}
        }
    }
}
