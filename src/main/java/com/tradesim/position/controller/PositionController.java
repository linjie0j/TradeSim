package com.tradesim.position.controller;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.pojo.Result;
import com.tradesim.pojo.PortfolioQuery;
import static com.tradesim.order.service.OrderRules.*;
import com.tradesim.position.service.PositionQueryService;
import com.tradesim.position.vo.PositionPage;
import com.tradesim.position.vo.PositionView;
import com.tradesim.user.auth.RequestAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value="/api/v1/positions", produces="application/json")
@RequiredArgsConstructor
public class PositionController {
    private final RequestAuthHelper auth;
    private final PositionQueryService service;

    @GetMapping
    public ResponseEntity<Result<PositionPage>> list(HttpServletRequest req) {
        long user=auth.requireUserId(req);
        var q=PortfolioQuery.parse(req,java.util.Set.of("page","pageSize","securityId"));
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(Result.success(service.list(user,q.page(),q.size(),q.security())));
    }

    @GetMapping("/{securityId}")
    public ResponseEntity<Result<PositionView>> detail(HttpServletRequest req,@PathVariable String securityId) {
        long user=auth.requireUserId(req);
        check(req.getParameterMap().isEmpty(),ErrorCode.VALIDATION_FAILED);
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(Result.success(service.detail(user,id(securityId,ErrorCode.VALIDATION_FAILED))));
    }
}
