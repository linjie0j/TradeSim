package com.tradesim.order.service;

import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.fund.service.FundLedgerService;
import com.tradesim.market.mapper.MarketTradeCalendarMapper;
import com.tradesim.order.entity.TradeOrder;
import com.tradesim.order.mapper.BuyMatchingMapper;
import com.tradesim.order.mapper.BuyMatchingMapper.Execution;
import com.tradesim.order.mapper.BuyMatchingMapper.Snapshot;
import com.tradesim.order.mapper.TradeOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static com.tradesim.enums.ErrorCode.*;
import static com.tradesim.order.service.OrderRules.check;

@Service
@RequiredArgsConstructor
public class BuyMatchingWorker {
    private final AccountMapper accounts;
    private final FundAccountMapper funds;
    private final BuyMatchingMapper matching;
    private final TradeOrderMapper orders;
    private final MarketTradeCalendarMapper calendar;
    private final FundLedgerService ledger;
    private final com.tradesim.position.mapper.PositionT1ReleaseMapper proof;
    private final OrderTime time;

    @Transactional(propagation=Propagation.REQUIRES_NEW, isolation=Isolation.READ_COMMITTED,
            rollbackFor=Exception.class, timeout=5)
    public void match(TradeOrder candidate) {
        long account = candidate.getAccountId();
        var owner = accounts.lockById(account);
        if (owner == null || !"ACTIVE".equals(owner.getStatus())) return;
        var fund = funds.findByAccountIdForUpdate(account);
        // The account lock serializes first purchases even when the position does not exist.
        var position = matching.lockPosition(candidate);
        var order = orders.lock(account, candidate.getId());
        if (order == null || !"PENDING".equals(order.getStatus())
                || order.getSecurityId() != candidate.getSecurityId()) return;
        var day = order.getTargetTradeDate();
        if (day == null || !day.equals(candidate.getTargetTradeDate())
                || !OrderTime.close(day).equals(order.getExpireTime()) || time.now().isBefore(order.getExpireTime())) return;
        var trading = calendar.shareDay(day);
        if (trading == null || !Integer.valueOf(1).equals(trading.getIsTradingDay())) return;
        boolean sell = "SELL".equals(order.getSide());
        if (sell && !Boolean.TRUE.equals(proof.trusted(order.getTradeDate(),day))) return;
        var bar = matching.snapshot(day, order.getSecurityId());
        if (bar == null || !"SUCCESS".equals(bar.getStatus())) return;
        check(fund != null, INTERNAL_SERVER_ERROR);
        var now = time.now();
        if (!eligible(bar, order.getOrderPrice(),sell)) {
            check(orders.close(account, order.getId(), "EXPIRED", now) == 1, ORDER_STATE_CONFLICT);
            if (sell) check(orders.releaseShares(order)==1,INTERNAL_SERVER_ERROR);
            else ledger.release(fund, order.getId(), order.getFrozenAmount());
            return;
        }

        var fill = new Execution();
        fill.setOrder(order);
        fill.setConfirmed(now);
        fill.setAccountingEventAt(ledger.eventTime());
        fill.setLogId(bar.getId());
        fill.setPrice(sell ? bar.getOpenPrice().max(order.getOrderPrice())
                : bar.getOpenPrice().min(order.getOrderPrice()));
        fill.setAmount(fill.getPrice().multiply(BigDecimal.valueOf(order.getOrderQuantity()))
                .setScale(2, RoundingMode.HALF_UP));
        fill.setFee(OrderRules.commission(fill.getAmount()));
        if (sell) {
            long q=order.getOrderQuantity();
            check(position!=null && position.getFrozenQuantity()>=q && position.getTotalQuantity()>=q,
                    INTERNAL_SERVER_ERROR);
            var net=fill.getAmount().subtract(fill.getFee());
            check(net.signum()>0, NON_POSITIVE_PROCEEDS);
            var cost=position.getCostAmount();
            long total=position.getTotalQuantity();
            var remaining = total==q ? new BigDecimal("0.0000") :
                    cost.subtract(cost.multiply(BigDecimal.valueOf(q))
                            .divide(BigDecimal.valueOf(total),4,RoundingMode.HALF_UP));
            fill.setAllocatedSellCost(cost.subtract(remaining));
            check(matching.execute(fill)==1 && fill.getId()!=null,INTERNAL_SERVER_ERROR);
            check(matching.sell(order,remaining)==1,INTERNAL_SERVER_ERROR);
            ledger.settleSell(fund,order.getId(),fill.getId(),net,fill.getAccountingEventAt());
        } else {
            fill.setReleaseDate(calendar.shareNextDay(day));
            check(fill.getReleaseDate() != null && calendar.complete(day,fill.getReleaseDate()), MISSING_CALENDAR);
            check(matching.execute(fill) == 1 && fill.getId() != null, INTERNAL_SERVER_ERROR);
            int changed = position == null ? matching.createPosition(fill) : matching.increasePosition(fill);
            check(changed == 1 && matching.scheduleRelease(fill) == 1, INTERNAL_SERVER_ERROR);
            ledger.settleBuy(fund, order.getId(), fill.getId(), order.getFrozenAmount(), fill.getCost(),fill.getAccountingEventAt());
        }
        check(orders.close(account, order.getId(), "FILLED", now) == 1, ORDER_STATE_CONFLICT);
    }

    private static boolean eligible(Snapshot bar, BigDecimal limit, boolean sell) {
        if (!Integer.valueOf(1).equals(bar.getTradeStatus()) || !Integer.valueOf(0).equals(bar.getIsSt())) return false;
        var low = bar.getLowPrice();
        var high = bar.getHighPrice();
        var open = bar.getOpenPrice();
        var close = bar.getClosePrice();
        return low != null && high != null && open != null && close != null && low.signum() > 0
                && low.compareTo(open.min(close)) <= 0 && high.compareTo(open.max(close)) >= 0
                && (sell ? high.compareTo(limit)>=0 : low.compareTo(limit)<=0);
    }
}
