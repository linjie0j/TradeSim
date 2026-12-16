package com.tradesim.order.service;

import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.fund.service.FundLedgerService;
import com.tradesim.order.mapper.TradeOrderMapper;
import com.tradesim.order.vo.OrderViews.Order;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import static com.tradesim.enums.ErrorCode.*;
import static com.tradesim.order.service.OrderRules.check;
import static com.tradesim.order.vo.OrderViews.view;

@Service
@RequiredArgsConstructor
public class OrderReleaseService {
    private final AccountMapper accounts;
    private final FundAccountMapper funds;
    private final TradeOrderMapper orders;
    private final FundLedgerService ledger;
    private final com.tradesim.position.mapper.PositionT1ReleaseMapper positions;
    private final OrderTime time;

    @Transactional(isolation=Isolation.READ_COMMITTED, rollbackFor=Exception.class)
    public Order cancel(long user, long id) {
        check(user > 0, TOKEN_INVALID);
        var owner = accounts.findByUserIdForUpdate(user);
        check(owner != null, ACCOUNT_NOT_FOUND);
        long account = owner.getId();
        var fund = funds.findByAccountIdForUpdate(account);
        var candidate=orders.find(account,id);
        if (candidate!=null && "SELL".equals(candidate.getSide()))
            positions.lockPosition(account,candidate.getSecurityId());
        var row = orders.lock(account, id);
        check(row != null && row.getAccountId() == account, ORDER_NOT_FOUND);
        var now = time.now();
        boolean due = !now.isBefore(row.getExpireTime());
        if (!"PENDING".equals(row.getStatus()) || due) return view(row, now);
        check(fund != null, INTERNAL_SERVER_ERROR);
        String terminal = "CANCELED";
        if (orders.close(account, id, terminal, now) != 1) {
            var actual = orders.lock(account, id);
            check(actual != null && !"PENDING".equals(actual.getStatus()), ORDER_STATE_CONFLICT);
            return view(actual, now);
        }
        if ("SELL".equals(row.getSide())) check(orders.releaseShares(row)==1,INTERNAL_SERVER_ERROR);
        else ledger.release(fund, id, row.getFrozenAmount());
        row.setStatus(terminal);
        row.setUpdateTime(now);
        row.setCloseTime(now);
        return view(row, now);
    }
}
