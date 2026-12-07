package com.tradesim.fund;

import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest
class FundPersistenceIntegrationTest extends FundDatabaseTestSupport {

    @Autowired private FundAccountMapper fundAccounts;
    private TestUser user;
    private long accountId;

    @BeforeEach
    void openActiveAccount() {
        user = createUser();
        openAccount(user);
        accountId = accountId(user);
    }

    @Test
    void persistsBalanceAndFlowAndMapsDecimalAndTime() {
        fundService.initializeFunds(user.id());

        Balance stored = assertInitialized(accountId).balances().get(0);
        FundAccount mapped = fundAccounts.findByAccountId(accountId);
        assertEquals(accountId, mapped.getAccountId());
        assertEquals(stored.available(), mapped.getAvailableBalance());
        assertEquals(stored.frozen(), mapped.getFrozenBalance());
        assertEquals(stored.created(), mapped.getCreateTime());
        assertEquals(stored.updated(), mapped.getUpdateTime());
    }

    @Test
    void consecutiveInitializationsPreserveBalancesTimesAndFlowId() {
        fundService.initializeFunds(user.id());
        assertInitialized(accountId);

        // Use an older valid timestamp so an UPDATE in the same second cannot hide a change.
        LocalDateTime past = LocalDateTime.of(2020, 1, 1, 0, 0);
        assertEquals(1, jdbc.update("""
                UPDATE fund_account SET create_time = ?, update_time = ? WHERE account_id = ?
                """, past, past, accountId));
        Snapshot before = snapshot(accountId);

        for (int attempt = 0; attempt < 3; attempt++) {
            fundService.initializeFunds(user.id());
            assertEquals(before, snapshot(accountId));
        }
    }

    @Test
    void fullyWithdrawnFundsCannotBeGrantedAgain() {
        fundService.initializeFunds(user.id());
        Flow init = assertInitialized(accountId).flows().get(0);
        withdrawAllForTest(accountId);
        Snapshot before = snapshot(accountId);
        assertEquals(ZERO, before.balances().get(0).available());
        assertEquals(2, before.flows().size());
        assertEquals(init, before.flows().get(0));
        Flow withdrawal = before.flows().get(1);
        assertEquals("WITHDRAW", withdrawal.type());
        assertEquals(INITIAL.negate(), withdrawal.amount());
        assertEquals(INITIAL, withdrawal.before());
        assertEquals(ZERO, withdrawal.after());

        fundService.initializeFunds(user.id());

        assertEquals(before, snapshot(accountId));
    }
}
