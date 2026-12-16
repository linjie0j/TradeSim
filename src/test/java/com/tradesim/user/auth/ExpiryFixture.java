package com.tradesim.user.auth;

import java.time.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
public class ExpiryFixture {
    private volatile Instant now = Instant.now();

    public void expire() {
        now = now.plus(Duration.ofHours(1));
    }

    @Bean @Primary
    JwtTokens browserTokens(@Value("${tradesim.jwt.secret}") String secret,
                            @Value("${tradesim.jwt.ttl}") Duration ttl,
                            @Value("${tradesim.jwt.issuer}") String issuer,
                            @Value("${tradesim.jwt.audience}") String audience) {
        return new JwtTokens(secret, ttl, issuer, audience, new Clock() {
            public Instant instant() { return now; }
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        });
    }
}
