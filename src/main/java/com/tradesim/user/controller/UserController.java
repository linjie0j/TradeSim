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
}
