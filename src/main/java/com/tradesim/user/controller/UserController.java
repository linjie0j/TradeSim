package com.tradesim.user.controller;

import jakarta.validation.Valid;
import com.tradesim.pojo.Result;
import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.service.UserService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.user.session.SessionKeys;
import com.tradesim.user.vo.UserInfoVO;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import org.springframework.web.bind.annotation.GetMapping;

/**
 * 用户模块控制层。
 *
 * 负责接收客户端的用户相关 HTTP 请求，
 * 调用 UserService 完成业务处理，
 * 并返回符合 TradeSim API 契约的响应。
 *
 * Controller 不直接操作数据库，
 * 不负责密码哈希及核心业务逻辑，
 * 不自行捕获和处理业务异常。
 */
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class UserController {

    /**
     * 用户业务服务接口。
     *
     * 使用构造器依赖注入，
     * 由 Spring 注入 UserService 的具体实现对象。
     */
    private final UserService userService;

    /**
     * 注册新用户。
     *
     * 请求方式：POST
     * 请求路径：/api/v1/users
     * 请求类型：application/json
     *
     * 注册成功时：
     * HTTP 状态码为 201 Created；
     * 业务响应码为 0；
     * data 为 null；
     * 不返回用户实体、密码哈希或 JWT。
     *
     * 注册失败时：
     * 由 Service 抛出相应异常，
     * 后续由全局异常处理器统一处理。
     *
     * @param request 用户注册请求 DTO
     * @return 注册成功响应
     */
    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<Void>> register(
            @Valid @RequestBody(required = false) RegisterRequest request) {

        // 1. 调用 Service 完成注册业务。
        // 如果注册失败，异常将继续向上传播，
        // 不会执行后续成功响应的构建逻辑。
        userService.register(request);

        // 2. 注册成功后构建 HTTP 201 响应。
        // 设置 Cache-Control: no-store，
        // 避免客户端或中间代理缓存注册响应。
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }

    /**
     * 获取当前已登录用户的信息。
     *
     * GET /api/v1/users/me
     *
     * 用户身份只能来源于服务端 Session，
     * 不接受客户端指定的用户 ID。
     *
     * @param request 当前 HTTP 请求
     * @return 当前用户信息
     */
    @GetMapping(
            value = "/me",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<UserInfoVO>> getCurrentUser(
            HttpServletRequest request) {

        // 1. 判断客户端是否提供了非空 JSESSIONID。
        // 缺少凭证与凭证无效对应不同的业务错误码。
        if (!hasSessionCookie(request)) {
            throw new BusinessException(
                    ErrorCode.TOKEN_MISSING
            );
        }

        // 2. 仅获取已有会话，不允许创建新 Session。
        HttpSession session = request.getSession(false);

        if (session == null) {
            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID
            );
        }

        // 3. 从服务端 Session 获取认证用户 ID。
        Object attribute;

        try {
            attribute = session.getAttribute(SessionKeys.USER_ID);
        } catch (IllegalStateException e) {

            // 会话可能在获取后、读取属性前已经失效。
            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID,
                    e
            );
        }

        // 验证 Session 中的身份类型及合法性。
        if (!(attribute instanceof Long userId) || userId <= 0) {
            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID
            );
        }

        // 4. 查询数据库中的最新用户信息。
        UserInfoVO userInfo;

        try {

            userInfo = userService.getCurrentUser(userId);

        } catch (BusinessException e) {

            // 用户不存在或已经停用时，
            // 必须销毁原来的认证会话。
            if (e.getErrorCode() == ErrorCode.TOKEN_INVALID
                    || e.getErrorCode() == ErrorCode.USER_DISABLED) {

                try {
                    session.invalidate();
                } catch (IllegalStateException ignored) {
                    // 会话已经被销毁，目标状态已经达到。
                }
            }

            // 保留原业务异常，由全局异常处理器返回响应。
            // 不将数据库异常等其他异常转换为认证失败。
            throw e;
        }

        // 5. 返回当前用户信息，禁止缓存认证相关响应。
        return ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success(userInfo));
    }

    /**
     * 判断客户端是否携带非空会话 Cookie。
     *
     * 此方法只检查凭证是否存在，
     * 不代表凭证已经通过身份认证。
     *
     * @param request 当前 HTTP 请求
     * @return 是否存在非空 JSESSIONID
     */
    private boolean hasSessionCookie(HttpServletRequest request) {

        Cookie[] cookies = request.getCookies();

        if (cookies == null) {
            return false;
        }

        for (Cookie cookie : cookies) {

            if ("JSESSIONID".equals(cookie.getName())
                    && cookie.getValue() != null
                    && !cookie.getValue().isBlank()) {

                return true;
            }
        }

        return false;
    }
}
