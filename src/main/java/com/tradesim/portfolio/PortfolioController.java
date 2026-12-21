package com.tradesim.portfolio;

import com.tradesim.pojo.*;
import com.tradesim.user.auth.RequestAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import java.time.*;
import java.util.Set;
import static com.tradesim.enums.ErrorCode.VALIDATION_FAILED;
import static com.tradesim.order.service.OrderRules.check;

@RestController
@RequestMapping(value="/api/v1/portfolio",produces="application/json")
@RequiredArgsConstructor
public class PortfolioController {
    private final RequestAuthHelper auth;
    private final PortfolioQueryService service;

    private static <T> ResponseEntity<Result<T>> ok(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(data));
    }
    @GetMapping("/summary")
    public ResponseEntity<?> summary(HttpServletRequest request) {
        long user=auth.requireUserId(request);
        check(request.getParameterMap().isEmpty(),VALIDATION_FAILED);
        return ok(service.summary(user));
    }
    @GetMapping("/history")
    public ResponseEntity<?> history(HttpServletRequest request) {
        long user=auth.requireUserId(request);
        PortfolioQuery.parse(request,Set.of("startDate","endDate"));
        var start=date(request.getParameter("startDate"));
        var end=date(request.getParameter("endDate"));
        check(start!=null && end!=null && !end.isBefore(start) &&
                java.time.temporal.ChronoUnit.DAYS.between(start,end)<366,VALIDATION_FAILED);
        return ok(service.history(user,start,end));
    }
    @GetMapping("/allocation")
    public ResponseEntity<?> allocation(HttpServletRequest request) {
        long user=auth.requireUserId(request);
        check(request.getParameterMap().isEmpty(),VALIDATION_FAILED);
        return ok(service.allocation(user));
    }
    @GetMapping("/positions")
    public ResponseEntity<?> positions(HttpServletRequest request) {
        long user=auth.requireUserId(request);
        var q=PortfolioQuery.parse(request,Set.of("page","pageSize","securityId"));
        return ok(service.positions(user,q));
    }
    @GetMapping("/realized-pnl")
    public ResponseEntity<?> realized(HttpServletRequest request) {
        long user=auth.requireUserId(request);
        var q=PortfolioQuery.parse(request,Set.of("page","pageSize","securityId","startDate","endDate"));
        var start=date(request.getParameter("startDate"));
        var end=date(request.getParameter("endDate"));
        check(start==null || end==null || !start.isAfter(end),VALIDATION_FAILED);
        return ok(service.realized(user,q,start,end));
    }
    private static LocalDate date(String s) {
        if (s==null) return null;
        try {
            var d=LocalDate.parse(s);
            check(d.getYear()>=1000 && d.getYear()<=9999,VALIDATION_FAILED);
            return d;
        } catch (DateTimeException e) {
            throw new com.tradesim.exception.BusinessException(VALIDATION_FAILED);
        }
    }
}
