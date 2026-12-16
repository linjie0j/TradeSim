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
    private final com.tradesim.position.mapper.PositionT1ReleaseMapper positions;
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
        var target = calendar.nextDay(now.toLocalDate());
        if (target != null && !calendar.complete(now.toLocalDate(),target)) target=null;
        var failure = reason(stock, day, now, available, quote);
        if (failure == null && target == null) failure = MISSING_CALENDAR;
        return OrderViews.preview(quote, available, failure, now, target);
    }

    public record SellPreview(String securityId,String securityCode,String securityName,String orderPrice,
            int orderQuantity,String totalQuantity,String availableQuantity,String frozenQuantity,
            String t1LockedQuantity,int estimatedFrozenQuantity,String orderAmount,String estimatedCommission,
            String estimatedNetProceeds,LocalDate targetTradeDate,boolean canSubmit,Integer reasonCode,String reasonMessage) {}

    private com.tradesim.enums.ErrorCode sellReason(Input input,Quote quote,
            com.tradesim.position.entity.TradePosition position,LocalDate day,LocalDate target) {
        if (target==null || !Boolean.TRUE.equals(positions.trusted(day,target))) return MISSING_CALENDAR;
        if (position==null || position.getAvailableQuantity()<input.quantity()) return INSUFFICIENT_SHARES;
        return quote.amount().compareTo(quote.fee())<=0 ? NON_POSITIVE_PROCEEDS : null;
    }

    public SellPreview sellPreview(long user,Input input) {
        check(input.sell(),VALIDATION_FAILED);
        var owner=account(user,false);
        var fund=balance(owner,false);
        var stock=securities.findById(input.securityId());
        var pos=orders.holding(owner.getId(),input.securityId());
        var quote=calculate(input,stock,pos);
        var now=time.now();
        var date=now.toLocalDate();
        var target=calendar.nextDay(date);
        var error=reason(stock,calendar.findByKey("CN_A",date),now,fund.getAvailableBalance(),quote);
        if (error==null) error=sellReason(input,quote,pos,date,target);
        return new SellPreview(""+input.securityId(),stock.getCode(),stock.getName(),input.price().toPlainString(),
                input.quantity(),pos==null?"0":""+pos.getTotalQuantity(),pos==null?"0":""+pos.getAvailableQuantity(),
                pos==null?"0":""+pos.getFrozenQuantity(),pos==null?"0":""+pos.getT1LockedQuantity(),
                input.quantity(),quote.amount().toPlainString(),quote.fee().toPlainString(),
                quote.amount().subtract(quote.fee()).toPlainString(),error==MISSING_CALENDAR?null:target,
                error==null,error==null?null:error.getCode(),error==null?null:error.getMessage());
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
        var pos = input.sell() ? positions.lockPosition(id,input.securityId()) : null;
        var stock = securities.shareById(input.securityId());
        var quote = calculate(input, stock, pos);
        LocalDate date = time.now().toLocalDate();
        var day = calendar.shareDay(date);
        var target = calendar.shareNextDay(date);
        LocalDateTime accepted = time.now();
        check(accepted.toLocalDate().equals(date), OUTSIDE_SESSION);
        var failure = reason(stock, day, accepted, fund.getAvailableBalance(), quote);
        if (failure==null && input.sell()) failure=sellReason(input,quote,pos,date,target);
        if (failure != null) throw new BusinessException(failure);

        check(target != null && calendar.complete(date,target), MISSING_CALENDAR);
        TradeOrder row = new TradeOrder();
        row.setSide(input.side());
        row.setTargetTradeDate(target);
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
        row.setExpireTime(OrderTime.close(target));
        row.setStatus("PENDING");
        check(orders.insert(row) == 1 && row.getId() != null, INTERNAL_SERVER_ERROR);
        if (input.sell()) check(orders.freezeShares(row)==1,INSUFFICIENT_SHARES);
        else ledger.freeze(fund, row.getId(), quote.reserve());
        return new Submission(true, view(row, time.now()));
    }

    public Order detail(long user, long id) {
        TradeOrder row = orders.find(account(user, false).getId(), id);
        check(row != null, ORDER_NOT_FOUND);
        return view(row, time.now());
    }

    public Page list(long user, int page, int size, String status, LocalDate start, LocalDate end) {
        return list(user,page,size,status,start,end,null);
    }

    public Page list(long user,int page,int size,String status,LocalDate start,LocalDate end,String side) {
        long id = account(user, false).getId();
        long offset = (page - 1L) * size;
        try {
            var pagination = PageHelper.<TradeOrder>startPage(page, size, true, false, false);
            pagination.disableAsyncCount();
            pagination.setStartRow(offset).setEndRow(offset + size);
            var rows = orders.list(id, status, start, end,side);
            check(rows instanceof com.github.pagehelper.Page<?>, INTERNAL_SERVER_ERROR);
            var now = time.now();
            return new Page(pagination.getTotal(), page, size, rows.stream().map(row -> view(row, now)).toList());
        } finally {
            PageHelper.clearPage();
        }
    }
}
