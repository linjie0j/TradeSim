package com.tradesim.fund.service;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.entity.FundFlow;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.fund.mapper.FundFlowMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Caller owns the trade account and fund row locks. Never commit a posting separately. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
public class FundLedgerService {
    private final FundAccountMapper funds;
    private final FundFlowMapper flows;

    public LocalDateTime eventTime() { return flows.eventTime(); }

    public void initialize(FundAccount account) {
        require(funds.insert(account) == 1);
        BigDecimal zero = new BigDecimal("0.00");
        record(account.getAccountId(), "INIT", account.getAvailableBalance(), zero, zero, zero, "INIT", null);
    }

    public FundFlow transfer(FundAccount account, BigDecimal signed, String key) {
        long id = account.getAccountId();
        boolean deposit = signed.signum() > 0;
        int changed = deposit ? funds.deposit(id, signed) : funds.withdraw(id, signed.negate());
        require(changed == 1);
        return record(id, deposit ? "DEPOSIT" : "WITHDRAW", signed, account.getAvailableBalance(),
                account.getFrozenBalance(), account.getFrozenBalance(), key, null);
    }

    public void freeze(FundAccount account, long orderId, BigDecimal amount) {
        reserve(account, orderId, amount, true, eventTime());
    }

    public void release(FundAccount account, long orderId, BigDecimal amount) {
        reserve(account, orderId, amount, false, eventTime());
    }

    public void settleSell(FundAccount account,long orderId,long executionId,BigDecimal net,LocalDateTime event) {
        require(orderId>0 && executionId>0 && net.signum()>0);
        var available=account.getAvailableBalance();
        var frozen=account.getFrozenBalance();
        if (available.add(frozen).add(net).compareTo(new BigDecimal("1000000000.00"))>0) {
            org.slf4j.LoggerFactory.getLogger(FundLedgerService.class)
                    .warn("卖出入账超过资金总额上限 order={} 保留冻结股份待重试",orderId);
            throw new BusinessException(ErrorCode.FUND_BALANCE_LIMIT_EXCEEDED);
        }
        require(funds.deposit(account.getAccountId(),net)==1);
        record(account.getAccountId(),"SELL_SETTLEMENT",net,available,frozen,frozen,
                "SS:"+executionId,orderId,executionId,net,event);
    }

    public void settleBuy(FundAccount account, long orderId, long executionId,
                          BigDecimal reserve, BigDecimal cost, LocalDateTime event) {
        BigDecimal before = account.getFrozenBalance();
        BigDecimal refund = reserve.subtract(cost);
        require(orderId > 0 && executionId > 0 && cost.signum() > 0 && refund.signum() >= 0
                && before.compareTo(reserve) >= 0);
        require(funds.spendFrozen(account.getAccountId(), cost) == 1);
        BigDecimal remaining = before.subtract(cost);
        record(account.getAccountId(), "BUY_SETTLEMENT", BigDecimal.ZERO, account.getAvailableBalance(),
                before, remaining, "BS:" + executionId, orderId, executionId, cost, event);
        if (refund.signum() > 0) {
            account.setFrozenBalance(remaining);
            reserve(account, orderId, refund, false, event);
        }
    }

    private void reserve(FundAccount account, long orderId, BigDecimal amount, boolean freeze, LocalDateTime event) {
        require(amount.signum() > 0 && orderId > 0);
        BigDecimal delta = freeze ? amount : amount.negate();
        BigDecimal frozen = account.getFrozenBalance();
        require(funds.moveReserve(account.getAccountId(), delta) == 1);
        record(account.getAccountId(), freeze ? "ORDER_FREEZE" : "ORDER_UNFREEZE",
                delta.negate(), account.getAvailableBalance(), frozen, frozen.add(delta),
                (freeze ? "OF:" : "OU:") + orderId, orderId, null, BigDecimal.ZERO, event);
    }

    private FundFlow record(long accountId, String type, BigDecimal amount, BigDecimal available,
                            BigDecimal frozenBefore, BigDecimal frozenAfter, String key, Long orderId) {
        return record(accountId, type, amount, available, frozenBefore, frozenAfter, key, orderId,
                null, BigDecimal.ZERO, eventTime());
    }

    private FundFlow record(long accountId, String type, BigDecimal amount, BigDecimal available,
                            BigDecimal frozenBefore, BigDecimal frozenAfter, String key, Long orderId,
                            Long executionId, BigDecimal settlement, LocalDateTime event) {
        FundFlow flow = new FundFlow();
        flow.setAccountingEventAt(event);
        flow.setExecutionId(executionId);
        flow.setSettlementAmount(settlement);
        flow.setAccountId(accountId);
        flow.setFlowType(type);
        flow.setAmount(amount);
        flow.setBalanceBefore(available);
        flow.setBalanceAfter(available.add(amount));
        flow.setFrozenBefore(frozenBefore);
        flow.setFrozenAfter(frozenAfter);
        flow.setOrderId(orderId);
        flow.setRequestId(key);
        require(flows.insert(flow) == 1 && flow.getId() != null && flow.getId() > 0);
        return flow;
    }

    private static void require(boolean ok) {
        if (!ok) throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
    }
}
