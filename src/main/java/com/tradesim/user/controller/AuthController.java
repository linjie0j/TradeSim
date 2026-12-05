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
import jakarta.servlet.SessionCookieConfig;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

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

    /**
     * 用户退出登录。
     *
     * POST /api/v1/auth/logout
     *
     * 采用幂等成功语义：
     * 正常退出、未登录、会话过期及重复退出，
     * 都返回成功响应。
     *
     * 退出过程中不得创建新的 Session，
     * 不需要查询数据库中的用户信息。
     *
     * @param request 当前 HTTP 请求
     * @return 退出成功响应
     */
    @PostMapping(
            value = "/logout",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<Void>> logout(
            HttpServletRequest request) {

        // 1. 获取当前已有 Session。
        // 未登录时不能创建新的 Session。
        HttpSession session = request.getSession(false);

        // 2. 销毁服务端会话。
        if (session != null) {

            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {

                // Session 已经失效时，
                // 退出登录的服务端目标状态已经达到。
            }
        }

        // 3. 获取 Servlet 容器的 Session Cookie 配置。
        // 保持退出 Cookie 与登录 Cookie 的作用域一致。
        SessionCookieConfig cookieConfig = request
                .getServletContext()
                .getSessionCookieConfig();

        // 4. 构建用于删除客户端会话 Cookie 的响应头。
        ResponseCookie deleteCookie = ResponseCookie
                .from("JSESSIONID", "")
                .path("/")
                .domain(cookieConfig.getDomain())
                .httpOnly(true)
                .secure(cookieConfig.isSecure() || request.isSecure())
                .sameSite("Lax")
                .maxAge(0)
                .build();

        // 5. 返回退出成功响应并通知客户端删除 Cookie。
        return ResponseEntity
                .ok()
                .header(
                        HttpHeaders.SET_COOKIE,
                        deleteCookie.toString()
                )
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }
}