package com.tradesim.position.service;

import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.position.entity.PositionT1Release;
import com.tradesim.position.entity.TradePosition;
import com.tradesim.position.mapper.PositionT1ReleaseMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import com.tradesim.order.service.OrderTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class T1ReleaseWorker {
    private final OrderTime time;
    private final AccountMapper accounts;
    private final PositionT1ReleaseMapper releases;

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED,
            rollbackFor = Exception.class, timeout = 5)
    public boolean release(long releaseId, LocalDate today) {
        PositionT1Release candidate = releases.findById(releaseId);
        if (candidate == null || !"PENDING".equals(candidate.getStatus()) || candidate.getReleaseDate().isAfter(today)) return false;

        // ADR-005: account -> position -> release. The first read is deliberately the account lock.
        var account = accounts.lockById(candidate.getAccountId());
        if (account == null || !"ACTIVE".equals(account.getStatus())) return false;
        TradePosition position = releases.lockPosition(candidate.getAccountId(), candidate.getSecurityId());
        if (position == null) throw new IllegalStateException("T+1 release position missing");

        // Re-read under the transaction lock so a concurrent worker is harmless.
        candidate = releases.lockById(releaseId);
        if (candidate == null || !"PENDING".equals(candidate.getStatus()) || candidate.getReleaseDate().isAfter(today)) return false;
        var now = time.now();
        if (!candidate.getAccountId().equals(position.getAccountId())
                || !candidate.getSecurityId().equals(position.getSecurityId())
                || candidate.getReleaseDate().isAfter(now.toLocalDate())) return false;
        var execution = releases.findExecution(candidate.getExecutionId());
        if (execution == null || !candidate.getAccountId().equals(execution.getAccountId())
                || !candidate.getSecurityId().equals(execution.getSecurityId())
                || candidate.getQuantity() != execution.getQuantity()
                || !execution.getMarketTradeDate().isBefore(candidate.getReleaseDate())) {
            throw new IllegalStateException("T+1 release execution mismatch");
        }
        if (!Boolean.TRUE.equals(releases.trusted(execution.getMarketTradeDate(),candidate.getReleaseDate()))) {
            log.warn("T+1 日历未确认 release={}", releaseId);
            return false;
        }
        if (releases.pending(candidate) != position.getT1LockedQuantity())
            throw new IllegalStateException("T+1 position and pending releases differ");
        if (position.getT1LockedQuantity() < candidate.getQuantity()) throw new IllegalStateException("T+1 locked quantity insufficient");
        if (releases.releasePosition(candidate.getAccountId(), candidate.getSecurityId(), candidate.getQuantity()) != 1) {
            throw new IllegalStateException("T+1 position update failed");
        }
        if (releases.markReleased(candidate.getId(), today, now) != 1) {
            throw new IllegalStateException("T+1 release state update failed");
        }
        return true;
    }
}
