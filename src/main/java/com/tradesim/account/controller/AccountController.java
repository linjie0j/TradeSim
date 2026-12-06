package com.tradesim.account.controller;

import com.tradesim.account.dto.OpenAccountRequest;
import com.tradesim.account.service.AccountService;
import com.tradesim.account.vo.AccountInfoVO;

import com.tradesim.pojo.Result;
import com.tradesim.user.session.SessionAuthHelper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tradesim.account.dto.UpdateAccountRequest;
import org.springframework.web.bind.annotation.PatchMapping;

/**
 * 模拟证券账户控制层。
 *
 * 负责接收客户端请求、获取认证用户身份，
 * 调用证券账户业务服务并构建 HTTP 响应。
 */
@RestController
@RequestMapping("/api/v1/accounts")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;

    private final SessionAuthHelper sessionAuthHelper;

    /**
     * 申请模拟证券账户。
     *
     * POST /api/v1/accounts
     *
     * 开户成功返回 HTTP 201。
     */
    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<Void>> openAccount(
            @Valid @RequestBody(required = false)
            OpenAccountRequest request,

            HttpServletRequest httpRequest) {

        // 1. 从服务端 Session 获取可信用户身份
        Long userId =
                sessionAuthHelper.requireUserId(httpRequest);

        // 2. 调用 Service 完成开户
        accountService.openAccount(userId, request);

        // 3. 返回开户成功响应
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }

    /**
     * 查询本人模拟证券账户。
     *
     * GET /api/v1/accounts/me
     *
     * 不接收客户端指定的用户ID。
     */
    @GetMapping(
            value = "/me",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<AccountInfoVO>> getMyAccount(
            HttpServletRequest request) {

        // 1. 获取当前认证用户ID
        Long userId =
                sessionAuthHelper.requireUserId(request);

        // 2. 查询该用户自己的证券账户
        AccountInfoVO accountInfo =
                accountService.getMyAccount(userId);

        // 3. 返回账户信息
        return ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success(accountInfo));
    }

    /**
     * 修改本人模拟证券账户名称。
     *
     * PATCH /api/v1/accounts/me
     */
    @PatchMapping(
            value = "/me",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<Void>> updateAccountName(
            @Valid @RequestBody(required = false)
            UpdateAccountRequest request,
            HttpServletRequest httpRequest) {

        // 从服务端 Session 获取可信用户身份
        Long userId =
                sessionAuthHelper.requireUserId(httpRequest);

        // 执行账户名称修改
        accountService.updateAccountName(userId, request);

        return ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }

    /**
     * 申请本人模拟证券账户销户。
     *
     * POST /api/v1/accounts/me/close
     *
     * 不需要请求体。
     */
    @PostMapping(
            value = "/me/close",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<Void>> closeAccount(
            HttpServletRequest httpRequest) {

        // 获取当前认证用户ID
        Long userId =
                sessionAuthHelper.requireUserId(httpRequest);

        // 执行销户业务
        accountService.closeAccount(userId);

        return ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }
}