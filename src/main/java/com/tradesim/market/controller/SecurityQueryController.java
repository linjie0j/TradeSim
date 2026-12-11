package com.tradesim.market.controller;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.market.service.SecurityQueryService;
import com.tradesim.market.vo.DailyBarVO;
import com.tradesim.market.vo.SecurityPageVO;
import com.tradesim.market.vo.SecurityVO;
import com.tradesim.pojo.Result;
import com.tradesim.user.session.SessionAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

@RestController
@RequestMapping(value = "/api/v1/securities", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class SecurityQueryController {

    private static final int DEFAULT_PAGE = 1;
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_KEYWORD_LENGTH = 64;
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final Set<String> EXCHANGES = Set.of("SSE", "SZSE");
    private static final Set<String> BOARDS = Set.of("MAIN", "STAR", "CHINEXT");

    private final SecurityQueryService securityQueryService;
    private final SessionAuthHelper sessionAuthHelper;

    @GetMapping
    public ResponseEntity<Result<SecurityPageVO>> list(HttpServletRequest request) {
        sessionAuthHelper.requireUserId(request);
        String keyword = parameter(request, "keyword", ErrorCode.INVALID_SECURITY_FILTER);
        if (keyword != null) {
            keyword = keyword.strip();
            if (keyword.codePointCount(0, keyword.length()) > MAX_KEYWORD_LENGTH) {
                throw new BusinessException(ErrorCode.INVALID_SECURITY_FILTER);
            }
            if (keyword.isEmpty()) {
                keyword = null;
            }
        }

        String exchange = filter(request, "exchange", EXCHANGES);
        String board = filter(request, "board", BOARDS);
        int pageNum = pagination(request, "pageNum", DEFAULT_PAGE, Integer.MAX_VALUE);
        int pageSize = pagination(request, "pageSize", DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE);
        return success(securityQueryService.findOrdinaryStocks(keyword, exchange, board, pageNum, pageSize));
    }

    @GetMapping("/{securityId}")
    public ResponseEntity<Result<SecurityVO>> detail(HttpServletRequest request, @PathVariable String securityId) {
        sessionAuthHelper.requireUserId(request);
        return success(securityQueryService.getSecurity(parseSecurityId(securityId)));
    }

    @GetMapping("/{securityId}/daily-bars/latest")
    public ResponseEntity<Result<DailyBarVO>> latest(HttpServletRequest request, @PathVariable String securityId) {
        sessionAuthHelper.requireUserId(request);
        return success(securityQueryService.getLatestBar(parseSecurityId(securityId)));
    }

    @GetMapping("/{securityId}/daily-bars")
    public ResponseEntity<Result<List<DailyBarVO>>> history(HttpServletRequest request,
                                                            @PathVariable String securityId) {
        sessionAuthHelper.requireUserId(request);
        return success(securityQueryService.getDailyBars(parseSecurityId(securityId),
                request.getParameterValues("startDate"), request.getParameterValues("endDate")));
    }

    private static long parseSecurityId(String value) {
        if (DIGITS.matcher(value).matches()) {
            try {
                long id = Long.parseLong(value);
                if (id > 0) {
                    return id;
                }
            } catch (NumberFormatException exception) {
                throw new BusinessException(ErrorCode.INVALID_SECURITY_ID, exception);
            }
        }
        throw new BusinessException(ErrorCode.INVALID_SECURITY_ID);
    }

    private static int pagination(HttpServletRequest request, String name, int fallback, int max) {
        ErrorCode error = ErrorCode.INVALID_SECURITY_PAGINATION;
        String value = parameter(request, name, error);
        if (value == null) {
            return fallback;
        }
        if (DIGITS.matcher(value).matches()) {
            try {
                int number = Integer.parseInt(value);
                if (number > 0 && number <= max) {
                    return number;
                }
            } catch (NumberFormatException exception) {
                throw new BusinessException(error, exception);
            }
        }
        throw new BusinessException(error);
    }

    private static String filter(HttpServletRequest request, String name, Set<String> allowed) {
        ErrorCode error = ErrorCode.INVALID_SECURITY_FILTER;
        String value = parameter(request, name, error);
        if (value != null && !allowed.contains(value)) {
            throw new BusinessException(error);
        }
        return value;
    }

    private static String parameter(HttpServletRequest request, String name, ErrorCode duplicateError) {
        String[] values = request.getParameterValues(name);
        if (values == null) {
            return null;
        }
        if (values.length != 1) {
            throw new BusinessException(duplicateError);
        }
        return values[0];
    }

    private static <T> ResponseEntity<Result<T>> success(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(data));
    }
}
