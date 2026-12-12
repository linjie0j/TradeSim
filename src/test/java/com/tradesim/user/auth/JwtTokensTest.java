package com.tradesim.user.auth;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTCreator;
import com.auth0.jwt.algorithms.Algorithm;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JwtTokensTest {

    private static final byte[] KEY = new byte[32];
    private static final String ISSUER = "test-issuer";
    private static final String AUDIENCE = "test-audience";
    private static final Instant NOW = Instant.parse("2026-12-12T00:00:00Z");

    static {
        for (int i = 0; i < KEY.length; i++) {
            KEY[i] = (byte) i;
        }
    }

    private final Algorithm hs256 = Algorithm.HMAC256(KEY);
    private final JwtTokens tokens = new JwtTokens(Base64.getEncoder().encodeToString(KEY),
            Duration.ofMinutes(30), ISSUER, AUDIENCE, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void issuesOnlyRequiredClaimsWithFullLongPrecisionAndFixedExpiry() {
        var issued = tokens.issue(Long.MAX_VALUE, 7);
        var verified = tokens.verify(issued.value());
        var decoded = JWT.decode(issued.value());

        assertEquals(Set.of("sub", "jti", "iat", "exp", "iss", "aud", "ver"), decoded.getClaims().keySet());
        assertEquals(Long.toString(Long.MAX_VALUE), decoded.getSubject());
        assertEquals(Long.MAX_VALUE, verified.userId());
        assertEquals(7, verified.version());
        assertEquals(NOW.plusSeconds(1800).getEpochSecond(), verified.expiresAt());
        assertNotEquals(verified.jti(), tokens.verify(tokens.issue(Long.MAX_VALUE, 7).value()).jti());
        assertFalse(issued.toString().contains(issued.value()));
    }

    @Test
    void rejectsTamperingWrongSignatureAndAlgorithms() {
        var good = tokens.issue(1, 0).value().split("\\.");
        var other = tokens.issue(2, 0).value().split("\\.");
        reject(good[0] + "." + other[1] + "." + good[2]);
        reject(builder().sign(Algorithm.HMAC256(new byte[32])));
        reject(builder().sign(Algorithm.HMAC384(KEY)));
        reject(builder().sign(Algorithm.none()));
    }

    @Test
    void rejectsExpiredAndFutureDatedTokens() {
        reject(builder().withIssuedAt(NOW.minusSeconds(60)).withExpiresAt(NOW).sign(hs256));
        reject(builder().withIssuedAt(NOW.plusSeconds(1)).sign(hs256));
        reject(builder().withExpiresAt(NOW.plusSeconds(10)).withIssuedAt(NOW.plusSeconds(10)).sign(hs256));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sub", "jti", "iat", "exp", "iss", "aud", "ver"})
    void rejectsMissingClaim(String claim) {
        reject(builder().withClaim(claim, (String) null).sign(hs256));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "01", "+1", "9223372036854775808"})
    void rejectsInvalidSubject(String userId) {
        reject(builder().withSubject(userId).sign(hs256));
    }

    @Test
    void rejectsIncorrectIssuerAudienceAndTokenId() {
        reject(builder().withIssuer("other").sign(hs256));
        reject(builder().withAudience("other").sign(hs256));
        reject(builder().withJWTId("not-a-uuid").sign(hs256));
        reject(builder().withClaim("sub", 1L).sign(hs256));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "abc", "a.b.c"})
    void rejectsMalformedToken(String value) {
        reject(value);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"password", "invalid/@", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
    void refusesMissingOrWeakSecret(String secret) {
        var failure = assertThrows(IllegalArgumentException.class, () -> new JwtTokens(
                secret, Duration.ofMinutes(30), ISSUER, AUDIENCE, Clock.fixed(NOW, ZoneOffset.UTC)));
        assertTrue(failure.getMessage().contains("TRADESIM_JWT_SECRET"));
    }

    @Test
    void rejectsInvalidVersionTypesAndRanges() {
        reject(builder().withClaim("ver", "0").sign(hs256));
        reject(builder().withClaim("ver", -1).sign(hs256));
        reject(builder().withClaim("ver", 0.1).sign(hs256));
        reject(builder().withClaim("ver", 4294967296L).sign(hs256));
    }

    private JWTCreator.Builder builder() {
        return JWT.create().withClaim("ver", 0).withSubject("42").withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(NOW).withExpiresAt(NOW.plusSeconds(60)).withIssuer(ISSUER).withAudience(AUDIENCE);
    }

    private void reject(String token) {
        var failure = assertThrows(BusinessException.class, () -> tokens.verify(token));
        assertEquals(ErrorCode.TOKEN_INVALID, failure.getErrorCode());
        assertNull(failure.getCause());
    }
}
