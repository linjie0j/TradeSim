package com.tradesim.user.controller;

import com.tradesim.pojo.Result;
import com.tradesim.user.auth.JwtAuthentication;
import com.tradesim.user.dto.LoginRequest;
import com.tradesim.user.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;
    private final JwtAuthentication authentication;

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Result<Void>> login(
            @Valid @RequestBody(required = false) LoginRequest request, HttpServletRequest httpRequest) {
        var identity = userService.login(request);
        return successWithCookie(authentication.login(identity, httpRequest));
    }

    @PostMapping(value = "/logout", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Result<Void>> logout(HttpServletRequest request) {
        return successWithCookie(authentication.logout(request));
    }

    private ResponseEntity<Result<Void>> successWithCookie(ResponseCookie cookie) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }
}
