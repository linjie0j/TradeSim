package com.tradesim.fund;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInterceptor;
import com.github.pagehelper.autoconfigure.PageHelperProperties;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.enums.ErrorCode;
import com.tradesim.fund.entity.FundFlow;
import com.tradesim.fund.vo.FundFlowPageVO;
import com.tradesim.fund.vo.FundFlowVO;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest
class FundFlowPaginationTest extends FundBatchTwoTestSupport {

    @Autowired private SqlSessionFactory factory;
    @Autowired private PageHelperProperties properties;
    @Autowired private AccountMapper accounts;
    @Autowired private SqlProbe probe;

    @Test
    void bindsPageHelperOnceAndUsesMySqlCountAndLimitOnOnlyTargetQuery() {
        assertEquals(1, factory.getConfiguration().getInterceptors().stream()
                .filter(PageInterceptor.class::isInstance).count());
        assertEquals("mysql", properties.getHelperDialect());
        assertEquals(Boolean.FALSE, properties.getReasonable());
        assertEquals(Boolean.FALSE, properties.getPageSizeZero());
        assertEquals(Boolean.FALSE, properties.getSupportMethodsArguments());
        assertEquals(Boolean.FALSE, properties.getAsyncCount());

        Fixture account = openFundedAccount();
        fundService.deposit(account.userId(), "1", key());
        fundService.withdraw(account.userId(), "1", key());
        Observation observation = new Observation();
        FundFlowPageVO page = observe(observation, account, 2, 1);
        assertPage(page, 3, 2, 1);
        assertEquals("DEPOSIT", page.getRecords().get(0).getFlowType());
        assertEquals(1, observation.counts);
        assertEquals(1, observation.pages);
        assertEquals(1, observation.pageOffset);
        assertEquals(List.of(1L, 1L), observation.limitValues);
        assertSame(observation.countConnection, observation.pageConnection);
        assertTrue(observation.pageSql.contains("order by id desc"));
        assertFalse(observation.pageSql.contains("for update"));
        assertEquals(account.accountId(), accounts.findByUserId(account.userId()).getId());
        assertNull(PageHelper.getLocalPage());
        assertLedger("pagination SQL and connection", account, "1000000.00", 3);
    }

    @Test
    void pagesCoverAllRowsExactlyOnceAndRetainClosedHistory() {
        Fixture account = openFundedAccount();
        for (int i = 0; i < 45; i++) {
            fundService.deposit(account.userId(), "0.01", key());
        }
        fundService.withdraw(account.userId(), "1000000.45", key());
        accountService.closeAccount(account.userId());
        Fixture other = openFundedAccount();
        var stable = snapshot(account.accountId());
        var descending = stable.flows().stream().sorted(Comparator.comparingLong(Flow::id).reversed()).toList();
        for (int pageSize : List.of(1, 20, 100)) {
            int numPages = (descending.size() + pageSize - 1) / pageSize;
            List<String> ids = new ArrayList<>();
            for (int page = 1; page <= numPages; page++) {
                var result = fundService.getMyFundFlows(account.userId(), page, pageSize);
                assertPage(result, 47, page, pageSize);
                ids.addAll(result.getRecords().stream().map(FundFlowVO::getFlowId).toList());
            }
            assertEquals(descending.stream().map(row -> Long.toString(row.id())).toList(), ids);
            var overflow = fundService.getMyFundFlows(account.userId(), numPages + 1, pageSize);
            assertPage(overflow, 47, numPages + 1, pageSize);
            assertTrue(overflow.getRecords().isEmpty());
        }
        var all = fundService.getMyFundFlows(account.userId(), 1, 100).getRecords();
        for (int i = 0; i < all.size(); i++) {
            assertFlow(descending.get(i), all.get(i));
        }
        assertEquals(stable, snapshot(account.accountId()));
        assertEquals(1, fundService.getMyFundFlows(other.userId(), 1, 20).getTotal());
        assertLedger("closed multipage ledger", account, "0.00", 47);
    }

    @ParameterizedTest
    @CsvSource({"2147483647, 1, 2147483646", "2147483647, 100, 214748364600",
            "1073741825, 4, 4294967296", "21474837, 100, 2147483600"})
    void extremePageCarriesLongOffsetAndSkipsOutOfRangeSelect(int page, int size, long offset) {
        Fixture account = openFundedAccount();
        Observation observation = new Observation();
        FundFlowPageVO result = observe(observation, account, page, size);
        assertPage(result, 1, page, size);
        assertTrue(result.getRecords().isEmpty());
        assertEquals(offset, observation.countOffset);
        assertEquals(offset + size, observation.countEnd);
        assertEquals(1, observation.counts);
        assertEquals(0, observation.pages);
        assertNull(PageHelper.getLocalPage());
    }

    enum Fault { SQL, CONVERSION }

    @ParameterizedTest
    @EnumSource(Fault.class)
    void sameThreadRecoversAfterQueryOrConversionFailure(Fault fault) {
        Fixture account = openFundedAccount();
        fundService.deposit(account.userId(), "1", key());
        Observation observation = new Observation();
        observation.fault = fault;
        if (fault == Fault.SQL) {
            assertThrows(DataAccessException.class, () -> observe(observation, account, 1, 1));
        } else {
            assertError(ErrorCode.INTERNAL_SERVER_ERROR, () -> observe(observation, account, 1, 1));
        }
        assertEquals(1, observation.pages);
        assertNull(PageHelper.getLocalPage());
        assertEquals(account.accountId(), accounts.findByUserId(account.userId()).getId());
        var next = fundService.getMyFundFlows(account.userId(), 2, 1);
        assertPage(next, 2, 2, 1);
        assertEquals("INIT", next.getRecords().get(0).getFlowType());
        assertNull(PageHelper.getLocalPage());
    }

