package com.tradesim.fund.service.impl;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;

import com.tradesim.account.entity.TradeAccount;
import com.tradesim.account.mapper.AccountMapper;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;

import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.entity.FundFlow;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.fund.mapper.FundFlowMapper;
import com.tradesim.fund.service.FundService;
import com.tradesim.fund.vo.FundAccountVO;
import com.tradesim.fund.vo.FundFlowVO;
import com.tradesim.fund.vo.FundFlowPageVO;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 模拟资金业务服务实现。
 */
@Service
@RequiredArgsConstructor
public class FundServiceImpl implements FundService {

    private final AccountMapper accountMapper;
    private final FundAccountMapper fundAccountMapper;
    private final FundFlowMapper fundFlowMapper;

    // ==================== 业务常量 ====================

    private static final BigDecimal INITIAL_BALANCE =
            new BigDecimal("1000000.00");

    private static final BigDecimal ZERO_BALANCE =
            new BigDecimal("0.00");

    private static final BigDecimal MIN_AMOUNT =
            new BigDecimal("0.01");

    private static final BigDecimal MAX_AMOUNT =
            new BigDecimal("1000000000.00");

    private static final BigDecimal MAX_TOTAL_BALANCE =
            new BigDecimal("1000000000.00");

    private static final String ACTIVE_STATUS = "ACTIVE";
    private static final String CLOSED_STATUS = "CLOSED";

    private static final String INIT = "INIT";
    private static final String DEPOSIT = "DEPOSIT";
    private static final String WITHDRAW = "WITHDRAW";

    private static final Pattern AMOUNT_PATTERN =
            Pattern.compile(
                    "^(0|[1-9][0-9]{0,9})(\\.[0-9]{1,2})?$"
            );

    private static final Pattern REQUEST_ID_PATTERN =
            Pattern.compile(
                    "^[0-9a-f]{8}-[0-9a-f]{4}-"
                            + "[0-9a-f]{4}-[0-9a-f]{4}-"
                            + "[0-9a-f]{12}$"
            );

    private static final ZoneOffset API_OFFSET =
            ZoneOffset.ofHours(8);

    private static final DateTimeFormatter TIME_FORMATTER =
            DateTimeFormatter.ofPattern(
                    "uuuu-MM-dd'T'HH:mm:ssXXX"
            );


