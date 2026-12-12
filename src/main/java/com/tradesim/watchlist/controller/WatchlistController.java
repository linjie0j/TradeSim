package com.tradesim.watchlist.controller;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.market.vo.SecurityPageVO;
import com.tradesim.pojo.Result;
import com.tradesim.user.auth.RequestAuthHelper;
import com.tradesim.watchlist.service.WatchlistService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Set;

@RestController
@RequiredArgsConstructor
@RequestMapping(value = "/api/v1/watchlist/me/items", produces = MediaType.APPLICATION_JSON_VALUE)
public class WatchlistController {
    private final RequestAuthHelper auth;
    private final WatchlistService service;

    @GetMapping
    public ResponseEntity<Result<SecurityPageVO>> list(HttpServletRequest request) throws IOException {
        long userId = owner(request, Set.of("pageNum", "pageSize"));
        int page = pagination(request, "pageNum", 1, Integer.MAX_VALUE);
        int size = pagination(request, "pageSize", 20, 100);
        return success(service.list(userId, page, size));
    }

    @GetMapping("/{securityId}")
    public ResponseEntity<Result<Boolean>> contains(HttpServletRequest request,
            @PathVariable String securityId) throws IOException {
        return success(service.contains(owner(request, Set.of()), id(securityId)));
    }

    @PutMapping("/{securityId}")
    public ResponseEntity<Result<Void>> add(HttpServletRequest request,
            @PathVariable String securityId) throws IOException {
        service.add(owner(request, Set.of()), id(securityId));
        return success(null);
    }

    @DeleteMapping("/{securityId}")
    public ResponseEntity<Result<Void>> remove(HttpServletRequest request,
            @PathVariable String securityId) throws IOException {
        service.remove(owner(request, Set.of()), id(securityId));
        return success(null);
    }

    private long owner(HttpServletRequest request, Set<String> allowed) throws IOException {
        long userId = auth.requireUserId(request);
        if (!allowed.containsAll(request.getParameterMap().keySet()) || request.getInputStream().read() != -1) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        }
        return userId;
    }

    private static long id(String value) {
        return positive(value, Long.MAX_VALUE, ErrorCode.INVALID_SECURITY_ID);
    }

    private static int pagination(HttpServletRequest request, String key, int fallback, int max) {
        String[] values = request.getParameterValues(key);
        if (values == null) {
            return fallback;
        }
        if (values.length != 1) {
            throw new BusinessException(ErrorCode.INVALID_SECURITY_PAGINATION);
        }
        return (int) positive(values[0], max, ErrorCode.INVALID_SECURITY_PAGINATION);
    }

    private static long positive(String value, long max, ErrorCode error) {
        if (value.matches("[0-9]+")) {
            try {
                long number = Long.parseLong(value);
                if (number > 0 && number <= max) {
                    return number;
                }
            } catch (NumberFormatException e) {
                throw new BusinessException(error, e);
            }
        }
        throw new BusinessException(error);
    }

    private static <T> ResponseEntity<Result<T>> success(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(data));
    }
}
