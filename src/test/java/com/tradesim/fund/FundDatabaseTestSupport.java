package com.tradesim.fund;

import com.tradesim.testing.JwtCookieFixtures;
import com.tradesim.account.dto.OpenAccountRequest;
import com.tradesim.account.service.AccountService;
import com.tradesim.fund.service.FundService;
import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

abstract class FundDatabaseTestSupport {

    static final String PASSWORD = "Trade1234";
    static final BigDecimal INITIAL = new BigDecimal("1000000.00");
    static final BigDecimal ZERO = new BigDecimal("0.00");

    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired AccountService accountService;
    @Autowired FundService fundService;
    @Autowired private UserService userService;

    protected final JwtCookieFixtures jwtCookies = new JwtCookieFixtures();

    private final List<TestUser> users = new ArrayList<>();

    record TestUser(long id, String username) {}
    record Balance(long accountId, BigDecimal available, BigDecimal frozen,
                   LocalDateTime created, LocalDateTime updated) {}
    record Flow(long id, long accountId, String type, String requestId, BigDecimal amount,
                BigDecimal before, BigDecimal after, LocalDateTime created) {}
    record Snapshot(List<Balance> balances, List<Flow> flows) {}

    String newUsername() {
        return "ft_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    TestUser rememberUser(String username) {
        Long id = jdbc.queryForObject("SELECT id FROM sys_user WHERE BINARY username = ?", Long.class, username);
        TestUser user = new TestUser(id, username);
        users.add(user);
        return user;
    }

    TestUser createUser() {
        RegisterRequest request = new RegisterRequest();
        request.setUsername(newUsername());
        request.setPassword(PASSWORD);
        userService.register(request);
        return rememberUser(request.getUsername());
    }

    void openAccount(TestUser user) {
        OpenAccountRequest request = new OpenAccountRequest();
        request.setAccountName("资金集成测试账户");
        accountService.openAccount(user.id(), request);
    }

    long accountId(TestUser user) {
        return jdbc.queryForObject("SELECT id FROM trade_account WHERE user_id = ?", Long.class, user.id());
    }

    String accountStatus(long accountId) {
        return jdbc.queryForObject("SELECT status FROM trade_account WHERE id = ?", String.class, accountId);
    }

    LocalDateTime closeTime(long accountId) {
        return jdbc.queryForObject("SELECT close_time FROM trade_account WHERE id = ?", LocalDateTime.class, accountId);
    }

    Snapshot snapshot(long accountId) {
        List<Balance> balances = jdbc.query("""
                SELECT account_id, available_balance, frozen_balance, create_time, update_time
                FROM fund_account WHERE account_id = ?
                """, (rs, row) -> new Balance(rs.getLong("account_id"), rs.getBigDecimal("available_balance"),
                rs.getBigDecimal("frozen_balance"), rs.getObject("create_time", LocalDateTime.class),
                rs.getObject("update_time", LocalDateTime.class)), accountId);
        List<Flow> flows = jdbc.query("""
                SELECT id, account_id, flow_type, request_id, amount, balance_before, balance_after, create_time
                FROM fund_flow WHERE account_id = ? ORDER BY id
                """, (rs, row) -> new Flow(rs.getLong("id"), rs.getLong("account_id"), rs.getString("flow_type"),
                rs.getString("request_id"), rs.getBigDecimal("amount"), rs.getBigDecimal("balance_before"),
                rs.getBigDecimal("balance_after"), rs.getObject("create_time", LocalDateTime.class)), accountId);
        return new Snapshot(balances, flows);
    }

    Snapshot assertInitialized(long accountId) {
        Snapshot state = snapshot(accountId);
        assertEquals(1, state.balances().size());
        assertEquals(1, state.flows().size());
        Balance balance = state.balances().get(0);
        Flow flow = state.flows().get(0);
        assertEquals(accountId, balance.accountId());
        assertEquals(INITIAL, balance.available());
        assertEquals(ZERO, balance.frozen());
        assertNotNull(balance.created());
        assertEquals(balance.created(), balance.updated());
        assertTrue(flow.id() > 0);
        assertEquals(accountId, flow.accountId());
        assertEquals("INIT", flow.type());
        assertEquals("INIT", flow.requestId());
        assertEquals(INITIAL, flow.amount());
        assertEquals(ZERO, flow.before());
        assertEquals(INITIAL, flow.after());
        assertNotNull(flow.created());
        assertFalse(flow.created().isBefore(balance.created()));
        return state;
    }

    void assertUninitialized(long accountId) {
        assertEquals(new Snapshot(List.of(), List.of()), snapshot(accountId));
    }

    void withdrawAllForTest(long accountId) {
        transactions.executeWithoutResult(status -> {
            assertEquals(1, jdbc.update("""
                    UPDATE fund_account SET available_balance = 0, update_time = CURRENT_TIMESTAMP
                    WHERE account_id = ? AND available_balance = ? AND frozen_balance = 0
                    """, accountId, INITIAL));
            assertEquals(1, jdbc.update("""
                    INSERT INTO fund_flow (account_id, flow_type, amount, balance_before, balance_after, request_id,frozen_before,frozen_after)
                    VALUES (?, 'WITHDRAW', ?, ?, 0.00, 'TEST-WITHDRAW',0,0)
                    """, accountId, INITIAL.negate(), INITIAL));
        });
    }

    @AfterEach
    void cleanUpFundFixtures() {
        jwtCookies.cleanUp(jdbc);
        for (TestUser user : users) {
            transactions.executeWithoutResult(status -> {
                List<Long> accountIds = jdbc.queryForList("""
                        SELECT a.id FROM trade_account a JOIN sys_user u ON u.id = a.user_id
                        WHERE u.id = ? AND BINARY u.username = ?
                        """, Long.class, user.id(), user.username());
                for (long accountId : accountIds) {
                    jdbc.update("DELETE FROM fund_flow WHERE account_id = ?", accountId);
                    jdbc.update("DELETE FROM fund_account WHERE account_id = ?", accountId);
                    assertUninitialized(accountId);
                    assertEquals(1, jdbc.update("DELETE FROM trade_account WHERE id = ? AND user_id = ?",
                            accountId, user.id()));
                }
                assertEquals(1, jdbc.update("DELETE FROM sys_user WHERE id = ? AND BINARY username = ?",
                        user.id(), user.username()));
            });
        }
    }
}
