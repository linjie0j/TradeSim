package com.tradesim.fund.controller;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;

import com.tradesim.fund.dto.FundTransferRequest;
import com.tradesim.fund.service.FundService;
import com.tradesim.fund.vo.FundAccountVO;
import com.tradesim.fund.vo.FundFlowVO;
import com.tradesim.fund.vo.FundFlowPageVO;

import com.tradesim.pojo.Result;
import com.tradesim.user.session.SessionAuthHelper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;

import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Enumeration;
import java.util.regex.Pattern;

/**
 * 模拟资金账户控制层。
 */
@RestController
@RequestMapping("/api/v1/funds")
@RequiredArgsConstructor
public class FundController {

    private final FundService fundService;
    private final SessionAuthHelper sessionAuthHelper;


    // ==================== 参数常量 ====================

    private static final String IDEMPOTENCY_HEADER =
            "Idempotency-Key";

    private static final int DEFAULT_PAGE = 1;

    private static final int DEFAULT_PAGE_SIZE = 20;

    private static final int MAX_PAGE_SIZE = 100;

    private static final Pattern REQUEST_ID_PATTERN =
            Pattern.compile(
                    "^[0-9a-f]{8}-[0-9a-f]{4}-"
                            + "[0-9a-f]{4}-[0-9a-f]{4}-"
                            + "[0-9a-f]{12}$"
            );


    // ==================== F001 初始化 ====================

    @PostMapping(
            value = "/me/initialize",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<Void>> initializeFunds(
            HttpServletRequest request) {

        Long userId =
                sessionAuthHelper.requireUserId(request);

        fundService.initializeFunds(userId);

        return ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success());
    }


    // ==================== F002 余额查询 ====================

    @GetMapping(
            value = "/me",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<FundAccountVO>> getMyFunds(
            HttpServletRequest request) {

        Long userId =
                sessionAuthHelper.requireUserId(request);

        FundAccountVO fundAccount =
                fundService.getMyFunds(userId);

        return success(fundAccount);
    }


    // ==================== F003 资金转入 ====================

    @PostMapping(
            value = "/me/deposits",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<FundFlowVO>> deposit(
            HttpServletRequest request,
            @Valid @RequestBody FundTransferRequest body) {

        // 1. 获取可信用户身份
        Long userId =
                sessionAuthHelper.requireUserId(request);

        // 2. 获取并校验幂等请求标识
        String requestId =
                requireIdempotencyKey(request);

        // 3. 执行资金转入
        FundFlowVO result = fundService.deposit(
                userId,
                body.getAmount(),
                requestId
        );

        // 4. 返回实际持久化的流水
        return success(result);
    }


    // ==================== F004 资金转出 ====================

    @PostMapping(
            value = "/me/withdrawals",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<FundFlowVO>> withdraw(
            HttpServletRequest request,
            @Valid @RequestBody FundTransferRequest body) {

        Long userId =
                sessionAuthHelper.requireUserId(request);

        String requestId =
                requireIdempotencyKey(request);

        FundFlowVO result = fundService.withdraw(
                userId,
                body.getAmount(),
                requestId
        );

        return success(result);
    }


    // ==================== F005 流水分页 ====================

    @GetMapping(
            value = "/me/flows",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Result<FundFlowPageVO>> getMyFundFlows(
            HttpServletRequest request) {

        // 1. 获取可信用户身份
        Long userId =
                sessionAuthHelper.requireUserId(request);

        // 2. 解析并校验分页参数
        int page = parsePageParameter(
                request,
                "page",
                DEFAULT_PAGE,
                Integer.MAX_VALUE
        );

        int pageSize = parsePageParameter(
                request,
                "pageSize",
                DEFAULT_PAGE_SIZE,
                MAX_PAGE_SIZE
        );

        // 3. 查询本人资金流水
        FundFlowPageVO result =
                fundService.getMyFundFlows(
                        userId,
                        page,
                        pageSize
                );

        return success(result);
    }


    // ==================== 公共辅助方法 ====================

    /**
     * 获取并严格校验Idempotency-Key。
     *
     * 必须且只能提供一个请求头，
     * 内容必须为标准小写UUID文本。
     */
    private String requireIdempotencyKey(
            HttpServletRequest request) {

        Enumeration<String> headers =
                request.getHeaders(IDEMPOTENCY_HEADER);

        // 请求头缺失
        if (headers == null || !headers.hasMoreElements()) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        String requestId = headers.nextElement();

        // 禁止重复请求头
        if (headers.hasMoreElements()) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 禁止空值、合并值及非法UUID格式
        if (requestId == null
                || !REQUEST_ID_PATTERN.matcher(requestId)
                .matches()) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        return requestId;
    }


    /**
     * 严格解析分页参数。
     *
     * 仅在参数缺失时使用默认值。
     * 禁止空值、重复值、负数及整数溢出。
     */
    private int parsePageParameter(
            HttpServletRequest request,
            String parameterName,
            int defaultValue,
            int maxValue) {

        String[] values =
                request.getParameterValues(parameterName);

        // 参数缺失时使用默认值
        if (values == null) {

            return defaultValue;
        }

        // 禁止重复参数
        if (values.length != 1) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        String value = values[0];

        // 仅允许十进制数字
        if (value == null
                || !value.matches("[0-9]+")) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        int parsedValue;

        try {

            parsedValue = Integer.parseInt(value);

        } catch (NumberFormatException exception) {

            // 包括超过Integer.MAX_VALUE的情况
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 检查业务范围
        if (parsedValue < 1 || parsedValue > maxValue) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        return parsedValue;
    }


    /**
     * 统一构建成功响应。
     */
    private <T> ResponseEntity<Result<T>> success(T data) {

        return ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success(data));
    }


    /**
     * 资金接口专用JSON解析异常处理。
     *
     * 空请求体返回1001。
     * JSON语法、未知字段及字段类型错误返回1002。
     *
     * 不修改其他模块原有错误码契约。
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Void>> handleFundJsonException(
            HttpMessageNotReadableException exception) {

        ErrorCode errorCode =
                exception.getCause() == null
                        ? ErrorCode.VALIDATION_FAILED
                        : ErrorCode.INVALID_JSON;

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .cacheControl(CacheControl.noStore())
                .body(
                        Result.<Void>error(
                                errorCode.getCode(),
                                errorCode.getMessage()
                        )
                );
    }
}