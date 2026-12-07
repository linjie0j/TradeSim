package com.tradesim.fund;

import com.tradesim.enums.ErrorCode;
import com.tradesim.fund.vo.FundFlowVO;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest
class FundTransferConcurrencyTest extends FundBatchTwoTestSupport {

    @RepeatedTest(2)
    void concurrentDepositsDoNotLoseUpdates() throws Exception {
        Fixture account = openFundedAccount();
        var results = parallel(8, i -> fundService.deposit(account.userId(), "100.00", key()));
        assertEquals(8, results.stream().map(FundFlowVO::getFlowId).distinct().count());
        assertLedger("eight deposits", account, "1000800.00", 9);
    }

    @ParameterizedTest
    @CsvSource({"2, 80.00, 1, 20.00", "8, 30.00, 3, 10.00"})
    void competingWithdrawalsPreventOverdraft(int threads, String amount, int approved, String left) throws Exception {
        Fixture account = openFundedAccount();
        leaveBalance(account, "100.00");
        var results = parallel(threads, i -> error(() -> fundService.withdraw(account.userId(), amount, key())));
        assertResults(results, approved, ErrorCode.INSUFFICIENT_BALANCE);
        assertLedger("competing withdrawals " + threads, account, left, approved + 2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void simultaneousEqualKeysReturnIdenticalLedgerRow(boolean deposit) throws Exception {
        Fixture account = openFundedAccount();
        String requestId = key();
        var results = parallel(6, i -> deposit
                ? fundService.deposit(account.userId(), i % 2 == 0 ? "7.0" : "7.00", requestId)
                : fundService.withdraw(account.userId(), i % 2 == 0 ? "7" : "7.00", requestId));
        for (FundFlowVO flow : results) {
            assertFlow(snapshot(account.accountId()).flows().get(1), flow);
        }
        assertLedger(deposit ? "deposit duplicate keys" : "withdraw duplicate keys",
                account, deposit ? "1000007.00" : "999993.00", 2);
    }

    @Test
    void simultaneousDifferentAmountsChooseOnlyOneWinner() throws Exception {
        Fixture account = openFundedAccount();
        String requestId = key();
        var results = parallel(2, i -> error(() ->
                fundService.deposit(account.userId(), i == 0 ? "20" : "30", requestId)));
        assertResults(results, 1, ErrorCode.IDEMPOTENCY_CONFLICT);
        boolean firstWon = results.get(0) == null;
        assertEquals(firstWon ? "20.00" : "30.00", snapshot(account.accountId()).flows().get(1).amount().toPlainString());
        assertLedger("conflicting amounts", account, firstWon ? "1000020.00" : "1000030.00", 2);
    }

    @Test
    void mixedTransfersRemainContinuousInEitherOrder() throws Exception {
        Fixture account = openFundedAccount();
        parallel(8, i -> i < 4
                ? fundService.deposit(account.userId(), "1000", key())
                : fundService.withdraw(account.userId(), "500", key()));
        assertLedger("eight mixed transfers", account, "1002000.00", 9);
    }

    @Test
    void mixedLowBalanceRaceAgreesWithCommittedOrder() throws Exception {
        Fixture account = openFundedAccount();
        leaveBalance(account, "20.00");
        var results = parallel(2, i -> i == 0 ? error(() -> fundService.deposit(account.userId(), "20", key()))
                : error(() -> fundService.withdraw(account.userId(), "35", key())));
        assertNull(results.get(0));
        if (results.get(1) == null) {
            assertEquals("DEPOSIT", snapshot(account.accountId()).flows().get(2).type());
            assertLedger("mixed low balance both succeed", account, "5.00", 4);
        } else {
            assertEquals(ErrorCode.INSUFFICIENT_BALANCE, results.get(1));
            assertLedger("mixed low balance rejected", account, "40.00", 3);
        }
    }

    @Test
    void concurrentDepositsRespectTotalLimit() throws Exception {
        Fixture account = openFundedAccount();
        fundService.deposit(account.userId(), "998999900", key());
        var results = parallel(2, i -> error(() -> fundService.deposit(account.userId(), "80", key())));
        assertResults(results, 1, ErrorCode.FUND_BALANCE_LIMIT_EXCEEDED);
        assertLedger("limit race", account, "999999980.00", 3);
    }

    @RepeatedTest(2)
    void parallelIndependentAccountsAndInitialGrantDoNotShareLedgerScope() throws Exception {
        Fixture a = openFundedAccount();
        Fixture b = openFundedAccount();
        TestUser newUser = createUser();
        openAccount(newUser);
        Fixture c = new Fixture(newUser, accountId(newUser));
        String requestId = key();
        parallel(5, i -> {
            switch (i) {
                case 0 -> fundService.deposit(a.userId(), "100", requestId);
                case 1 -> fundService.deposit(b.userId(), "100", requestId);
                case 2 -> fundService.withdraw(a.userId(), "10", requestId);
                case 3 -> fundService.withdraw(b.userId(), "20", requestId);
                case 4 -> fundService.initializeFunds(c.userId());
                default -> throw new AssertionError(i);
            }
            return true;
        });
        assertLedger("independent A", a, "1000090.00", 3);
        assertLedger("independent B", b, "1000080.00", 3);
        assertLedger("independent C first grant", c, "1000000.00", 1);
    }

    @ParameterizedTest
    @CsvSource({"true, true", "true, false", "false, true", "false, false"})
    void transferAndCloseObserveActualLockOwner(boolean deposit, boolean transferFirst) throws Exception {
        Fixture account = openFundedAccount();
        leaveBalance(account, deposit ? "0.00" : "100.00");
        Runnable transfer = deposit ? () -> fundService.deposit(account.userId(), "40", key())
                : () -> fundService.withdraw(account.userId(), "100", key());
        Runnable close = () -> accountService.closeAccount(account.userId());
        var winner = new CompletableFuture<Long>();
        var release = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        TransactionTemplate held = new TransactionTemplate(transactions.getTransactionManager());
        if (transferFirst) {
            held.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        }
        ErrorCode transferError;
        ErrorCode closeError;
        try {
            Future<ErrorCode> first = pool.submit(() -> {
                try {
                    return held.execute(status -> {
                        long connection = jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class);
                        ErrorCode result = error(transferFirst ? transfer : close);
                        if (result != null) {
                            status.setRollbackOnly();
                        }
                        winner.complete(connection);
                        await(release);
                        return result;
                    });
                } catch (RuntimeException | Error failure) {
                    winner.completeExceptionally(failure);
                    throw failure;
                }
            });
            long blocker = winner.get(12, SECONDS);
            Future<ErrorCode> second = pool.submit(() -> error(transferFirst ? close : transfer));
            confirmLockWait(blocker, second);
            release.countDown();
            ErrorCode firstError = first.get(15, SECONDS);
            ErrorCode secondError = second.get(15, SECONDS);
            transferError = transferFirst ? firstError : secondError;
            closeError = transferFirst ? secondError : firstError;
        } finally {
            release.countDown();
            stop(pool);
        }

        String scenario = (deposit ? "deposit" : "withdrawal") + (transferFirst ? " before close" : " after close");
        if (deposit && transferFirst) {
            assertNull(transferError);
            assertEquals(ErrorCode.ACCOUNT_HAS_FUNDS, closeError);
            assertEquals("ACTIVE", accountStatus(account.accountId()));
            assertLedger(scenario, account, "40.00", 3);
        } else if (deposit) {
            assertEquals(ErrorCode.ACCOUNT_CLOSED, transferError);
            assertNull(closeError);
            assertEquals("CLOSED", accountStatus(account.accountId()));
            assertNotNull(closeTime(account.accountId()));
            assertLedger(scenario, account, "0.00", 2);
        } else {
            assertNull(transferError);
            assertEquals(transferFirst ? null : ErrorCode.ACCOUNT_HAS_FUNDS, closeError);
            assertEquals(transferFirst ? "CLOSED" : "ACTIVE", accountStatus(account.accountId()));
            assertLedger(scenario, account, "0.00", 3);
            if (!transferFirst) {
                accountService.closeAccount(account.userId());
            }
            assertNotNull(closeTime(account.accountId()));
        }
    }

    private void confirmLockWait(long blocker, Future<?> waiting) throws Exception {
        long deadline = System.nanoTime() + SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            int count = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM performance_schema.data_lock_waits w
                    JOIN performance_schema.threads b ON b.THREAD_ID = w.BLOCKING_THREAD_ID
                    JOIN performance_schema.data_locks r ON r.ENGINE = w.ENGINE
                        AND r.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID
                    WHERE b.PROCESSLIST_ID = ? AND r.OBJECT_SCHEMA = DATABASE() AND r.OBJECT_NAME = 'trade_account'
                      AND r.LOCK_TYPE = 'RECORD' AND w.REQUESTING_THREAD_ID <> w.BLOCKING_THREAD_ID
                    """, Integer.class, blocker);
            if (count > 0) {
                assertFalse(waiting.isDone());
                return;
            }
            if (waiting.isDone()) {
                fail("Waiting operation finished early: " + waiting.get());
            }
            TimeUnit.MILLISECONDS.sleep(20);
        }
        fail("No observed InnoDB record lock wait");
    }

    private static void assertResults(List<ErrorCode> results, long successes, ErrorCode expectedFailure) {
        assertEquals(successes, results.stream().filter(result -> result == null).count());
        assertEquals(results.size() - successes, results.stream().filter(expectedFailure::equals).count());
    }

    private static <T> List<T> parallel(int threads, IntFunction<T> work) throws Exception {
        var pool = Executors.newFixedThreadPool(threads);
        var ready = new CountDownLatch(threads);
        var start = new CountDownLatch(1);
        try {
            var futures = new ArrayList<Future<T>>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    await(start);
                    return work.apply(index);
                }));
            }
            await(ready);
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(15, SECONDS));
            }
            return results;
        } finally {
            start.countDown();
            stop(pool);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(15, SECONDS), "Concurrency latch timed out");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }

    private static void stop(ExecutorService pool) throws InterruptedException {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(15, SECONDS));
    }
}
