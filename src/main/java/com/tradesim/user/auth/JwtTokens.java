package com.tradesim.user.auth;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier.BaseVerification;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.JWTVerifier;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HashSet;
import java.util.UUID;

@Component
public class JwtTokens {

    private final Algorithm algorithm;
    private final JWTVerifier verifier;
    private final Clock clock;
    private final Duration ttl;
    private final String issuer;
    private final String audience;

    @Autowired
    public JwtTokens(@Value("${tradesim.jwt.secret}") String secret,
                     @Value("${tradesim.jwt.ttl}") Duration ttl,
                     @Value("${tradesim.jwt.issuer}") String issuer,
                     @Value("${tradesim.jwt.audience}") String audience) {
        this(secret, ttl, issuer, audience, Clock.systemUTC());
    }

    JwtTokens(String secret, Duration ttl, String issuer, String audience, Clock clock) {
        if (ttl.compareTo(Duration.ofSeconds(1)) < 0 || ttl.getNano() != 0
                || issuer.isBlank() || audience.isBlank()) {
            throw new IllegalArgumentException("JWT requires a positive whole-second TTL, issuer and audience");
        }
        this.algorithm = Algorithm.HMAC256(decodeSecret(secret));
        this.clock = clock;
        this.ttl = ttl;
        this.issuer = issuer;
        this.audience = audience;
        BaseVerification verification = (BaseVerification) JWT.require(algorithm)
                .withIssuer(issuer)
                .withAudience(audience)
                .withClaimPresence("sub")
                .withClaimPresence("jti")
                .withClaimPresence("iat")
                .withClaimPresence("exp")
                .withClaimPresence("ver");
        this.verifier = verification.build(clock);
    }

    IssuedToken issue(long userId, int version) {
        if (userId <= 0 || version < 0) {
            throw new IllegalArgumentException("JWT requires a positive user ID and nonnegative version");
        }
        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(ttl);
        String token = JWT.create()
                .withSubject(Long.toString(userId))
                .withClaim("ver", version)
                .withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(issuedAt)
                .withExpiresAt(expiresAt)
                .withIssuer(issuer)
                .withAudience(audience)
                .sign(algorithm);
        return new IssuedToken(token, expiresAt);
    }

    VerifiedToken verify(String token) {
        if (token == null || token.isBlank() || token.length() > 4096) {
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
        try {
            var jwt = verifier.verify(token);
            String subject = jwt.getClaim("sub").asString();
            long userId = Long.parseLong(subject);
            String jti = jwt.getClaim("jti").asString();
            Instant issuedAt = jwt.getIssuedAtAsInstant();
            Instant expiresAt = jwt.getExpiresAtAsInstant();
            if (userId <= 0 || !Long.toString(userId).equals(subject)
                    || jti == null || !UUID.fromString(jti).toString().equals(jti)
                    || issuedAt == null || expiresAt == null || !expiresAt.isAfter(issuedAt)) {
                throw new BusinessException(ErrorCode.TOKEN_INVALID);
            }
            // asInt() can silently narrow a fractional or out-of-range number.
            if (!(jwt.getClaim("ver").as(Object.class) instanceof Integer version) || version < 0) {
                throw new BusinessException(ErrorCode.TOKEN_INVALID);
            }
            return new VerifiedToken(userId, jti, expiresAt.getEpochSecond(), version);
        } catch (JWTVerificationException | IllegalArgumentException e) {
            // JWT decoder exceptions may contain token text. Expose only the business error.
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
    }

    long remainingSeconds(IssuedToken token) {
        return Math.max(0, token.expiresAt().getEpochSecond() - clock.instant().getEpochSecond());
    }

    private static byte[] decodeSecret(String configuredSecret) {
        byte[] key = new byte[0];
        if (configuredSecret != null) {
            try {
                key = Base64.getDecoder().decode(configuredSecret);
            } catch (IllegalArgumentException ignored) {
                // Use a fixed message that excludes the configured secret.
            }
        }
        var distinctBytes = new HashSet<Byte>();
        for (byte value : key) {
            distinctBytes.add(value);
        }
        if (key.length < 32 || distinctBytes.size() < 16) {
            throw new IllegalArgumentException("TRADESIM_JWT_SECRET must contain at least 32 random bytes encoded in Base64");
        }
        return key;
    }

    record IssuedToken(String value, Instant expiresAt) {
        @Override
        public String toString() {
            return "IssuedToken[expiresAt=" + expiresAt + "]";
        }
    }

    record VerifiedToken(long userId, String jti, long expiresAt, int version) {}
}
