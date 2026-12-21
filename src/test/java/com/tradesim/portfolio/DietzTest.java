package com.tradesim.portfolio;

import org.junit.jupiter.api.Test;
import java.math.*;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

class DietzTest {
    LocalDate friday=LocalDate.of(2026,12,11);
    BigDecimal n(String x){return new BigDecimal(x);}
    Dietz.Point start(String x){return new Dietz(null,friday).close(n(x),false,true);}
    Dietz.Point next(Dietz.Point p,String x){return new Dietz(p,p.day().plusDays(1)).close(x==null?null:n(x),false,true);}
    @Test void standard(){
        var a=start("100000");
        assertNull(a.daily());
        assertEquals(n("0.100000000000"),next(a,"110000").daily());
        assertEquals(n("-0.100000000000"),next(a,"90000").daily());
        var d=new Dietz(new Dietz.Point(friday,a.assets(),false,friday.minusDays(1),n(".01"),n(".01"),false,false,null,null),friday.plusDays(3));
        d.add(friday.plusDays(1).atTime(9,0),n("20000"));
        assertEquals(0,n("15000").compareTo(d.weighted()));
        var p=d.close(n("121000"),false,true);
        assertEquals(n("0.008695652174"),p.daily());
        assertEquals(n("0.018782608696"),p.cumulative());
        var tue=friday.plusDays(4);
        d=new Dietz(new Dietz(null,tue).close(a.assets(),false,true),tue.plusDays(1));
        d.add(tue.plusDays(1).atTime(9,0),n("10000"));
        d.add(tue.plusDays(1).atTime(14,0),n("-4000"));
        assertEquals(n("2333.33333333333333"),d.weighted());
        assertEquals(n("0.000977198697"),d.close(n("106100"),false,true).daily());
    }
    @Test void restart(){
        var negative=new Dietz(start("190"),friday.plusDays(1));
        negative.add(friday.plusDays(1).atTime(3,0),n("-100"));
        assertEquals(n("0.007142857143"),negative.close(n("91"),false,true).daily());
        var d=new Dietz(start("190"),friday.plusDays(1));
        d.add(friday.plusDays(1).atTime(15,0),n("-190"));
        var exit=d.close(n("0"),false,true);
        assertEquals(n("0.000000000000"),exit.daily());
        d=new Dietz(exit,friday.plusDays(2));
        d.add(friday.plusDays(2).atTime(15,0),n("100"));
        var restart=d.close(n("100"),false,true);
        assertNull(restart.daily());
        var missing=next(restart,null);
        var fresh=next(missing,"100");
        assertNull(fresh.cumulative());
        assertEquals(n("0.100000000000"),next(fresh,"110").cumulative());
        d=new Dietz(start("100"),friday.plusDays(1));
        d.add(friday.atTime(16,0),n("-200"));
        assertNull(d.close(n("5"),false,true).daily());
        assertEquals(n("0.200000000000"),next(next(start("100"),"110"),"120").cumulative());
        assertEquals(n("0.142857142857"),next(next(start("105"),"110"),"120").cumulative());
    }
    @Test void spans(){
        var d=new Dietz(start("100"),friday.plusDays(42));
        d.add(friday.plusDays(21).atTime(15,0),n("20"));
        assertEquals(0,n("10").compareTo(d.weighted()));
        assertThrows(IllegalArgumentException.class,()->d.add(friday.atTime(15,0),n("50")));
        assertNull(d.close(n("120"),false,false).daily());
        var p=start("100");
        for(int i=1;i<=3650;i++)p=next(p,""+(100+i));
        assertTrue(p.cumulative().subtract(n("36.5")).abs().compareTo(n(".0000001"))<0);
    }
}