    // ==================== F001 初始化 ====================

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void initializeFunds(Long userId) {

        validateUserId(userId);

        TradeAccount account =
                accountMapper.findByUserIdForUpdate(userId);

        if (account == null) {
            throw new BusinessException(
                    ErrorCode.ACCOUNT_NOT_FOUND
            );
        }

        if (CLOSED_STATUS.equals(account.getStatus())) {
            throw new BusinessException(
                    ErrorCode.ACCOUNT_CLOSED
            );
        }

        if (!ACTIVE_STATUS.equals(account.getStatus())) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        FundAccount existingAccount =
                fundAccountMapper.findByAccountIdForUpdate(
                        account.getId()
                );

        // 已初始化时直接幂等成功
        if (existingAccount != null) {
            return;
        }

        FundAccount fundAccount = new FundAccount();

        fundAccount.setAccountId(account.getId());
        fundAccount.setAvailableBalance(INITIAL_BALANCE);
        fundAccount.setFrozenBalance(ZERO_BALANCE);

        int accountRows =
                fundAccountMapper.insert(fundAccount);

        if (accountRows != 1) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        FundFlow flow = new FundFlow();

        flow.setAccountId(account.getId());
        flow.setFlowType(INIT);
        flow.setAmount(INITIAL_BALANCE);
        flow.setBalanceBefore(ZERO_BALANCE);
        flow.setBalanceAfter(INITIAL_BALANCE);
        flow.setRequestId(INIT);

        int flowRows = fundFlowMapper.insert(flow);

        if (flowRows != 1) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        if (flow.getId() == null || flow.getId() <= 0) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }
    }


    // ==================== F002 余额查询 ====================

    @Override
    @Transactional(readOnly = true)
    public FundAccountVO getMyFunds(Long userId) {

        validateUserId(userId);

        TradeAccount account =
                accountMapper.findByUserId(userId);

        if (account == null) {
            throw new BusinessException(
                    ErrorCode.ACCOUNT_NOT_FOUND
            );
        }

        FundAccount fundAccount =
                fundAccountMapper.findByAccountId(
                        account.getId()
                );

        if (fundAccount == null) {
            throw new BusinessException(
                    ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED
            );
        }

        BigDecimal availableBalance =
                fundAccount.getAvailableBalance();

        BigDecimal frozenBalance =
                fundAccount.getFrozenBalance();

        BigDecimal totalBalance =
                availableBalance.add(frozenBalance);

        return new FundAccountVO(
                account.getId().toString(),
                formatAmount(availableBalance),
                formatAmount(frozenBalance),
                formatAmount(totalBalance)
        );
    }


    // ==================== F003 资金转入 ====================

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FundFlowVO deposit(
            Long userId,
            String amount,
            String requestId) {

        return executeTransfer(
                userId,
                amount,
                requestId,
                DEPOSIT
        );
    }


    // ==================== F004 资金转出 ====================

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FundFlowVO withdraw(
            Long userId,
            String amount,
            String requestId) {

        return executeTransfer(
                userId,
                amount,
                requestId,
                WITHDRAW
        );
    }


    // ==================== 公共资金变动逻辑 ====================

    /**
     * 执行资金转入或转出。
     *
     * 由外部public事务方法调用。
     * 不单独创建事务。
     */
    private FundFlowVO executeTransfer(
            Long userId,
            String rawAmount,
            String requestId,
            String flowType) {

        // 1. 校验用户身份和请求参数

        validateUserId(userId);
        validateRequestId(requestId);

        BigDecimal amount = normalizeAmount(rawAmount);

        boolean isDeposit = DEPOSIT.equals(flowType);

        if (!isDeposit && !WITHDRAW.equals(flowType)) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 流水中的金额带符号：
        // DEPOSIT为正，WITHDRAW为负

        BigDecimal signedAmount =
                isDeposit ? amount : amount.negate();


        // 2. 锁定本人证券账户

        TradeAccount account =
                accountMapper.findByUserIdForUpdate(userId);

        if (account == null) {
            throw new BusinessException(
                    ErrorCode.ACCOUNT_NOT_FOUND
            );
        }

        Long accountId = account.getId();


        // 3. 查询并锁定资金账户

        FundAccount fundAccount =
                fundAccountMapper.findByAccountIdForUpdate(
                        accountId
                );


        // 4. 优先检查历史成功流水
        // 必须在账户状态及当前余额判断之前执行

        if (fundAccount != null) {

            FundFlow existingFlow =
                    fundFlowMapper.findByRequestId(
                            accountId,
                            flowType,
                            requestId
                    );

            if (existingFlow != null) {

                // 比较带符号的规范化金额

                if (existingFlow.getAmount()
                        .compareTo(signedAmount) != 0) {

                    throw new BusinessException(
                            ErrorCode.IDEMPOTENCY_CONFLICT
                    );
                }

                // 相同幂等键、相同金额：
                // 直接返回历史流水，不再操作余额

                return toFlowVO(existingFlow);
            }
        }


        // 5. 新业务检查证券账户状态

        if (CLOSED_STATUS.equals(account.getStatus())) {

            throw new BusinessException(
                    ErrorCode.ACCOUNT_CLOSED
            );
        }

        if (!ACTIVE_STATUS.equals(account.getStatus())) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }


        // 6. 检查资金账户是否初始化

        if (fundAccount == null) {

            throw new BusinessException(
                    ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED
            );
        }


        // 7. 获取当前余额及计算变动后余额

        BigDecimal balanceBefore =
                fundAccount.getAvailableBalance();

        BigDecimal frozenBalance =
                fundAccount.getFrozenBalance();

        BigDecimal balanceAfter =
                balanceBefore.add(signedAmount);


        // 8. 根据业务类型检查金额条件

        if (isDeposit) {

            BigDecimal totalAfter =
                    balanceAfter.add(frozenBalance);

            if (totalAfter.compareTo(
                    MAX_TOTAL_BALANCE) > 0) {

                throw new BusinessException(
                        ErrorCode.FUND_BALANCE_LIMIT_EXCEEDED
                );
            }

        } else {

            if (balanceBefore.compareTo(amount) < 0) {

                throw new BusinessException(
                        ErrorCode.INSUFFICIENT_BALANCE
                );
            }
        }


        // 9. 执行条件UPDATE
        // 两个Mapper方法均接收正数金额

        int updatedRows;

        if (isDeposit) {

            updatedRows = fundAccountMapper.deposit(
                    accountId,
                    amount
            );

        } else {

            updatedRows = fundAccountMapper.withdraw(
                    accountId,
                    amount
            );
        }

        // 已持有账户锁并完成业务条件检查，
        // 正常情况下必须恰好更新一条记录。

        if (updatedRows != 1) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }


        // 10. 创建资金流水

        FundFlow flow = new FundFlow();

        flow.setAccountId(accountId);
        flow.setFlowType(flowType);
        flow.setAmount(signedAmount);
        flow.setBalanceBefore(balanceBefore);
        flow.setBalanceAfter(balanceAfter);
        flow.setRequestId(requestId);


        // 11. 插入资金流水

        int flowRows = fundFlowMapper.insert(flow);

        if (flowRows != 1) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        if (flow.getId() == null || flow.getId() <= 0) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }


        // 12. 查询实际持久化的资金流水

        FundFlow savedFlow =
                fundFlowMapper.findById(
                        accountId,
                        flow.getId()
                );

        if (savedFlow == null) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }


        // 13. 返回实际数据库流水快照
        // public事务方法正常返回后提交事务

        return toFlowVO(savedFlow);
    }


    // ==================== F005 流水分页 ====================

    @Override
    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public FundFlowPageVO getMyFundFlows(
            Long userId,
            int page,
            int pageSize) {

        // 1. 参数校验

        validateUserId(userId);

        if (page < 1 || pageSize < 1 || pageSize > 100) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }


        // 2. 查询本人证券账户

        TradeAccount account =
                accountMapper.findByUserId(userId);

        if (account == null) {

            throw new BusinessException(
                    ErrorCode.ACCOUNT_NOT_FOUND
            );
        }


        // 3. 检查资金账户是否存在
        // CLOSED账户仍允许查询历史流水

        FundAccount fundAccount =
                fundAccountMapper.findByAccountId(
                        account.getId()
                );

        if (fundAccount == null) {

            throw new BusinessException(
                    ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED
            );
        }


        // 4. 使用long计算分页偏移量
        // 防止极大页码产生int乘法溢出

        long offset = (page - 1L) * pageSize;


        try {

            // 5. 启动PageHelper分页
            // 禁止页码自动修正及异步COUNT

            Page<FundFlow> pagination =
                    PageHelper.startPage(
                            page,
                            pageSize,
                            true,
                            false,
                            false
                    );

            pagination.disableAsyncCount();

            pagination.setStartRow(offset);
            pagination.setEndRow(offset + pageSize);


            // 6. 立即执行需要分页的目标Mapper查询

            List<FundFlow> flows =
                    fundFlowMapper.findByAccountId(
                            account.getId()
                    );


            // 7. 确认分页插件实际生效

            if (!(flows instanceof Page<?> pageResult)) {

                throw new BusinessException(
                        ErrorCode.INTERNAL_SERVER_ERROR
                );
            }


            // 8. 在转换普通List前提取分页总数

            long total = pageResult.getTotal();


            // 9. Entity转换为VO

            List<FundFlowVO> records = flows.stream()
                    .map(this::toFlowVO)
                    .toList();


            // 10. 返回统一分页响应

            return new FundFlowPageVO(
                    total,
                    page,
                    pageSize,
                    records
            );

        } finally {

            // 无论查询成功还是失败，都清理分页上下文

            PageHelper.clearPage();
        }
    }


    // ==================== 公共辅助方法 ====================

    /**
     * 校验原始金额并统一为两位小数。
     */
    private BigDecimal normalizeAmount(String rawAmount) {

        if (rawAmount == null
                || !AMOUNT_PATTERN.matcher(rawAmount)
                .matches()) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        BigDecimal amount =
                new BigDecimal(rawAmount);

        if (amount.compareTo(MIN_AMOUNT) < 0
                || amount.compareTo(MAX_AMOUNT) > 0) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        return amount.setScale(
                2,
                RoundingMode.UNNECESSARY
        );
    }


    /**
     * 校验持久化幂等请求标识。
     */
    private void validateRequestId(String requestId) {

        if (requestId == null
                || !REQUEST_ID_PATTERN.matcher(requestId)
                .matches()) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }
    }


    /**
     * 资金流水实体转换为API响应对象。
     */
    private FundFlowVO toFlowVO(FundFlow flow) {

        if (flow == null
                || flow.getId() == null
                || flow.getId() <= 0
                || flow.getAccountId() == null
                || flow.getCreateTime() == null) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        String createTime = flow.getCreateTime()
                .atOffset(API_OFFSET)
                .format(TIME_FORMATTER);

        return new FundFlowVO(
                flow.getId().toString(),
                flow.getAccountId().toString(),
                flow.getFlowType(),
                formatAmount(flow.getAmount()),
                formatAmount(flow.getBalanceBefore()),
                formatAmount(flow.getBalanceAfter()),
                flow.getRequestId(),
                createTime
        );
    }


    /**
     * 将金额格式化为两位小数的字符串。
     */
    private String formatAmount(BigDecimal amount) {

        return amount
                .setScale(2, RoundingMode.UNNECESSARY)
                .toPlainString();
    }


    /**
     * 校验服务端认证获得的可信用户ID。
     */
    private void validateUserId(Long userId) {

        if (userId == null || userId <= 0) {

            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID
            );
        }
    }
}