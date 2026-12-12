package com.tradesim.user.auth;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.user.vo.UserInfoVO;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.ModelAndView;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JwtAuthenticationFilterTest {

    @Test
    void identityIsClearedAfterEachRequestEvenIfTheControllerFails() throws Exception {
        var authentication = mock(JwtAuthentication.class);
        var helper = new RequestAuthHelper();
        var filter = new JwtAuthenticationFilter(authentication, (request, response, handler, error) -> {
            response.setStatus(401);
            return new ModelAndView();
        });
        var first = new MockHttpServletRequest("GET", "/api/v1/users/me");
        when(authentication.authenticate(first))
                .thenReturn(new JwtAuthentication.AuthenticatedUser(8L, 0, mock(UserInfoVO.class)));

        assertThrows(ServletException.class, () -> filter.doFilter(first, new MockHttpServletResponse(),
                (request, response) -> {
                    assertEquals(8L, helper.requireUserId(first));
                    throw new ServletException("downstream failure");
                }));
        assertNull(first.getAttribute(RequestAuthHelper.CURRENT_USER));

        var next = new MockHttpServletRequest("GET", "/api/v1/funds/me");
        var response = new MockHttpServletResponse();
        when(authentication.authenticate(next)).thenThrow(new BusinessException(ErrorCode.TOKEN_MISSING));
        filter.doFilter(next, response, (request, result) -> fail("Anonymous request reached the controller"));
        assertNull(next.getAttribute(RequestAuthHelper.CURRENT_USER));
        assertEquals(401, response.getStatus());
    }
}
