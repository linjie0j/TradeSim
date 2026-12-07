package com.tradesim.fund;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest
class FundConcurrencyIntegrationTest extends FundDatabaseTestSupport {

    private static final int INITIALIZERS = 8;
    @Autowired private FundInsertGate fundInsertGate;
    private TestUser user;
    private long accountId;

    @BeforeEach
    void openActiveAccount() {
        user = createUser();
        openAccount(user);
        accountId = accountId(user);
    }

    @RepeatedTest(4)
    void concurrentInitializationGrantsFundsOnlyOnce() throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(INITIALIZERS);
        CountDownLatch ready = new CountDownLatch(INITIALIZERS);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> results = new ArrayList<>();
            for (int i = 0; i < INITIALIZERS; i++) {
                results.add(workers.submit(() -> {
                    ready.countDown();
                    await(start);
                    initialize();
                    return null;
                }));
            }
            await(ready);
            start.countDown();
            for (Future<?> result : results) {
                result.get(15, SECONDS);
            }
            assertEquals("ACTIVE", accountStatus(accountId));
            assertInitialized(accountId);
        } finally {
            start.countDown();
            stop(workers);
        }
    }

    @RepeatedTest(4)
    void simultaneousInitializeAndCloseHaveOnlyLegalOutcomes() throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<ErrorCode> initializeResult = submitRace(workers, ready, start, this::initialize);
            Future<ErrorCode> closeResult = submitRace(workers, ready, start, this::close);
            await(ready);
            start.countDown();

            ErrorCode initialization = initializeResult.get(15, SECONDS);
            assertOutcome(initialization, closeResult.get(15, SECONDS));
            System.out.println("Fund race winner: " + (initialization == null ? "initialize" : "close"));
        } finally {
            start.countDown();
            stop(workers);
        }
    }

    @ParameterizedTest(name = "initialize first = {0}")
    @ValueSource(booleans = {true, false})
    void waitingOperationSeesFirstCommit(boolean initializeFirst) throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch releaseCommit = new CountDownLatch(1);
        CompletableFuture<Long> blocker = new CompletableFuture<>();
        TransactionTemplate holdingTransaction = new TransactionTemplate(transactions.getTransactionManager());
        if (initializeFirst) {
            holdingTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        }
        try {
            Future<?> first = workers.submit(() -> {
                try {
                    holdingTransaction.executeWithoutResult(status -> {
                        long connectionId = jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class);
                        if (initializeFirst) {
                            initialize();
                        } else {
                            close();
                        }
                        // The first operation completed inside this still-open transaction.
                        blocker.complete(connectionId);
                        await(releaseCommit, 20);
                    });
                } catch (RuntimeException | Error failure) {
                    blocker.completeExceptionally(failure);
                    throw failure;
                }
            });
            long blockingConnection = blocker.get(10, SECONDS);

            Future<ErrorCode> waiting = workers.submit(() ->
                    outcome(initializeFirst ? this::close : this::initialize));
            waitForTradeAccountLock(blockingConnection, waiting);

            releaseCommit.countDown();
            first.get(15, SECONDS);
            ErrorCode observed = waiting.get(15, SECONDS);
            assertOutcome(initializeFirst ? null : observed, initializeFirst ? observed : null);
        } finally {
            releaseCommit.countDown();
            stop(workers);
        }
    }

    @Test
    void simultaneousFirstGrantsForTwoAccountsBothCommit() throws Exception {
        TestUser other = createUser();
        openAccount(other);
        long otherId = accountId(other);
        assertUninitialized(accountId);
        assertUninitialized(otherId);

        // Both new IDs lie beyond all existing funded accounts, in the same index gap.
        assertTrue(jdbc.queryForObject("SELECT COALESCE(MAX(account_id), 0) FROM fund_account",
                Long.class) < Math.min(accountId, otherId));

        ExecutorService workers = Executors.newFixedThreadPool(2);
        fundInsertGate.target = new FundInsertGate.Target(Set.of(accountId, otherId), new CountDownLatch(2));
        try {
            Future<?> first = workers.submit(this::initialize);
            Future<?> second = workers.submit(() -> fundService.initializeFunds(other.id()));

            first.get(15, SECONDS);
            second.get(15, SECONDS);

            assertInitialized(accountId);
            assertInitialized(otherId);
        } finally {
            fundInsertGate.target = null;
            stop(workers);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class GateConfiguration {
        @Bean
        FundInsertGate fundInsertGate() {
            return new FundInsertGate();
        }
    }

    @Intercepts(@Signature(type = Executor.class, method = "update",
            args = {MappedStatement.class, Object.class}))
    static final class FundInsertGate implements Interceptor {
        private record Target(Set<Long> accountIds, CountDownLatch arrived) {}

        private volatile Target target;

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            Target active = target;
            MappedStatement statement = (MappedStatement) invocation.getArgs()[0];
            if (active != null
                    && statement.getId().equals(FundAccountMapper.class.getName() + ".insert")
                    && invocation.getArgs()[1] instanceof FundAccount fund
                    && active.accountIds().contains(fund.getAccountId())) {
                // Each request has performed its real locking reads before either tries to INSERT.
                active.arrived().countDown();
                await(active.arrived());
            }
            return invocation.proceed();
        }
    }

    private void waitForTradeAccountLock(long blocker, Future<?> waiting) throws Exception {
        long deadline = System.nanoTime() + SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            int count = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM performance_schema.data_lock_waits w
                    JOIN performance_schema.threads blocking ON blocking.THREAD_ID = w.BLOCKING_THREAD_ID
                    JOIN performance_schema.data_locks requested
                      ON requested.ENGINE = w.ENGINE
                     AND requested.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID
                    WHERE blocking.PROCESSLIST_ID = ?
                      AND w.REQUESTING_THREAD_ID <> w.BLOCKING_THREAD_ID
                      AND requested.OBJECT_SCHEMA = DATABASE()
                      AND requested.OBJECT_NAME = 'trade_account'
                      AND requested.LOCK_TYPE = 'RECORD'
                    """, Integer.class, blocker);
            if (count > 0) {
                assertFalse(waiting.isDone());
                return;
            }
            if (waiting.isDone()) {
                fail("Competing operation ended before requesting a trade_account lock: " + waiting.get());
            }
            TimeUnit.MILLISECONDS.sleep(20);
        }
        fail("MySQL did not report a competing trade_account record-lock request before the deadline");
    }

    private void assertOutcome(ErrorCode initialization, ErrorCode closing) {
        if (initialization == null) {
            assertEquals(ErrorCode.ACCOUNT_HAS_FUNDS, closing);
            assertEquals("ACTIVE", accountStatus(accountId));
            assertNull(closeTime(accountId));
            assertInitialized(accountId);
        } else {
            assertEquals(ErrorCode.ACCOUNT_CLOSED, initialization);
            assertNull(closing);
            assertEquals("CLOSED", accountStatus(accountId));
            assertNotNull(closeTime(accountId));
            assertUninitialized(accountId);
        }
    }

    private void initialize() {
        fundService.initializeFunds(user.id());
    }

    private void close() {
        accountService.closeAccount(user.id());
    }

    private static Future<ErrorCode> submitRace(ExecutorService workers, CountDownLatch ready,
                                               CountDownLatch start, Runnable operation) {
        return workers.submit(() -> {
            ready.countDown();
            await(start);
            return outcome(operation);
        });
    }

    private static ErrorCode outcome(Runnable operation) {
        try {
            operation.run();
            return null;
        } catch (BusinessException error) {
            return error.getErrorCode();
        }
    }

    private static void await(CountDownLatch latch) {
        await(latch, 10);
    }

    private static void await(CountDownLatch latch, int seconds) {
        try {
            assertTrue(latch.await(seconds, SECONDS), "Concurrency coordination timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Worker interrupted", interrupted);
        }
    }

    private static void stop(ExecutorService workers) throws InterruptedException {
        workers.shutdownNow();
        assertTrue(workers.awaitTermination(15, SECONDS), "Concurrent workers did not terminate");
    }
}
