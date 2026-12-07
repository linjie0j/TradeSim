package com.tradesim.fund;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.fund.vo.FundFlowVO;

import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

abstract class FundBatchTwoTestSupport extends FundDatabaseTestSupport {

    private static final BigDecimal LIMIT = new BigDecimal("1000000000.00");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssXXX");

    record Fixture(TestUser user, long accountId) {
        long userId() {
            return user.id();
        }
    }

    record Scope(String type, String key) {}

    record LedgerCheck(int flows, int invalidBalance, int incorrectSum, int invalidInit, int brokenLinks,
                       int incorrectTail, int invalidMovement, int duplicateKeys, int closedNonzero) {
        boolean balanced() {
            return invalidBalance + incorrectSum + invalidInit + brokenLinks + incorrectTail
                    + invalidMovement + duplicateKeys + closedNonzero == 0;
        }
    }

    Fixture openFundedAccount() {
        TestUser user = createUser();
        openAccount(user);
        fundService.initializeFunds(user.id());
        return new Fixture(user, accountId(user));
    }

    void leaveBalance(Fixture account, String remaining) {
        fundService.withdraw(account.userId(), INITIAL.subtract(new BigDecimal(remaining)).toPlainString(), key());
    }

    static String key() {
        return UUID.randomUUID().toString();
    }

    static ErrorCode error(Runnable operation) {
        try {
            operation.run();
            return null;
        } catch (BusinessException exception) {
            return exception.getErrorCode();
        }
    }

    static void assertError(ErrorCode expected, Runnable operation) {
        assertEquals(expected, assertThrows(BusinessException.class, operation::run).getErrorCode());
    }

    void assertLedger(String scenario, Fixture account, String expectedBalance, int expectedFlows) {
        Snapshot state = snapshot(account.accountId());
        assertEquals(new BigDecimal(expectedBalance), state.balances().get(0).available());
        LedgerCheck check = checkLedger(account);
        assertEquals(expectedFlows, check.flows());
        assertTrue(check.balanced(), check::toString);
        System.out.printf("Ledger verified: %s account=%d flows=%d%n", scenario, account.accountId(), check.flows());
    }

    LedgerCheck checkLedger(Fixture account) {
        long accountId = account.accountId();
        Snapshot state = snapshot(accountId);
        assertEquals(1, state.balances().size());
        Balance balance = state.balances().get(0);
        BigDecimal total = jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount), 0.00) FROM fund_flow WHERE account_id = ?
                """, BigDecimal.class, accountId);

        int initCount = 0;
        int brokenLinks = 0;
        int invalidMovement = 0;
        int duplicateKeys = 0;
        Set<Scope> seen = new HashSet<>();
        BigDecimal last = null;
        for (Flow flow : state.flows()) {
            int sign = flow.amount().signum();
            boolean direction = switch (flow.type()) {
                case "INIT" -> {
                    initCount++;
                    yield flow.amount().compareTo(INITIAL) == 0 && flow.before().compareTo(ZERO) == 0
                            && "INIT".equals(flow.requestId());
                }
                case "DEPOSIT" -> sign > 0;
                case "WITHDRAW" -> sign < 0;
                default -> false;
            };
            if (!direction || flow.before().add(flow.amount()).compareTo(flow.after()) != 0) {
                invalidMovement++;
            }
            if (last != null && last.compareTo(flow.before()) != 0) {
                brokenLinks++;
            }
            if (!seen.add(new Scope(flow.type(), flow.requestId()))) {
                duplicateKeys++;
            }
            assertEquals(accountId, flow.accountId());
            last = flow.after();
        }

        boolean invalidBalance = balance.available().signum() < 0 || balance.frozen().signum() != 0
                || balance.available().add(balance.frozen()).compareTo(LIMIT) > 0;
        boolean invalidInit = initCount != 1 || !"INIT".equals(state.flows().get(0).type());
        boolean incorrectTail = last == null || last.compareTo(balance.available()) != 0;
        boolean closedNonzero = "CLOSED".equals(accountStatus(accountId))
                && (balance.available().signum() != 0 || balance.frozen().signum() != 0);
        return new LedgerCheck(state.flows().size(), invalidBalance ? 1 : 0,
                total.compareTo(balance.available()) == 0 ? 0 : 1, invalidInit ? 1 : 0, brokenLinks,
                incorrectTail ? 1 : 0, invalidMovement, duplicateKeys, closedNonzero ? 1 : 0);
    }

    static void assertFlow(Flow row, FundFlowVO response) {
        assertEquals(Long.toString(row.id()), response.getFlowId());
        assertEquals(Long.toString(row.accountId()), response.getAccountId());
        assertEquals(row.type(), response.getFlowType());
        assertEquals(row.requestId(), response.getRequestId());
        assertEquals(row.amount().toPlainString(), response.getAmount());
        assertEquals(row.before().toPlainString(), response.getBalanceBefore());
        assertEquals(row.after().toPlainString(), response.getBalanceAfter());
        assertEquals(row.created().atOffset(ZoneOffset.ofHours(8)).format(TIME), response.getCreateTime());
    }
}
