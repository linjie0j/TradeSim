package com.tradesim.fund;

import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.entity.FundFlow;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.fund.mapper.FundFlowMapper;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest
class FundTransactionIntegrationTest extends FundDatabaseTestSupport {

    enum FailedInsert {
        FUND_ACCOUNT("chk_fund_account_available_balance"),
        INIT_FLOW("chk_fund_flow_init");

        final String constraint;

        FailedInsert(String constraint) {
            this.constraint = constraint;
        }
    }

    @Autowired private InsertFailure failure;

    @ParameterizedTest
    @EnumSource(FailedInsert.class)
    void rollsBackInitializationWhenMySqlRejectsAnInsert(FailedInsert stage) {
        TestUser user = createUser();
        openAccount(user);
        long accountId = accountId(user);
        assertTrue(AopUtils.isAopProxy(fundService));
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertUninitialized(accountId);

        failure.target.set(new Target(accountId, stage));
        try {
            RuntimeException exception = assertThrows(RuntimeException.class,
                    () -> fundService.initializeFunds(user.id()));
            Throwable root = exception;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            SQLException sqlError = assertInstanceOf(SQLException.class, root);
            assertEquals(3819, sqlError.getErrorCode());
            assertTrue(sqlError.getMessage().contains(stage.constraint));
        } finally {
            failure.target.set(null);
        }

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertUninitialized(accountId);
        assertEquals("ACTIVE", accountStatus(accountId));

        fundService.initializeFunds(user.id());

        assertInitialized(accountId);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FailureConfiguration {
        @Bean
        InsertFailure fundInsertFailure(JdbcTemplate jdbc) {
            return new InsertFailure(jdbc);
        }
    }

    record Target(long accountId, FailedInsert stage) {}

    @Intercepts(@Signature(type = Executor.class, method = "update",
            args = {MappedStatement.class, Object.class}))
    static final class InsertFailure implements Interceptor {

        private final JdbcTemplate jdbc;
        private final AtomicReference<Target> target = new AtomicReference<>();

        InsertFailure(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            Target active = target.get();
            if (active != null) {
                MappedStatement statement = (MappedStatement) invocation.getArgs()[0];
                Object parameter = invocation.getArgs()[1];
                if (active.stage() == FailedInsert.INIT_FLOW
                        && statement.getId().equals(FundFlowMapper.class.getName() + ".insert")
                        && parameter instanceof FundFlow flow && flow.getAccountId() == active.accountId()) {
                    assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                    assertEquals(INITIAL, jdbc.queryForObject("""
                            SELECT available_balance FROM fund_account WHERE account_id = ?
                            """, java.math.BigDecimal.class, active.accountId()));
                    assertEquals("INIT", flow.getRequestId());
                    // Only corrupt the bound test parameter. MySQL executes the real INSERT and rejects it.
                    flow.setRequestId("TEST-INVALID-INIT");
                }
                if (active.stage() == FailedInsert.FUND_ACCOUNT
                        && statement.getId().equals(FundAccountMapper.class.getName() + ".insert")
                        && parameter instanceof FundAccount fund && fund.getAccountId() == active.accountId()) {
                    assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                    fund.setAvailableBalance(INITIAL.negate());
                }
            }
            return invocation.proceed();
        }
    }
}
