package com.tradesim.fund;

import com.tradesim.enums.ErrorCode;
import com.tradesim.fund.entity.FundFlow;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.fund.mapper.FundFlowMapper;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest
class FundTransferTransactionTest extends FundBatchTwoTestSupport {

    enum Fault { NONE, INSERT_CONSTRAINT, READBACK, CONVERSION }

    @Autowired private TransactionProbe probe;

    @ParameterizedTest
    @CsvSource({"DEPOSIT, INSERT_CONSTRAINT", "WITHDRAW, INSERT_CONSTRAINT",
            "DEPOSIT, READBACK", "WITHDRAW, CONVERSION"})
    void rollsBackChangedBalanceAndLedgerThenRetriesSameKey(String type, Fault fault) {
        Fixture fixture = openFundedAccount();
        var before = snapshot(fixture.accountId());
        String requestId = key();
        boolean deposit = type.equals("DEPOSIT");
        var expected = new BigDecimal(deposit ? "1000012.34" : "999987.66");
        var target = new Target(fixture.accountId(), requestId, fault, expected);
        Runnable transfer = () -> {
            if (deposit) {
                fundService.deposit(fixture.userId(), "12.34", requestId);
            } else {
                fundService.withdraw(fixture.userId(), "12.34", requestId);
            }
        };
        assertTrue(AopUtils.isAopProxy(fundService));
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

        probe.target.set(target);
        try {
            if (fault == Fault.INSERT_CONSTRAINT) {
                RuntimeException failure = assertThrows(RuntimeException.class, transfer::run);
                Throwable root = failure;
                while (root.getCause() != null) {
                    root = root.getCause();
                }
                SQLException sqlError = assertInstanceOf(SQLException.class, root);
                assertEquals(3819, sqlError.getErrorCode());
                assertTrue(sqlError.getMessage().contains("chk_fund_flow_request_id"));
            } else {
                assertError(ErrorCode.INTERNAL_SERVER_ERROR, transfer);
                assertTrue(target.readbackSeen);
            }
        } finally {
            probe.target.set(null);
        }

        assertTrue(target.insertSeen);
        assertNotNull(target.updateConnection);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(before, snapshot(fixture.accountId()));
        assertEquals("ACTIVE", accountStatus(fixture.accountId()));
        assertTrue(checkLedger(fixture).balanced());

        transfer.run();
        var row = snapshot(fixture.accountId()).flows().get(1);
        assertEquals(requestId, row.requestId());
        assertLedger("rollback and retry " + type + " " + fault, fixture, expected.toPlainString(), 2);
    }

    @Test
    void confirmsF001UsesActiveReadCommittedTransaction() {
        TestUser user = createUser();
        openAccount(user);
        Fixture fixture = new Fixture(user, accountId(user));
        var target = new Target(fixture.accountId(), "INIT", Fault.NONE, INITIAL);
        probe.target.set(target);
        try {
            fundService.initializeFunds(user.id());
        } finally {
            probe.target.set(null);
        }
        assertTrue(target.insertSeen);
        assertLedger("F001 physical isolation", fixture, "1000000.00", 1);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfig {
        @Bean
        TransactionProbe transactionProbe(JdbcTemplate jdbc) {
            return new TransactionProbe(jdbc);
        }
    }

    static final class Target {
        final long account;
        final String key;
        final Fault fault;
        final BigDecimal expected;
        Connection updateConnection;
        boolean insertSeen;
        boolean readbackSeen;

        Target(long account, String key, Fault fault, BigDecimal expected) {
            this.account = account;
            this.key = key;
            this.fault = fault;
            this.expected = expected;
        }
    }

    @Intercepts({
            @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}),
            @Signature(type = Executor.class, method = "query",
                    args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
            @Signature(type = Executor.class, method = "query",
                    args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class,
                            CacheKey.class, BoundSql.class})
    })
    static final class TransactionProbe implements Interceptor {

        private final JdbcTemplate jdbc;
        private final AtomicReference<Target> target = new AtomicReference<>();

        TransactionProbe(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public Object intercept(Invocation call) throws Throwable {
            Target active = target.get();
            if (active == null) {
                return call.proceed();
            }
            String statement = ((MappedStatement) call.getArgs()[0]).getId();
            Object parameters = call.getArgs()[1];
            if ((statement.equals(FundAccountMapper.class.getName() + ".deposit")
                    || statement.equals(FundAccountMapper.class.getName() + ".withdraw"))
                    && parameters instanceof Map<?, ?> map && Long.valueOf(active.account).equals(map.get("accountId"))) {
                active.updateConnection = verifyTransaction(call);
            }
            if (statement.equals(FundFlowMapper.class.getName() + ".insert")
                    && parameters instanceof FundFlow flow && active.key.equals(flow.getRequestId())
                    && flow.getAccountId() == active.account) {
                Connection insertConnection = verifyTransaction(call);
                if (!"INIT".equals(active.key)) {
                    assertSame(active.updateConnection, insertConnection);
                }
                assertEquals(active.expected, jdbc.queryForObject(
                        "SELECT available_balance FROM fund_account WHERE account_id = ?", BigDecimal.class, active.account));
                active.insertSeen = true;
                if (active.fault == Fault.INSERT_CONSTRAINT) {
                    flow.setRequestId(" ");
                }
            }
            Object result = call.proceed();
            if (statement.equals(FundFlowMapper.class.getName() + ".findById")
                    && result instanceof List<?> rows && rows.size() == 1
                    && rows.get(0) instanceof FundFlow persisted && active.key.equals(persisted.getRequestId())) {
                assertSame(active.updateConnection, verifyTransaction(call));
                active.readbackSeen = true;
                if (active.fault == Fault.READBACK) {
                    return List.of();
                }
                if (active.fault == Fault.CONVERSION) {
                    persisted.setCreateTime(null);
                }
            }
            return result;
        }

        private Connection verifyTransaction(Invocation call) throws SQLException {
            Connection connection = ((Executor) call.getTarget()).getTransaction().getConnection();
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertFalse(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
            assertFalse(connection.isReadOnly());
            assertFalse(connection.getAutoCommit());
            assertEquals(Connection.TRANSACTION_READ_COMMITTED, connection.getTransactionIsolation());
            assertEquals("READ-COMMITTED", jdbc.queryForObject("SELECT @@transaction_isolation", String.class));
            return connection;
        }
    }
}
