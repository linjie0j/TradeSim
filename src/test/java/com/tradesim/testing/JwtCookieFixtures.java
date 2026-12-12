package com.tradesim.testing;

import com.auth0.jwt.JWT;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashSet;
import java.util.Set;

public final class JwtCookieFixtures {

    private final Set<String> issuedIds = new LinkedHashSet<>();

    public String track(String cookie) {
        String token = cookie.substring(cookie.indexOf('=') + 1);
        issuedIds.add(JWT.decode(token).getId());
        return cookie;
    }

    public void cleanUp(JdbcTemplate jdbc) {
        if (!issuedIds.isEmpty()) {
            jdbc.batchUpdate("DELETE FROM auth_jwt_revocation WHERE jti = ?",
                    issuedIds.stream().map(jti -> new Object[]{jti}).toList());
        }
    }
}