    @Test
    void countAndPageUseSameReadOnlyRepeatableReadSnapshotAcrossCommit() throws Exception {
        Fixture account = openFundedAccount();
        var before = snapshot(account.accountId());
        Observation observation = new Observation();
        observation.countDone = new CountDownLatch(1);
        observation.writerDone = new CountDownLatch(1);
        var worker = Executors.newSingleThreadExecutor();
        try {
            var query = worker.submit(() -> observe(observation, account, 1, 20));
            assertTrue(observation.countDone.await(10, SECONDS));
            fundService.deposit(account.userId(), "1", key());
            assertEquals(2, snapshot(account.accountId()).flows().size());
            assertFalse(query.isDone());
            observation.writerDone.countDown();
            var old = query.get(10, SECONDS);
            assertPage(old, 1, 1, 20);
            assertEquals(1, old.getRecords().size());
            assertFlow(before.flows().get(0), old.getRecords().get(0));
        } finally {
            observation.writerDone.countDown();
            worker.shutdownNow();
            assertTrue(worker.awaitTermination(12, SECONDS));
        }
        assertSame(observation.countConnection, observation.pageConnection);
        assertEquals(1, observation.counts);
        assertEquals(1, observation.pages);
        var fresh = fundService.getMyFundFlows(account.userId(), 1, 20);
        assertEquals(2, fresh.getTotal());
        assertEquals(2, fresh.getRecords().size());
        assertLedger("pagination snapshot after writer commit", account, "1000001.00", 2);
    }

    private FundFlowPageVO observe(Observation observation, Fixture fixture, int page, int size) {
        probe.active.set(observation);
        try {
            return fundService.getMyFundFlows(fixture.userId(), page, size);
        } finally {
            probe.active.remove();
        }
    }

    private static void assertPage(FundFlowPageVO result, long total, int page, int size) {
        assertEquals(total, result.getTotal());
        assertEquals(page, result.getPage());
        assertEquals(size, result.getPageSize());
        assertNotNull(result.getRecords());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfig {
        @Bean
        SqlProbe pageSqlProbe() {
            return new SqlProbe();
        }
    }

    static final class Observation {
        int counts;
        int pages;
        long countOffset;
        long countEnd;
        long pageOffset;
        List<Long> limitValues;
        String pageSql;
        Connection countConnection;
        Connection pageConnection;
        CountDownLatch countDone;
        CountDownLatch writerDone;
        Fault fault;
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "query",
            args = {Statement.class, ResultHandler.class}))
    static final class SqlProbe implements Interceptor {

        private final ThreadLocal<Observation> active = new ThreadLocal<>();

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            Observation obs = active.get();
            if (obs == null) {
                return invocation.proceed();
            }
            var sql = ((StatementHandler) invocation.getTarget()).getBoundSql();
            String normalized = sql.getSql().replaceAll("\\s+", " ").strip().toLowerCase(Locale.ROOT);
            Page<?> page = PageHelper.getLocalPage();
            if (!normalized.contains("from fund_flow")) {
                assertNull(page, "The preliminary account queries must precede startPage");
                return invocation.proceed();
            }
            assertNotNull(page);
            assertFalse(page.asyncCount());
            assertEquals(Boolean.FALSE, page.getReasonable());
            assertEquals(Boolean.FALSE, page.getPageSizeZero());
            Connection connection = ((Statement) invocation.getArgs()[0]).getConnection();
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
            assertTrue(connection.isReadOnly());
            assertEquals(Connection.TRANSACTION_REPEATABLE_READ, connection.getTransactionIsolation());
            assertFalse(connection.getAutoCommit());
            if (normalized.startsWith("select count(")) {
                obs.counts++;
                obs.countConnection = connection;
                obs.countOffset = page.getStartRow();
                obs.countEnd = page.getEndRow();
                Object result = invocation.proceed();
                if (obs.countDone != null) {
                    obs.countDone.countDown();
                    assertTrue(obs.writerDone.await(12, SECONDS));
                }
                return result;
            }
            assertTrue(normalized.matches(".* limit \\?(\\s*,\\s*\\?)?"), normalized);
            obs.pages++;
            obs.pageSql = normalized;
            obs.pageConnection = connection;
            obs.pageOffset = page.getStartRow();
            var parameters = (Map<?, ?>) sql.getParameterObject();
            obs.limitValues = sql.getParameterMappings().stream()
                    .filter(mapping -> mapping.getProperty().startsWith("First_PageHelper")
                            || mapping.getProperty().startsWith("Second_PageHelper"))
                    .map(mapping -> ((Number) parameters.get(mapping.getProperty())).longValue())
                    .toList();
            if (obs.fault == Fault.SQL) {
                throw new SQLException("Synthetic pagination statement failure", "HY000");
            }
            Object result = invocation.proceed();
            if (obs.fault == Fault.CONVERSION && result instanceof List<?> rows && rows.get(0) instanceof FundFlow row) {
                row.setCreateTime(null);
            }
            return result;
        }
    }
}
