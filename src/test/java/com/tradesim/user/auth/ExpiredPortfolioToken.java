package com.tradesim.user.auth;

import java.time.*;
import org.springframework.core.env.Environment;

public final class ExpiredPortfolioToken {
    public static String issue(Environment test,long user) {
        var clock=Clock.fixed(Instant.now().minusSeconds(3600),ZoneOffset.UTC);
        return new JwtTokens(test.getRequiredProperty("tradesim.jwt.secret"),Duration.ofSeconds(10),
                test.getRequiredProperty("tradesim.jwt.issuer"),test.getRequiredProperty("tradesim.jwt.audience"),
                clock).issue(user,0).value();
    }
}
