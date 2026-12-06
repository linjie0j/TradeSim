package com.tradesim.config;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class CsrfOriginFilter extends OncePerRequestFilter {

    private static final PathPattern API_PATH = PathPatternParser.defaultInstance.parse("/api/v1/**");
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final Set<String> trustedOrigins;
    private final HandlerExceptionResolver exceptionResolver;

    public CsrfOriginFilter(
            @Value("${tradesim.csrf.trusted-origins}") String configuredOrigins,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.trustedOrigins = Arrays.stream(configuredOrigins.split(",", -1))
                .map(String::strip)
                .map(CsrfOriginFilter::validateOrigin)
                .collect(Collectors.toUnmodifiableSet());
        this.exceptionResolver = exceptionResolver;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return SAFE_METHODS.contains(request.getMethod())
                || !API_PATH.matches(RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        var origins = request.getHeaders(HttpHeaders.ORIGIN);
        if (origins.hasMoreElements()) {
            String origin = origins.nextElement();
            if (!origins.hasMoreElements() && trustedOrigins.contains(origin)) {
                chain.doFilter(request, response);
                return;
            }
        }

        // 在 MVC 路由、请求体验证和 Session 认证前拒绝，仍使用统一错误响应。
        exceptionResolver.resolveException(request, response, null, new BusinessException(ErrorCode.ACCESS_DENIED));
    }

    private static String validateOrigin(String value) {
        try {
            URI uri = URI.create(value);
            if (("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawPath().isEmpty() && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && !uri.getRawAuthority().endsWith(":") && uri.getPort() <= 65535) {
                return value;
            }
        } catch (IllegalArgumentException ignored) {
            // 配置错误统一处理，不把原始变量内容写入日志。
        }
        throw new IllegalArgumentException("tradesim.csrf.trusted-origins 必须是逗号分隔的 HTTP(S) Origin");
    }
}
