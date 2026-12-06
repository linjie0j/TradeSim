package com.tradesim.account.service.impl;

import com.tradesim.account.dto.OpenAccountRequest;
import com.tradesim.account.entity.TradeAccount;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.account.service.AccountService;
import com.tradesim.account.vo.AccountInfoVO;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;

import lombok.RequiredArgsConstructor;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.ZoneOffset;

/**
 * 模拟证券账户业务服务实现。
 *
 * 负责账户名称校验、开户、重复开户判断，
 * 以及证券账户实体向响应 VO 的转换。
 */
@Service
@RequiredArgsConstructor
public class AccountServiceImpl implements AccountService {

    private final AccountMapper accountMapper;

    // 新账户默认状态
    private static final String DEFAULT_STATUS = "ACTIVE";

    // 账户名称最大长度，按 Java UTF-16 代码单元计算
    private static final int ACCOUNT_NAME_MAX_LENGTH = 30;

    // 数据库时间统一采用 UTC+08:00
    private static final ZoneOffset DATABASE_TIME_OFFSET =
            ZoneOffset.ofHours(8);

    // 账户所属用户唯一索引名称
    private static final String USER_ID_UNIQUE_KEY =
            "uk_trade_account_user_id";

    /**
     * 为当前认证用户申请模拟证券账户。
     *
     * 一个用户只能拥有一条证券账户记录。
     * 已销户记录同样占用唯一约束，不允许重新开户。
     */
    @Override
    @Transactional
    public void openAccount(
            Long userId,
            OpenAccountRequest request) {

        // 1. 防御性校验服务端传入的认证用户ID
        validateUserId(userId);

        // 2. 校验请求对象
        if (request == null) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 3. 规范化及校验账户名称
        String accountName = normalizeAccountName(
                request.getAccountName()
        );

        // 4. 提前检查是否已经存在证券账户
        TradeAccount existingAccount =
                accountMapper.findByUserId(userId);

        if (existingAccount != null) {

            throw new BusinessException(
                    ErrorCode.ACCOUNT_ALREADY_EXISTS
            );
        }

        // 5. 构建新的证券账户实体
        TradeAccount account = new TradeAccount();

        account.setUserId(userId);
        account.setAccountName(accountName);

        // 新账户状态必须由服务端决定
        account.setStatus(DEFAULT_STATUS);

        // 6. 保存证券账户
        try {

            int rows = accountMapper.insert(account);

            // 检查 INSERT 影响行数
            if (rows != 1) {

                throw new BusinessException(
                        ErrorCode.INTERNAL_SERVER_ERROR
                );
            }

            // 检查数据库生成的主键是否正确回填
            if (account.getId() == null
                    || account.getId() <= 0) {

                throw new BusinessException(
                        ErrorCode.INTERNAL_SERVER_ERROR
                );
            }

        } catch (DuplicateKeyException e) {

            // 并发情况下，两个请求可能都通过了前置查询。
            // 数据库唯一约束负责阻止第二次插入。
            if (isUserIdDuplicate(e)) {

                throw new BusinessException(
                        ErrorCode.ACCOUNT_ALREADY_EXISTS,
                        e
                );
            }

            // 其他重复键异常不能错误映射为重复开户。
            // 继续交给全局异常处理器处理。
            throw e;
        }
    }

    /**
     * 查询当前认证用户的证券账户。
     */
    @Override
    public AccountInfoVO getMyAccount(Long userId) {

        // 1. 防御性校验用户ID
        validateUserId(userId);

        // 2. 根据可信用户ID查询证券账户
        TradeAccount account =
                accountMapper.findByUserId(userId);

        // 3. 未开户时返回对应业务异常
        if (account == null) {

            throw new BusinessException(
                    ErrorCode.ACCOUNT_NOT_FOUND
            );
        }

        // 4. 将数据库实体转换为 API 响应 VO
        return new AccountInfoVO(
                account.getId().toString(),
                account.getAccountName(),
                account.getStatus(),
                account.getCreateTime()
                        .atOffset(DATABASE_TIME_OFFSET),
                account.getUpdateTime()
                        .atOffset(DATABASE_TIME_OFFSET),
                account.getCloseTime() == null
                        ? null
                        : account.getCloseTime()
                        .atOffset(DATABASE_TIME_OFFSET)
        );
    }

    /**
     * 校验服务端认证用户ID。
     */
    private void validateUserId(Long userId) {

        if (userId == null || userId <= 0) {

            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID
            );
        }
    }

    /**
     * 账户名称规范化及校验。
     */
    private String normalizeAccountName(String accountName) {

        if (accountName == null) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 去除首尾 Java 所定义的空白字符
        String normalizedName = accountName.strip();

        // 校验规范化后的账户名称
        if (normalizedName.isBlank()
                || normalizedName.length()
                > ACCOUNT_NAME_MAX_LENGTH) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 禁止 NUL 字符以及不能合法编码的 Unicode 字符串，
        // 避免异常输入被数据库驱动静默替换。
        if (normalizedName.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(normalizedName)) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        return normalizedName;
    }

    /**
     * 判断重复键异常是否属于证券账户 user_id 唯一约束。
     *
     * 必须同时确认：
     * 1. MySQL 错误码为 1062。
     * 2. SQLState 为 23000。
     * 3. 冲突索引是 uk_trade_account_user_id。
     */
    private boolean isUserIdDuplicate(
            DuplicateKeyException exception) {

        Throwable cause = exception.getCause();

        while (cause != null) {

            if (cause instanceof SQLException sqlException) {

                if (sqlException.getErrorCode() == 1062
                        && "23000".equals(
                        sqlException.getSQLState()
                )) {

                    String message = sqlException.getMessage();

                    if (message != null
                            && (
                            message.endsWith(
                                    "for key '"
                                            + USER_ID_UNIQUE_KEY
                                            + "'"
                            )
                                    || message.endsWith(
                                    "for key 'trade_account."
                                            + USER_ID_UNIQUE_KEY
                                            + "'"
                            )
                    )) {

                        return true;
                    }
                }
            }

            cause = cause.getCause();
        }

        return false;
    }
}