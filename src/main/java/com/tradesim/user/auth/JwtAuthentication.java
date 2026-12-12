package com.tradesim.user.auth;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.user.service.UserService;
import com.tradesim.user.vo.UserInfoVO;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

@Component
public class JwtAuthentication {

    static final String COOKIE = "TRADESIM_ACCESS_TOKEN";

    private final JwtTokens tokens;
    private final JwtRevocationMapper revocations;
    private final UserService users;
    private final boolean secure;

    public JwtAuthentication(JwtTokens tokens, JwtRevocationMapper revocations, UserService users,
                             @Value("${tradesim.jwt.cookie-secure}") boolean secure) {
        this.tokens = tokens;
        this.revocations = revocations;
        this.users = users;
        this.secure = secure;
    }

    AuthenticatedUser authenticate(HttpServletRequest request) {
        Cookie cookie = readCookie(request);
        if (cookie == null || cookie.getValue().isBlank()) {
            throw new BusinessException(ErrorCode.TOKEN_MISSING);
        }
        var token = tokens.verify(cookie.getValue());
        if (revocations.isRevoked(token.jti())) {
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
        try {
            return new AuthenticatedUser(token.userId(), token.version(),
                    users.getCurrentUser(token.userId(), token.version()));
        } catch (BusinessException e) {
            if (e.getErrorCode() == ErrorCode.USER_DISABLED || e.getErrorCode() == ErrorCode.TOKEN_INVALID) {
                // Preserve invalidation when a stopped or deleted account presents a token.
                revoke(token);
            }
            throw e;
        }
    }

    public ResponseCookie login(UserService.LoginIdentity identity, HttpServletRequest request) {
        // Replace the credential already held by this client after password verification.
        var token = tokens.issue(identity.userId(), identity.tokenVersion());
        revokePresentedToken(request);
        return cookie(request, token.value(), tokens.remainingSeconds(token));
    }

    public ResponseCookie logout(HttpServletRequest request) {
        revokePresentedToken(request);
        return clearCookie(request);
    }

    public ResponseCookie clearCookie(HttpServletRequest request) {
        return cookie(request, "", 0);
    }

    private void revokePresentedToken(HttpServletRequest request) {
        Cookie cookie = readCookie(request);
        if (cookie == null) {
            return;
        }
        JwtTokens.VerifiedToken token;
        try {
            token = tokens.verify(cookie.getValue());
        } catch (BusinessException e) {
            if (e.getErrorCode() == ErrorCode.TOKEN_INVALID) {
                return;
            }
            throw e;
        }
        revoke(token);
    }

    private void revoke(JwtTokens.VerifiedToken token) {
        revocations.revoke(token.jti(), token.expiresAt());
    }

    private Cookie readCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        Cookie credential = null;
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (COOKIE.equals(cookie.getName())) {
                    if (credential != null) {
                        throw new BusinessException(ErrorCode.TOKEN_INVALID);
                    }
                    credential = cookie;
                }
            }
        }
        return credential;
    }

    record AuthenticatedUser(long userId, int tokenVersion, UserInfoVO userInfo) {}

    private ResponseCookie cookie(HttpServletRequest request, String value, long maxAge) {
        return ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(secure || request.isSecure())
                .sameSite("Lax")
                .path(request.getContextPath() + "/api/v1")
                .maxAge(maxAge)
                .build();
    }
}
