package com.tradesim.trade.controller;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.pojo.Result;
import com.tradesim.pojo.PortfolioQuery;
import static com.tradesim.order.service.OrderRules.*;
import com.tradesim.trade.service.TradeQueryService;
import com.tradesim.trade.vo.TradePage;
import com.tradesim.user.auth.RequestAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;

@RestController
@RequestMapping(value="/api/v1/trades", produces="application/json")
@RequiredArgsConstructor
public class TradeController {
    private final RequestAuthHelper auth;
    private final TradeQueryService service;
    @GetMapping
    public ResponseEntity<Result<TradePage>> list(HttpServletRequest req){
        long user=auth.requireUserId(req);
        var q=PortfolioQuery.parse(req,java.util.Set.of("page","pageSize","securityId","startDate","endDate","side"));
        LocalDate start=date(req.getParameter("startDate")), end=date(req.getParameter("endDate"));
        check(start==null || end==null || !start.isAfter(end),ErrorCode.INVALID_MARKET_DATE_RANGE);
        String side=req.getParameter("side");
        check(side==null || Set.of("BUY","SELL").contains(side),ErrorCode.VALIDATION_FAILED);
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(Result.success(service.list(user,q.page(),q.size(),q.security(),start,end,side)));
    }

    private static LocalDate date(String s) {
        if (s==null) return null;
        check(s.matches("[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}"),ErrorCode.INVALID_MARKET_DATE);
        try { return LocalDate.parse(s); }
        catch(DateTimeParseException e) { throw new BusinessException(ErrorCode.INVALID_MARKET_DATE); }
    }
}
