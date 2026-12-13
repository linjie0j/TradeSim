package com.tradesim.order.service;

import com.github.pagehelper.PageHelper;
import com.tradesim.account.entity.TradeAccount;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.exception.BusinessException;
import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.fund.service.FundLedgerService;
import com.tradesim.market.mapper.MarketTradeCalendarMapper;
import com.tradesim.market.mapper.SecurityMapper;
import com.tradesim.order.entity.TradeOrder;
import com.tradesim.order.mapper.TradeOrderMapper;
import com.tradesim.order.vo.OrderViews;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static com.tradesim.enums.ErrorCode.*;
import static com.tradesim.order.service.OrderRules.*;
import static com.tradesim.order.vo.OrderViews.*;
import static org.springframework.transaction.annotation.Isolation.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true, isolation=REPEATABLE_READ)
public class OrderService {
    private final AccountMapper accounts;
    private final FundAccountMapper funds;
    private final FundLedgerService ledger;
    private final TradeOrderMapper orders;
    private final SecurityMapper securities;
    private final MarketTradeCalendarMapper calendar;
    private final OrderTime time;
    private volatile boolean finalized;

    private TradeAccount account(long user, boolean lock) {
        check(user > 0, TOKEN_INVALID);
        TradeAccount account = lock ? accounts.findByUserIdForUpdate(user) : accounts.findByUserId(user);
        check(account != null, ACCOUNT_NOT_FOUND);
        return account;
    }

    private FundAccount balance(TradeAccount account, boolean lock) {
        check("ACTIVE".equals(account.getStatus()), ACCOUNT_CLOSED);
        var row = lock ? funds.findByAccountIdForUpdate(account.getId()) : funds.findByAccountId(account.getId());
        check(row != null, FUND_ACCOUNT_NOT_INITIALIZED);
        return row;
    }

    public Preview preview(long user, Input input) {
        var available = balance(account(user, false), false).getAvailableBalance();
        var stock = securities.findById(input.securityId());
        var quote = calculate(input, stock);
        var now = time.now();
        var day = calendar.findByKey("CN_A", now.toLocalDate());
        return OrderViews.preview(quote, available, reason(stock, day, now, available, quote), now);
    }

    @Transactional(isolation=READ_COMMITTED, rollbackFor=Exception.class)
    public Submission submit(long user, long expectedAccount, String key, Input input) {
        validateKey(key);
        var account = account(user, true);
        long id = account.getId();
        check(id == expectedAccount, ORDER_ACCOUNT_CHANGED);
        TradeOrder existing = orders.byKey(id, key);
        if (existing != null) {
            check(input.matches(existing), ORDER_KEY_CONFLICT);
            return new Submission(false, view(existing, time.now()));
        }

        // Only cache positive readiness for this deployment. Historical replays need no new writes.
        if (!finalized) {
            check(orders.finalizedColumns() == 2, SERVICE_UNAVAILABLE);
            finalized = true;
        }
        var fund = balance(account, true);
        var stock = securities.shareById(input.securityId());
        var quote = calculate(input, stock);
        LocalDate date = time.now().toLocalDate();
        var day = calendar.shareDay(date);
        LocalDateTime accepted = time.now();
        check(accepted.toLocalDate().equals(date), OUTSIDE_SESSION);
        var failure = reason(stock, day, accepted, fund.getAvailableBalance(), quote);
        if (failure != null) throw new BusinessException(failure);

        TradeOrder row = new TradeOrder();
        row.setAccountId(id);
        row.setSecurityId(input.securityId());
        row.setRequestId(key);
        row.setOrderPrice(input.price());
        row.setOrderQuantity(input.quantity());
        row.setOrderAmount(quote.amount());
        row.setEstimatedFee(quote.fee());
        row.setFrozenAmount(quote.reserve());
        row.setTradeDate(date);
        row.setCreateTime(accepted);
        row.setUpdateTime(accepted);
        row.setExpireTime(date.atTime(15, 0));
        row.setStatus("PENDING");
        check(orders.insert(row) == 1 && row.getId() != null, INTERNAL_SERVER_ERROR);
        ledger.freeze(fund, row.getId(), quote.reserve());
        return new Submission(true, view(row, time.now()));
    }

    public Order detail(long user, long id) {
        TradeOrder row = orders.find(account(user, false).getId(), id);
        check(row != null, ORDER_NOT_FOUND);
        return view(row, time.now());
    }

    public Page list(long user, int page, int size, String status, LocalDate start, LocalDate end) {
        long id = account(user, false).getId();
        long offset = (page - 1L) * size;
        try {
            var pagination = PageHelper.<TradeOrder>startPage(page, size, true, false, false);
            pagination.disableAsyncCount();
            pagination.setStartRow(offset).setEndRow(offset + size);
            var rows = orders.list(id, status, start, end);
            check(rows instanceof com.github.pagehelper.Page<?>, INTERNAL_SERVER_ERROR);
            var now = time.now();
            return new Page(pagination.getTotal(), page, size, rows.stream().map(row -> view(row, now)).toList());
        } finally {
            PageHelper.clearPage();
        }
    }
}
