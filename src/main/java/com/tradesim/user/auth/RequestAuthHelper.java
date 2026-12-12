package com.tradesim.user.auth;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.user.vo.UserInfoVO;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

@Component
public class RequestAuthHelper {

    static final String CURRENT_USER = RequestAuthHelper.class.getName() + ".currentUser";

    public Long requireUserId(HttpServletRequest request) {
        return requireIdentity(request).userId();
    }

    public int requireTokenVersion(HttpServletRequest request) {
        return requireIdentity(request).tokenVersion();
    }

    public UserInfoVO requireCurrentUser(HttpServletRequest request) {
        return requireIdentity(request).userInfo();
    }

    private JwtAuthentication.AuthenticatedUser requireIdentity(HttpServletRequest request) {
        if (request.getAttribute(CURRENT_USER) instanceof JwtAuthentication.AuthenticatedUser user) {
            return user;
        }
        throw new BusinessException(ErrorCode.TOKEN_MISSING);
    }
}
