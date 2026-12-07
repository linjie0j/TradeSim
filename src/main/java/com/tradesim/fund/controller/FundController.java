package com.tradesim.fund.controller;

import com.tradesim.fund.service.FundService;
import com.tradesim.fund.vo.FundAccountVO;
import com.tradesim.pojo.Result;
import com.tradesim.user.session.SessionAuthHelper;

import jakarta.servlet.http.HttpServletRequest;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 模拟资金账户控制层。
 *
 * 负责获取认证用户身份、调用资金业务服务、
 * 构建符合API契约的HTTP响应。
 */
@RestController
@RequestMapping("/api/v1/funds")
@RequiredArgsConstructor
public class FundController {

    private final FundService fundService;

    private final SessionAuthHelper sessionAuthHelper;


    /**
     * F001：初始化模拟资金。
     *
     * POST /api/v1/funds/me/initialize
     * 不需要业务请求体。
     */
    @PostMapping(
            value = "/me/initialize",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<Void>> initializeFunds(
            HttpServletRequest request) {

        // 1. 获取服务端认证后的可信用户ID
        Long userId =
                sessionAuthHelper.requireUserId(request);

        // 2. 执行资金初始化业务
        fundService.initializeFunds(userId);

        // 3. 返回统一成功响应
        return ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }


    /**
     * F002：查询本人资金余额。
     *
     * GET /api/v1/funds/me
     */
    @GetMapping(
            value = "/me",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<FundAccountVO>> getMyFunds(
            HttpServletRequest request) {

        // 1. 获取当前认证用户ID
        Long userId =
                sessionAuthHelper.requireUserId(request);

        // 2. 查询本人资金账户
        FundAccountVO fundAccount =
                fundService.getMyFunds(userId);

        // 3. 返回资金余额信息
        return ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success(fundAccount));
    }
}