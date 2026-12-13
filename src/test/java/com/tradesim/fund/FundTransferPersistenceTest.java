package com.tradesim.fund;

import com.tradesim.enums.ErrorCode;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest
class FundTransferPersistenceTest extends FundBatchTwoTestSupport {

    @Test
    void realTransfersProduceExactContinuousLedgerAndPersistedResponses() {
        Fixture account = openFundedAccount();
        long user = account.userId();
        String transferKey = key();
        var responses = List.of(fundService.deposit(user, "50000.00", transferKey),
                fundService.withdraw(user, "200000.00", transferKey),
                fundService.deposit(user, "0.10", key()),
                fundService.deposit(user, "0.20", key()));
        var state = snapshot(account.accountId());
        assertEquals(List.of("1000000.00", "50000.00", "-200000.00", "0.10", "0.20"),
                state.flows().stream().map(row -> row.amount().toPlainString()).toList());
        assertEquals(List.of("1000000.00", "1050000.00", "850000.00", "850000.10", "850000.30"),
                state.flows().stream().map(row -> row.after().toPlainString()).toList());
        for (int i = 0; i < responses.size(); i++) {
            assertFlow(state.flows().get(i + 1), responses.get(i));
        }
        assertEquals(transferKey, responses.get(0).getRequestId());
        assertEquals(transferKey, responses.get(1).getRequestId());
        assertLedger("mixed sequential", account, "850000.30", 5);

        Fixture other = openFundedAccount();
        var otherResponse = fundService.deposit(other.userId(), "50000", transferKey);
        assertNotEquals(responses.get(0).getFlowId(), otherResponse.getFlowId());
        assertEquals(state, snapshot(account.accountId()));
        assertLedger("different account same key", other, "1050000.00", 2);
    }

    @Test
    void limitsAreExactAndFailuresPermitSameKeyRetry() {
        Fixture account = openFundedAccount();
        long user = account.userId();
        leaveBalance(account, "0.00");
        String withdrawal = key();
        var zero = snapshot(account.accountId());
        assertError(ErrorCode.INSUFFICIENT_BALANCE, () -> fundService.withdraw(user, "0.01", withdrawal));
        fundService.initializeFunds(user);
        assertEquals(zero, snapshot(account.accountId()));
        fundService.deposit(user, "0.01", key());
        assertEquals("0.00", fundService.withdraw(user, "0.01", withdrawal).getBalanceAfter());
        assertEquals("1000000000.00", fundService.deposit(user, "1000000000.00", key()).getBalanceAfter());

        String deposit = key();
        var limit = snapshot(account.accountId());
        assertError(ErrorCode.FUND_BALANCE_LIMIT_EXCEEDED, () -> fundService.deposit(user, "0.01", deposit));
        assertError(ErrorCode.VALIDATION_FAILED, () -> fundService.deposit(user, "1000000000.01", deposit));
        assertEquals(limit, snapshot(account.accountId()));
        fundService.withdraw(user, "0.01", key());
        var below = snapshot(account.accountId());
        assertError(ErrorCode.INSUFFICIENT_BALANCE,
                () -> fundService.withdraw(user, "1000000000.00", key()));
        assertEquals(below, snapshot(account.accountId()));
        assertEquals(limit.flows(), below.flows().subList(0, limit.flows().size()));
        assertEquals(limit.flows().size() + 1, below.flows().size());
        assertEquals("1000000000.00", fundService.deposit(user, "0.01", deposit).getBalanceAfter());
        assertLedger("amount boundaries and retry", account, "1000000000.00", 7);
    }

    @Test
    void replaysOriginalRowsAfterBalanceChangesAndAfterClose() {
        Fixture account = openFundedAccount();
        long user = account.userId();
        String deposit = key();
        String withdrawal = key();
        var first = fundService.deposit(user, "1000", deposit);
        var finalWithdrawal = fundService.withdraw(user, "1001000.00", withdrawal);
        assertEquals(1, jdbc.update("UPDATE fund_account SET update_time = ? WHERE account_id = ?",
                LocalDateTime.of(2020, 1, 1, 0, 0), account.accountId()));
        var state = snapshot(account.accountId());
        assertFlow(state.flows().get(1), first);
        assertFlow(state.flows().get(2), finalWithdrawal);

        assertFlow(state.flows().get(1), fundService.deposit(user, "1000.0", deposit));
        assertFlow(state.flows().get(2), fundService.withdraw(user, "1001000", withdrawal));
        assertEquals(state, snapshot(account.accountId()));

        accountService.closeAccount(user);
        var closedAt = closeTime(account.accountId());
        assertNotNull(closedAt);
        assertFlow(state.flows().get(1), fundService.deposit(user, "1000.00", deposit));
        assertFlow(state.flows().get(2), fundService.withdraw(user, "1001000.0", withdrawal));
        assertError(ErrorCode.IDEMPOTENCY_CONFLICT, () -> fundService.deposit(user, "1001", deposit));
        assertError(ErrorCode.IDEMPOTENCY_CONFLICT, () -> fundService.withdraw(user, "1", withdrawal));
        assertError(ErrorCode.ACCOUNT_CLOSED, () -> fundService.deposit(user, "0.01", key()));
        assertError(ErrorCode.ACCOUNT_CLOSED, () -> fundService.withdraw(user, "0.01", key()));
        assertEquals(state, snapshot(account.accountId()));
        assertEquals("CLOSED", accountStatus(account.accountId()));
        assertEquals(closedAt, closeTime(account.accountId()));
        assertLedger("closed history and replay", account, "0.00", 3);
    }

    @Test
    void auditorIdentifiesDriftDiscontinuityAndMissingInit() {
        Fixture account = openFundedAccount();
        fundService.deposit(account.userId(), "1", key());
        assertLedger("auditor control", account, "1000001.00", 2);
        assertEquals(1, jdbc.update("UPDATE fund_account SET available_balance = 7.00 WHERE account_id = ?",
                account.accountId()));
        assertEquals(1, jdbc.update("""
                INSERT INTO fund_flow(account_id,flow_type,amount,balance_before,balance_after,request_id,frozen_before,frozen_after)
                VALUES (?,'DEPOSIT',1.00,2.00,3.00,?,0,0)
                """, account.accountId(), key()));
        LedgerCheck damaged = checkLedger(account);
        assertFalse(damaged.balanced());
        assertEquals(1, damaged.incorrectSum());
        assertEquals(1, damaged.brokenLinks());
        assertEquals(1, damaged.incorrectTail());
        assertEquals(1, jdbc.update("DELETE FROM fund_flow WHERE account_id = ? AND flow_type = 'INIT'",
                account.accountId()));
        assertEquals(1, checkLedger(account).invalidInit());
    }
}
