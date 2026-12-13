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

/** Caller owns the trade account and fund row locks. Never commit a posting separately. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
public class FundLedgerService {
    private final FundAccountMapper funds;
    private final FundFlowMapper flows;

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
        reserve(account, orderId, amount, true);
    }

    public void release(FundAccount account, long orderId, BigDecimal amount) {
        reserve(account, orderId, amount, false);
    }

    private void reserve(FundAccount account, long orderId, BigDecimal amount, boolean freeze) {
        require(amount.signum() > 0 && orderId > 0);
        BigDecimal delta = freeze ? amount : amount.negate();
        BigDecimal frozen = account.getFrozenBalance();
        require(funds.moveReserve(account.getAccountId(), delta) == 1);
        record(account.getAccountId(), freeze ? "ORDER_FREEZE" : "ORDER_UNFREEZE",
                delta.negate(), account.getAvailableBalance(), frozen, frozen.add(delta),
                (freeze ? "OF:" : "OU:") + orderId, orderId);
    }

    private FundFlow record(long accountId, String type, BigDecimal amount, BigDecimal available,
                            BigDecimal frozenBefore, BigDecimal frozenAfter, String key, Long orderId) {
        FundFlow flow = new FundFlow();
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
