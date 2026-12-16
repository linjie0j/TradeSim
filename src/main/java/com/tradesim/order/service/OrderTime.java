package com.tradesim.order.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Clock;
import java.time.LocalDateTime;

public record OrderTime(Clock clock) {
    public static LocalDateTime close(java.time.LocalDate day) {
        return day.atTime(15, 0);
    }

    public LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), OrderRules.ZONE).withNano(0);
    }

    @Configuration(proxyBeanMethods=false)
    static class Config {
        @Bean Clock orderClock() { return Clock.system(OrderRules.ZONE); }
        @Bean OrderTime orderTime(@Qualifier("orderClock") Clock clock) { return new OrderTime(clock); }
    }
}
