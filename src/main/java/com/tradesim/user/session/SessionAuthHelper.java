package com.tradesim.user.session;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;

import com.tradesim.user.service.UserService;
import com.tradesim.user.vo.UserInfoVO;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/**
 * Session 身份认证辅助组件。
 *
 * 统一处理受保护接口的身份认证逻辑。
 * Controller 可以复用该组件，
 * Service 层不需要依赖 Servlet API。
 */
@Component
@RequiredArgsConstructor
public class SessionAuthHelper {

    private final UserService userService;

    /**
     * 获取经过认证的可信用户ID。
     *
     * 用于证券账户等需要确定当前用户身份的业务接口。
     */
    public Long requireUserId(HttpServletRequest request) {

        return authenticate(request).userId();
    }

    /**
     * 获取经过认证的当前用户信息。
     *
     * 用于原有 GET /api/v1/users/me 接口。
     */
    public UserInfoVO requireCurrentUser(
            HttpServletRequest request) {

        return authenticate(request).userInfo();
    }

    /**
     * 执行完整的 Session 身份认证。
     */
    private AuthenticatedUser authenticate(
            HttpServletRequest request) {

        // 1. 缺少会话 Cookie
        if (!hasSessionCookie(request)) {

            throw new BusinessException(
                    ErrorCode.TOKEN_MISSING
            );
        }

        // 2. 只获取已有会话，不创建新 Session
        HttpSession session = request.getSession(false);

        if (session == null) {

            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID
            );
        }

        // 3. 从服务端 Session 读取认证用户ID
        Object attribute;

        try {

            attribute = session.getAttribute(
                    SessionKeys.USER_ID
            );

        } catch (IllegalStateException e) {

            // 会话可能在读取属性之前已经失效
            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID,
                    e
            );
        }

        // 4. 校验 Session 中的身份数据
        if (!(attribute instanceof Long userId)
                || userId <= 0) {

            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID
            );
        }

        // 5. 检查数据库中的最新用户信息及状态
        UserInfoVO userInfo;

        try {

            userInfo = userService.getCurrentUser(userId);

        } catch (BusinessException e) {

            // 用户不存在或已停用时，销毁认证会话
            if (e.getErrorCode() == ErrorCode.TOKEN_INVALID
                    || e.getErrorCode()
                    == ErrorCode.USER_DISABLED) {

                try {

                    session.invalidate();

                } catch (IllegalStateException ignored) {

                    // 会话已经被销毁，无需重复处理
                }
            }

            // 保留原业务异常。
            // 数据库故障不会被转换成登录凭证无效。
            throw e;
        }

        // 6. 返回可信的认证结果
        return new AuthenticatedUser(userId, userInfo);
    }

    /**
     * 判断客户端是否提供了非空 JSESSIONID。
     */
    private boolean hasSessionCookie(
            HttpServletRequest request) {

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

    /**
     * 组件内部使用的认证结果。
     *
     * 同时保留 Session 用户ID和数据库查询结果，
     * 避免当前用户接口重复查询数据库。
     */
    private record AuthenticatedUser(
            Long userId,
            UserInfoVO userInfo
    ) {
    }
}