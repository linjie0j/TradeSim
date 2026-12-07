package com.tradesim.fund.service.impl;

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

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 模拟资金账户业务服务实现。
 *
 * 负责资金初始化、初始化幂等控制、
 * 资金流水记录及余额查询。
 */
@Service
@RequiredArgsConstructor
public class FundServiceImpl implements FundService {

    private final AccountMapper accountMapper;

    private final FundAccountMapper fundAccountMapper;

    private final FundFlowMapper fundFlowMapper;

    // 固定初始模拟资金：100万元
    private static final BigDecimal INITIAL_BALANCE =
            new BigDecimal("1000000.00");

    // 统一的两位小数零金额
    private static final BigDecimal ZERO_BALANCE =
            new BigDecimal("0.00");

    // 证券账户状态
    private static final String ACTIVE_STATUS = "ACTIVE";

    private static final String CLOSED_STATUS = "CLOSED";

    // 初始化流水类型及固定请求ID
    private static final String INIT = "INIT";


    /**
     * 初始化模拟资金。
     *
     * 资金账户与初始化流水必须在同一个事务内写入。
     */
    @Override
    // 缺失资金行的当前读无需锁住其他账户可能使用的索引间隙；
    // 同一账户仍由先取得的证券账户行锁串行化。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void initializeFunds(Long userId) {

        // 1. 校验服务端认证获得的用户ID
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

        // 3. 检查证券账户状态
        if (CLOSED_STATUS.equals(account.getStatus())) {
            throw new BusinessException(
                    ErrorCode.ACCOUNT_CLOSED
            );
        }

        // 防御性检查非预期账户状态
        if (!ACTIVE_STATUS.equals(account.getStatus())) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 4. 当前读检查资金账户是否已经存在
        FundAccount existingAccount =
                fundAccountMapper.findByAccountIdForUpdate(
                        account.getId()
                );

        // 已初始化，直接返回成功
        // 不重复发放资金，不新增流水
        if (existingAccount != null) {
            return;
        }

        // 5. 创建资金账户实体
        FundAccount fundAccount = new FundAccount();

        fundAccount.setAccountId(account.getId());

        fundAccount.setAvailableBalance(INITIAL_BALANCE);

        fundAccount.setFrozenBalance(ZERO_BALANCE);

        // 6. 插入资金账户
        int accountRows =
                fundAccountMapper.insert(fundAccount);

        if (accountRows != 1) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 7. 创建INIT初始化流水
        FundFlow flow = new FundFlow();

        flow.setAccountId(account.getId());

        flow.setFlowType(INIT);

        flow.setAmount(INITIAL_BALANCE);

        flow.setBalanceBefore(ZERO_BALANCE);

        flow.setBalanceAfter(INITIAL_BALANCE);

        flow.setRequestId(INIT);

        // 8. 插入初始化资金流水
        int flowRows = fundFlowMapper.insert(flow);

        if (flowRows != 1) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 9. 检查流水主键是否正确回填
        if (flow.getId() == null || flow.getId() <= 0) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 方法正常结束后，Spring提交事务
        // MySQL自动释放相关事务锁
    }


    /**
     * 查询本人资金余额。
     *
     * 已销户的历史资金账户仍然允许查询。
     */
    @Override
    @Transactional(readOnly = true)
    public FundAccountVO getMyFunds(Long userId) {

        // 1. 校验可信用户ID
        validateUserId(userId);

        // 2. 查询本人证券账户
        TradeAccount account =
                accountMapper.findByUserId(userId);

        if (account == null) {
            throw new BusinessException(
                    ErrorCode.ACCOUNT_NOT_FOUND
            );
        }

        // 3. 查询本人资金账户
        FundAccount fundAccount =
                fundAccountMapper.findByAccountId(
                        account.getId()
                );

        // 尚未初始化资金
        if (fundAccount == null) {
            throw new BusinessException(
                    ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED
            );
        }

        // 4. 获取可用资金及冻结资金
        BigDecimal availableBalance =
                fundAccount.getAvailableBalance();

        BigDecimal frozenBalance =
                fundAccount.getFrozenBalance();

        // 5. 使用BigDecimal计算总资金
        BigDecimal totalBalance =
                availableBalance.add(frozenBalance);

        // 6. 将资金账户转换为API响应VO
        return new FundAccountVO(
                account.getId().toString(),
                formatAmount(availableBalance),
                formatAmount(frozenBalance),
                formatAmount(totalBalance)
        );
    }


    /**
     * 将金额转换为两位小数的十进制字符串。
     *
     * 禁止静默舍入实际账务金额。
     */
    private String formatAmount(BigDecimal amount) {

        return amount
                .setScale(2, RoundingMode.UNNECESSARY)
                .toPlainString();
    }


    /**
     * 防御性校验服务端认证获得的用户ID。
     */
    private void validateUserId(Long userId) {

        if (userId == null || userId <= 0) {
            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID
            );
        }
    }
}