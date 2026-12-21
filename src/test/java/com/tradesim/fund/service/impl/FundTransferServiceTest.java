package com.tradesim.fund.service.impl;

import com.tradesim.account.entity.TradeAccount;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.entity.FundFlow;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.fund.mapper.FundFlowMapper;
import com.tradesim.fund.vo.FundFlowVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import com.tradesim.fund.service.FundLedgerService;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FundTransferServiceTest {

    private static final long USER = 42L;
    private static final long ACCOUNT = 9007199254740993L;
    private static final long FLOW = 52L;
    private static final String KEY = "550e8400-e29b-41d4-a716-446655440000";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 7, 16, 0, 18);

    @Mock private AccountMapper accounts;
    @Mock private FundAccountMapper funds;
    @Mock private FundFlowMapper flows;
    private FundServiceImpl service;

    @BeforeEach
    void constructService() {
        service = new FundServiceImpl(accounts, funds, flows, new FundLedgerService(funds, flows));
    }

    @ParameterizedTest
    @CsvSource({
            "DEPOSIT, 0.10, 0.20, 0.01, 0.30",
            "DEPOSIT, 999999999.98, 0.01, 0.01, 999999999.99",
            "DEPOSIT, 10.00, 0.01, 0.00, 10.01",
            "DEPOSIT, 0.00, 1000000000, 0.00, 1000000000.00",
            "WITHDRAW, 0.30, 0.10, 0.01, 0.20",
            "WITHDRAW, 20.00, 20, 10.00, 0.00"
    })
    void transfersPersistSignedLedgerAndReadDatabaseResponse(String type, String before, String input,
                                                             String frozen, String after) {
        givenAccount("ACTIVE", newBalance(before, frozen));
        BigDecimal amount = new BigDecimal(input).setScale(2);
        BigDecimal signed = type.equals("DEPOSIT") ? amount : amount.negate();
        if (type.equals("DEPOSIT")) {
            when(funds.deposit(ACCOUNT, amount)).thenReturn(1);
        } else {
            when(funds.withdraw(ACCOUNT, amount)).thenReturn(1);
        }
        var instant=java.time.LocalDateTime.parse("2026-12-14T14:59:59.900000");
        when(flows.eventTime()).thenReturn(instant);
        when(flows.insert(any(FundFlow.class))).thenAnswer(call -> {
            call.<FundFlow>getArgument(0).setId(FLOW);
            return 1;
        });
        when(flows.findById(ACCOUNT, FLOW)).thenReturn(flow(type, signed.toPlainString(), before, after));

        FundFlowVO response = transfer(type, input, KEY);

        var order = inOrder(accounts, funds, flows);
        order.verify(accounts).findByUserIdForUpdate(USER);
        order.verify(funds).findByAccountIdForUpdate(ACCOUNT);
        order.verify(flows).findByRequestId(ACCOUNT, type, KEY);
        var amountCaptor = ArgumentCaptor.forClass(BigDecimal.class);
        if (type.equals("DEPOSIT")) {
            order.verify(funds).deposit(eq(ACCOUNT), amountCaptor.capture());
        } else {
            order.verify(funds).withdraw(eq(ACCOUNT), amountCaptor.capture());
        }
        var flowCaptor = ArgumentCaptor.forClass(FundFlow.class);
        order.verify(flows).eventTime();
        order.verify(flows).insert(flowCaptor.capture());
        assertEquals(instant,flowCaptor.getValue().getAccountingEventAt());
        order.verify(flows).findById(ACCOUNT, FLOW);
        verifyNoMoreInteractions(accounts, funds, flows);

        assertEquals(amount, amountCaptor.getValue());
        FundFlow written = flowCaptor.getValue();
        assertEquals(ACCOUNT, written.getAccountId());
        assertEquals(type, written.getFlowType());
        assertEquals(signed, written.getAmount());
        assertEquals(new BigDecimal(before), written.getBalanceBefore());
        assertEquals(new BigDecimal(after), written.getBalanceAfter());
        assertEquals(new BigDecimal(frozen), written.getFrozenBefore());
        assertEquals(new BigDecimal(frozen), written.getFrozenAfter());
        assertEquals(KEY, written.getRequestId());
        assertEquals(Long.toString(FLOW), response.getFlowId());
        assertEquals(Long.toString(ACCOUNT), response.getAccountId());
        assertEquals(signed.toPlainString(), response.getAmount());
        assertEquals("2026-12-07T16:00:18+08:00", response.getCreateTime());
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE, DEPOSIT, 1000", "ACTIVE, DEPOSIT, 1000.0", "CLOSED, DEPOSIT, 1000.00",
            "ACTIVE, WITHDRAW, 1000", "CLOSED, WITHDRAW, 1000.0"})
    void historicalReplayPrecedesCurrentBalanceAndStatus(String status, String type, String amount) {
        givenAccount(status, newBalance("0.00", "0.00"));
        boolean deposit = type.equals("DEPOSIT");
        when(flows.findByRequestId(ACCOUNT, type, KEY)).thenReturn(deposit
                ? flow(type, "1000.00", "20.00", "1020.00")
                : flow(type, "-1000.00", "1020.00", "20.00"));

        FundFlowVO replay = transfer(type, amount, KEY);

        assertEquals(deposit ? "1020.00" : "20.00", replay.getBalanceAfter());
        assertEquals(KEY, replay.getRequestId());
        assertEquals(Long.toString(FLOW), replay.getFlowId());
        verifyReadOnly(type);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "CLOSED"})
    void historicalConflictNeverWritesOrFallsThroughToStatus(String status) {
        givenAccount(status, newBalance("0.00", "0.00"));
        when(flows.findByRequestId(ACCOUNT, "WITHDRAW", KEY))
                .thenReturn(flow("WITHDRAW", "-1.00", "2.00", "1.00"));

        assertError(ErrorCode.IDEMPOTENCY_CONFLICT, () -> service.withdraw(USER, "2.00", KEY));
        verifyReadOnly("WITHDRAW");
    }

    @ParameterizedTest
    @CsvSource({
            "ACTIVE, DEPOSIT, 999999999.99, 0.01, FUND_BALANCE_LIMIT_EXCEEDED",
            "ACTIVE, WITHDRAW, 0.00, 100.00, INSUFFICIENT_BALANCE",
            "CLOSED, DEPOSIT, 0.00, 0.00, ACCOUNT_CLOSED",
            "CLOSED, WITHDRAW, 0.00, 0.00, ACCOUNT_CLOSED",
            "SUSPENDED, DEPOSIT, 100.00, 0.00, INTERNAL_SERVER_ERROR"
    })
    void rejectsNewRequestsWithoutWrites(String status, String type, String balance, String frozen, ErrorCode error) {
        givenAccount(status, newBalance(balance, frozen));
        assertError(error, () -> transfer(type, "0.01", KEY));
        verifyReadOnly(type);
    }

    @Test
    void handlesMissingAccountAndMissingInitialization() {
        assertError(ErrorCode.ACCOUNT_NOT_FOUND, () -> service.deposit(USER, "1", KEY));
        verifyNoInteractions(funds, flows);

        givenAccount("ACTIVE", null);
        assertError(ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED, () -> service.withdraw(USER, "1", KEY));
        verify(funds).findByAccountIdForUpdate(ACCOUNT);
        verifyNoMoreInteractions(funds);
        verifyNoInteractions(flows);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {-1, 0})
    void refusesInvalidUser(Long user) {
        assertError(ErrorCode.TOKEN_INVALID, () -> service.deposit(user, "1", KEY));
        verifyNoInteractions(accounts, funds, flows);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "INIT", "550E8400-E29B-41D4-A716-446655440000"})
    void refusesInvalidKey(String key) {
        assertError(ErrorCode.VALIDATION_FAILED, () -> service.withdraw(USER, "1", key));
        verifyNoInteractions(accounts, funds, flows);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "0.00", "-1", "+1", "1e3", "1.001", "01", " 1", "1 ",
            "1,000", "1000000000.01"})
    void refusesInvalidAmount(String amount) {
        assertError(ErrorCode.VALIDATION_FAILED, () -> service.deposit(USER, amount, KEY));
        verifyNoInteractions(accounts, funds, flows);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void doesNotInsertWhenUpdateCountIsUnexpected(int rows) {
        givenAccount("ACTIVE", newBalance("1.00", "0.00"));
        when(funds.deposit(ACCOUNT, new BigDecimal("1.00"))).thenReturn(rows);

        assertError(ErrorCode.INTERNAL_SERVER_ERROR, () -> service.deposit(USER, "1", KEY));
        verify(flows).findByRequestId(ACCOUNT, "DEPOSIT", KEY);
        verifyNoMoreInteractions(flows);
    }

    @ParameterizedTest
    @CsvSource({"0, 52", "2, 52", "1, 0", "1, -1", "1, null"})
    void failsBeforeRereadWhenInsertCountOrGeneratedIdIsInvalid(int rows, String id) {
        givenAccount("ACTIVE", newBalance("1.00", "0.00"));
        when(funds.deposit(ACCOUNT, new BigDecimal("1.00"))).thenReturn(1);
        when(flows.insert(any(FundFlow.class))).thenAnswer(call -> {
            if (!id.equals("null")) {
                call.<FundFlow>getArgument(0).setId(Long.valueOf(id));
            }
            return rows;
        });

        assertError(ErrorCode.INTERNAL_SERVER_ERROR, () -> service.deposit(USER, "1", KEY));
        verify(flows, never()).findById(anyLong(), anyLong());
    }

    @Test
    void propagatesDatabaseFailureAndRejectsMissingReadback() {
        givenAccount("ACTIVE", newBalance("1.00", "0.00"));
        when(funds.withdraw(ACCOUNT, new BigDecimal("1.00"))).thenReturn(1);
        var failure = new DataIntegrityViolationException("synthetic test");
        when(flows.insert(any(FundFlow.class))).thenThrow(failure).thenAnswer(call -> {
            call.<FundFlow>getArgument(0).setId(FLOW);
            return 1;
        });

        assertSame(failure, assertThrows(DataIntegrityViolationException.class, () -> service.withdraw(USER, "1", KEY)));
        assertError(ErrorCode.INTERNAL_SERVER_ERROR, () -> service.withdraw(USER, "1", KEY));
        verify(flows).findById(ACCOUNT, FLOW);
    }

    private FundFlowVO transfer(String type, String amount, String requestId) {
        return type.equals("DEPOSIT") ? service.deposit(USER, amount, requestId)
                : service.withdraw(USER, amount, requestId);
    }

    private void givenAccount(String status, FundAccount balance) {
        var account = new TradeAccount();
        account.setId(ACCOUNT);
        account.setStatus(status);
        when(accounts.findByUserIdForUpdate(USER)).thenReturn(account);
        when(funds.findByAccountIdForUpdate(ACCOUNT)).thenReturn(balance);
    }

    private void verifyReadOnly(String type) {
        var order = inOrder(accounts, funds, flows);
        order.verify(accounts).findByUserIdForUpdate(USER);
        order.verify(funds).findByAccountIdForUpdate(ACCOUNT);
        order.verify(flows).findByRequestId(ACCOUNT, type, KEY);
        verifyNoMoreInteractions(accounts, funds, flows);
    }

    private static FundAccount newBalance(String balance, String frozen) {
        var account = new FundAccount();
        account.setAccountId(ACCOUNT);
        account.setAvailableBalance(new BigDecimal(balance));
        account.setFrozenBalance(new BigDecimal(frozen));
        return account;
    }

    private static FundFlow flow(String type, String amount, String before, String after) {
        var flow = new FundFlow();
        flow.setId(FLOW);
        flow.setAccountId(ACCOUNT);
        flow.setFlowType(type);
        flow.setAmount(new BigDecimal(amount));
        flow.setBalanceBefore(new BigDecimal(before));
        flow.setBalanceAfter(new BigDecimal(after));
        flow.setFrozenBefore(new BigDecimal("0.00"));
        flow.setFrozenAfter(new BigDecimal("0.00"));
        flow.setRequestId(KEY);
        flow.setCreateTime(CREATED);
        return flow;
    }

    private static void assertError(ErrorCode error, Runnable operation) {
        assertEquals(error, assertThrows(BusinessException.class, operation::run).getErrorCode());
    }
}
