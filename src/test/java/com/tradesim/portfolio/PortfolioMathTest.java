package com.tradesim.portfolio;

import java.math.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static com.tradesim.portfolio.PortfolioMapper.*;
import static org.junit.jupiter.api.Assertions.*;
import com.tradesim.exception.BusinessException;

class PortfolioMathTest {
    private final LocalDate day=LocalDate.of(2026,12,18);
    private final Holding h=new Holding(1,1,"600000","ST","LISTED",100,0,100,0,new BigDecimal("1005"));
    private Fill fill(long id,String side,int qty,int amount,String cost) {
        return new Fill(id,1,side,qty,BigDecimal.valueOf(amount),BigDecimal.valueOf(5),cost==null?null:new BigDecimal(cost));
    }
    @Test void special22LateBuyAfterPartialSale(){
        var book=new CostReplay();
        for(var f:List.of(fill(1,"BUY",200,2000,null),fill(3,"SELL",100,1200,null),
                fill(4,"BUY",100,800,null),fill(8,"BUY",100,900,null),fill(9,"SELL",100,1000,"904.1667")))
            book.post(f,3,Set.of(3L));
        assertEquals(new BigDecimal("1002.5000"),book.allocation(3));
        assertEquals(200,book.lot(1).quantity());
        assertEquals(new BigDecimal("1808.3333"),book.lot(1).cost());
        assertEquals(new BigDecimal("283.3333"),book.realized());
    }
    @Test void closeReopenAndLoss(){
        var book=new CostReplay();
        for(var f:List.of(fill(1,"BUY",300,3000,null),fill(3,"SELL",100,900,"1001.6667"),
                fill(4,"SELL",100,900,"1001.6667"),fill(8,"SELL",100,900,"1001.6666")))
            book.post(f,0,Set.of());
        assertNull(book.lot(1));
        assertEquals(new BigDecimal("-320.0000"),book.realized());
        book.post(fill(10,"BUY",100,1000,null),0,Set.of());
        assertEquals(100,book.lot(1).quantity());
    }
    @Test void corruption(){
        for(var bad:List.of(fill(2,"SELL",100,1000,null),fill(2,"SELL",100,1000,"0"),
                fill(2,"SELL",200,1000,"1005"),fill(1,"BUY",100,900,null),fill(2,"BUY",100,1000,"10"))){
            var book=new CostReplay();
            book.post(fill(1,"BUY",100,1000,null),0,Set.of());
            assertThrows(BusinessException.class,()->book.post(bad,0,Set.of()));
        }
    }
    @ParameterizedTest @ValueSource(ints={0,1,20,21})
    void halt(int lag){
        var days=new ArrayList<Session>();
        for(int i=0;i<=21;i++) days.add(new Session(day.minusDays(i),1,"SUCCESS"));
        var prices=new Valuation(day.atTime(15,0),days);
        for(int i=0;i<=lag;i++) prices.add(new Bar(1,day.minusDays(i),new BigDecimal("10.1234"),i==lag?1:0,"3","BAOSTOCK"));
        var quote=prices.price(h);
        if(lag>20) missing(quote,"STALE_LIMIT_EXCEEDED");
        else {
            assertEquals(lag==0?"COMPLETE":"ESTIMATED",quote.status());
            assertEquals(lag==0?null:"HALTED_STALE",quote.reason());
            assertEquals(day.minusDays(lag),quote.bar().day());
            assertEquals("BAOSTOCK",quote.bar().source());
            assertEquals(new BigDecimal("1012.3400"),quote.value(100));
            assertEquals(new BigDecimal("10123400000000.0000"),quote.value(1000000000000L));
        }
    }
    void missing(Valuation.Quote q,String reason){
        assertEquals("UNAVAILABLE",q.status());
        assertEquals(reason,q.reason());
        assertNull(q.bar());
        assertNull(q.value(100));
    }
    @ParameterizedTest @NullSource @ValueSource(strings={"1","2","x"})
    void unknown(String flag){
        var v=new Valuation(day.atTime(16,0),List.of(new Session(day,1,"SUCCESS")));
        v.add(new Bar(1,day,BigDecimal.ONE,1,flag,"BAOSTOCK"));
        missing(v.price(h),"PRICE_BASIS_UNKNOWN");
    }
    @ParameterizedTest @NullSource @ValueSource(strings={"PARTIAL","FAILED","RUNNING"})
    void incomplete(String status){
        var v=new Valuation(day.atTime(16,0),List.of(new Session(day,1,status)));
        v.add(new Bar(1,day,BigDecimal.ONE,1,"3","BAOSTOCK"));
        missing(v.price(h),"SYNC_INCOMPLETE");
    }
    @Test void calendar(){
        var days=new ArrayList<Session>();
        for(int i=0;i<=12;i++) days.add(new Session(day.minusDays(i),i==0||i>=10?1:0,"SUCCESS"));
        var v=new Valuation(day.atTime(14,59),days);
        assertEquals(day.minusDays(10),v.date());
        v.add(new Bar(1,day,BigDecimal.TEN,1,"3","BAOSTOCK"));
        missing(v.price(h),"BAR_MISSING");
        v.add(new Bar(1,v.date(),BigDecimal.TEN,0,"3","BAOSTOCK"));
        missing(v.price(h),"BAR_MISSING");
        for(var price:List.of(BigDecimal.ZERO,BigDecimal.ONE.negate())){
            v.add(new Bar(1,v.date(),price,1,"3","BAOSTOCK"));
            missing(v.price(h),"INVALID_BAR");
        }
        missing(v.price(new Holding(1,1,"","", "DELISTED",100,0,100,0,BigDecimal.ONE)),"DELISTED");
        days.remove(1);
        missing(new Valuation(day.atTime(10,0),days).price(h),"CALENDAR_GAP");
    }
}
