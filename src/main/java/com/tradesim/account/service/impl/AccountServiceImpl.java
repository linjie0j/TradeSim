package com.tradesim.account.service.impl;

import com.tradesim.account.dto.OpenAccountRequest;
import com.tradesim.account.entity.TradeAccount;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.account.service.AccountService;
import com.tradesim.order.mapper.TradeOrderMapper;
import org.springframework.transaction.annotation.Isolation;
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
import com.tradesim.account.dto.UpdateAccountRequest;
import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.mapper.FundAccountMapper;
import java.math.BigDecimal;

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

    private final FundAccountMapper fundAccountMapper;
    private final TradeOrderMapper orders;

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

    // 已销户账户状态
    private static final String CLOSED_STATUS = "CLOSED";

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
     * 修改当前用户的证券账户名称。
     */
    @Override
    @Transactional
    public void updateAccountName(
            Long userId,
            UpdateAccountRequest request) {

        // 1. 校验可信用户ID
        validateUserId(userId);

        // 2. 防止空请求体
        if (request == null) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 3. 复用开户时的名称规范化与校验规则
        String accountName = normalizeAccountName(
                request.getAccountName()
        );

        // 4. 直接执行带有状态条件的原子更新
        int rows = accountMapper.updateAccountName(
                userId,
                accountName
        );

        // 5. 正常更新成功
        if (rows == 1) {
            return;
        }

        // user_id 具有唯一约束，不应该影响多条记录
        if (rows != 0) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 6. 影响行数为0时，以当前读确认账户状态
        TradeAccount account =
                accountMapper.findByUserIdForUpdate(userId);

        // 未开户
        if (account == null) {
            throw new BusinessException(
                    ErrorCode.ACCOUNT_NOT_FOUND
            );
        }

        // 已销户，不允许修改名称
        if (CLOSED_STATUS.equals(account.getStatus())) {
            throw new BusinessException(
                    ErrorCode.ACCOUNT_CLOSED
            );
        }

        // 正常账户修改为相同名称，属于合法的幂等操作
        if (DEFAULT_STATUS.equals(account.getStatus())
                && accountName.equals(account.getAccountName())) {
            return;
        }

        // 其他情况与预期数据库状态不一致
        throw new BusinessException(
                ErrorCode.INTERNAL_SERVER_ERROR
        );
    }

    /**
     * 为当前用户申请模拟证券账户销户。
     *
     * 未初始化资金或全部资金清零时允许销户。
     * 已销户账户重复申请销户时幂等成功。
     * 保留证券账户、资金账户及资金流水历史记录。
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void closeAccount(Long userId) {

        // 1. 校验可信用户ID
        validateUserId(userId);

        // 2. 当前读并锁定本人证券账户
        TradeAccount account =
                accountMapper.findByUserIdForUpdate(userId);

        // 未开户
        if (account == null) {
            throw new BusinessException(
                    ErrorCode.ACCOUNT_NOT_FOUND
            );
        }

        // 3. 已销户时直接返回成功
        // 保留首次销户时间，实现幂等性
        if (CLOSED_STATUS.equals(account.getStatus())) {
            return;
        }

        // 防御性检查账户状态
        if (!DEFAULT_STATUS.equals(account.getStatus())) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 4. 当前读并锁定资金账户
        // 必须遵守先证券账户、后资金账户的加锁顺序
        FundAccount fundAccount =
                fundAccountMapper.findByAccountIdForUpdate(
                        account.getId()
                );

        if (orders.lockHolding(account.getId()) != null || orders.pendingRelease(account.getId())) {
            throw new BusinessException(ErrorCode.ACCOUNT_HAS_POSITION);
        }
        if (orders.lockPending(account.getId()) != null) {
            throw new BusinessException(ErrorCode.PENDING_ORDERS);
        }

        // 5. 已初始化资金时，检查所有资金余额
        if (fundAccount != null) {

            boolean availableIsZero =
                    fundAccount.getAvailableBalance()
                            .compareTo(BigDecimal.ZERO) == 0;

            boolean frozenIsZero =
                    fundAccount.getFrozenBalance()
                            .compareTo(BigDecimal.ZERO) == 0;

            // 任意一类资金余额不为零，均禁止销户
            if (!availableIsZero || !frozenIsZero) {
                throw new BusinessException(
                        ErrorCode.ACCOUNT_HAS_FUNDS
                );
            }
        }

        // 6. 执行原有条件UPDATE完成销户
        int rows = accountMapper.closeAccount(userId);

        // 正常情况下必须影响一条记录
        if (rows != 1) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 7. 方法正常结束后提交事务
        // MySQL自动释放相关事务锁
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
