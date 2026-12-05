package com.tradesim.user.controller;

import com.tradesim.pojo.Result;
import com.tradesim.user.dto.LoginRequest;
import com.tradesim.user.service.UserService;
import com.tradesim.user.session.SessionKeys;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户身份认证控制层。
 *
 * v0.1.0 使用 Servlet HttpSession 管理登录状态。
 * 当前实现登录接口，后续补充退出登录接口。
 *
 * Controller 负责 HTTP 和 Session 操作，
 * Service 负责用户身份及密码验证。
 */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;

    /**
     * 用户登录。
     *
     * POST /api/v1/auth/login
     *
     * 登录成功后创建或更新认证 Session。
     * Session 中只保存 Long 类型用户 ID。
     *
     * JSESSIONID Cookie 由 Servlet 容器自动管理，
     * 不需要自行生成 Session ID 或手动设置登录 Cookie。
     *
     * @param request 登录请求 DTO
     * @param httpRequest 当前 HTTP 请求
     * @return 登录成功响应
     */
    @PostMapping(
            value = "/login",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<Void>> login(
            @Valid @RequestBody(required = false)
            LoginRequest request,
            HttpServletRequest httpRequest) {

        // 1. 先验证用户身份。
        // 任何登录失败都会在这里抛出异常，
        // 不会进入后续 Session 创建或更新逻辑。
        Long userId = userService.login(request);

        // 2. 获取已有 Session，但不主动创建。
        HttpSession session = httpRequest.getSession(false);

        if (session == null) {

            // 没有有效会话时，由 Servlet 容器创建新 Session。
            session = httpRequest.getSession(true);

        } else {

            // 已有有效会话时，更新 Session ID。
            // 防止攻击者利用登录前的 Session ID 劫持登录状态。
            httpRequest.changeSessionId();
        }

        // 3. 保存当前登录用户的 ID。
        // 不保存密码、密码哈希、角色或完整用户实体。
        session.setAttribute(SessionKeys.USER_ID, userId);

        // 4. 返回登录成功响应。
        // Servlet 容器会负责发送对应的 JSESSIONID Cookie。
        return ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }
}