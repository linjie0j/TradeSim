package com.tradesim.user.controller;

import com.tradesim.pojo.Result;

import com.tradesim.user.dto.ChangePasswordRequest;
import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.service.UserService;
import com.tradesim.user.auth.RequestAuthHelper;
import com.tradesim.user.auth.JwtAuthentication;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PatchMapping;
import com.tradesim.user.vo.UserInfoVO;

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

/**
 * 用户模块控制层。
 *
 * 负责用户注册、当前用户信息查询及改密。
 * 公共 JWT 身份认证逻辑由 RequestAuthHelper 负责。
 */
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    private final RequestAuthHelper requestAuthHelper;
    private final JwtAuthentication authentication;

    @PatchMapping(value = "/me/password", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Result<Void>> changePassword(HttpServletRequest request,
            @Valid @RequestBody(required = false) ChangePasswordRequest body) {
        if (!request.getParameterMap().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        }
        userService.changePassword(requestAuthHelper.requireUserId(request),
                requestAuthHelper.requireTokenVersion(request), body);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, authentication.clearCookie(request).toString())
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }

    /**
     * 注册新用户。
     *
     * POST /api/v1/users
     */
    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<Void>> register(
            @Valid @RequestBody(required = false)
            RegisterRequest request) {

        userService.register(request);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }

    /**
     * 获取当前已登录用户的信息。
     *
     * GET /api/v1/users/me
     */
    @GetMapping(
            value = "/me",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<UserInfoVO>> getCurrentUser(
            HttpServletRequest request) {

        // 复用公共 JWT 认证逻辑
        UserInfoVO userInfo =
                requestAuthHelper.requireCurrentUser(request);

        return ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success(userInfo));
    }
}
