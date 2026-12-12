package com.tradesim.user.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.io.IOException;
import java.util.Set;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Set<String> PUBLIC_POSTS = Set.of(
            "/api/v1/users", "/api/v1/auth/login", "/api/v1/auth/logout");
    private static final PathPattern API_PATH =
            PathPatternParser.defaultInstance.parse("/api/v1/**");

    private final JwtAuthentication authentication;
    private final HandlerExceptionResolver exceptionResolver;

    public JwtAuthenticationFilter(JwtAuthentication authentication,
                                   @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.authentication = authentication;
        this.exceptionResolver = exceptionResolver;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        var path = RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication();
        return "OPTIONS".equals(request.getMethod()) || !API_PATH.matches(path)
                || ("POST".equals(request.getMethod()) && PUBLIC_POSTS.contains(path.value()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            request.setAttribute(RequestAuthHelper.CURRENT_USER, authentication.authenticate(request));
        } catch (RuntimeException e) {
            if (exceptionResolver.resolveException(request, response, null, e) == null) {
                throw e;
            }
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            request.removeAttribute(RequestAuthHelper.CURRENT_USER);
        }
    }
}
