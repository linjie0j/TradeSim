package com.tradesim.fund.service.impl;

import com.tradesim.account.entity.TradeAccount;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.entity.FundFlow;
import com.tradesim.fund.mapper.FundAccountMapper;
import com.tradesim.fund.mapper.FundFlowMapper;
import com.tradesim.fund.vo.FundAccountVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import com.tradesim.fund.service.FundLedgerService;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FundServiceImplTest {

    private static final Long USER_ID = 42L;
    private static final Long ACCOUNT_ID = 9007199254740993L;
    private static final BigDecimal INITIAL = new BigDecimal("1000000.00");
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    @Mock private AccountMapper accounts;
    @Mock private FundAccountMapper funds;
    @Mock private FundFlowMapper flows;
    private FundServiceImpl service;

    @BeforeEach
    void constructService() {
        service = new FundServiceImpl(accounts, funds, flows, new FundLedgerService(funds, flows));
    }

    @Test
    void initializesFixedBalanceAndMatchingFlowInLockOrder() {
        activeForUpdate();
        when(funds.insert(any(FundAccount.class))).thenReturn(1);
        var instant=java.time.LocalDateTime.parse("2026-12-14T14:59:59.900000");
        when(flows.eventTime()).thenReturn(instant);
        when(flows.insert(any(FundFlow.class))).thenAnswer(invocation -> {
            invocation.<FundFlow>getArgument(0).setId(11L);
            return 1;
        });

        service.initializeFunds(USER_ID);

        ArgumentCaptor<FundAccount> fund = ArgumentCaptor.forClass(FundAccount.class);
        ArgumentCaptor<FundFlow> flow = ArgumentCaptor.forClass(FundFlow.class);
        InOrder order = inOrder(accounts, funds, flows);
        order.verify(accounts).findByUserIdForUpdate(USER_ID);
        order.verify(funds).findByAccountIdForUpdate(ACCOUNT_ID);
        order.verify(funds).insert(fund.capture());
        order.verify(flows).eventTime();
        order.verify(flows).insert(flow.capture());
        assertEquals(instant,flow.getValue().getAccountingEventAt());
        verifyNoMoreInteractions(accounts, funds, flows);

        assertEquals(ACCOUNT_ID, fund.getValue().getAccountId());
        assertEquals(INITIAL, fund.getValue().getAvailableBalance());
        assertEquals(ZERO, fund.getValue().getFrozenBalance());
        assertEquals(ACCOUNT_ID, flow.getValue().getAccountId());
        assertEquals("INIT", flow.getValue().getFlowType());
        assertEquals("INIT", flow.getValue().getRequestId());
        assertEquals(INITIAL, flow.getValue().getAmount());
        assertEquals(ZERO, flow.getValue().getBalanceBefore());
        assertEquals(INITIAL, flow.getValue().getBalanceAfter());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1000000.00", "120.52", "0.00"})
    void existingFundAccountPreventsAnyNewWrite(String balance) {
        activeForUpdate();
        when(funds.findByAccountIdForUpdate(ACCOUNT_ID)).thenReturn(fund(balance, "0.00"));

        service.initializeFunds(USER_ID);

        InOrder order = inOrder(accounts, funds);
        order.verify(accounts).findByUserIdForUpdate(USER_ID);
        order.verify(funds).findByAccountIdForUpdate(ACCOUNT_ID);
        verifyNoMoreInteractions(accounts, funds);
        verifyNoInteractions(flows);
    }

    @ParameterizedTest
    @CsvSource({"CLOSED, ACCOUNT_CLOSED", "UNKNOWN, INTERNAL_SERVER_ERROR"})
    void initializationRejectsNonActiveAccount(String status, ErrorCode expected) {
        when(accounts.findByUserIdForUpdate(USER_ID)).thenReturn(account(status));

        assertError(expected, () -> service.initializeFunds(USER_ID));

        verifyNoInteractions(funds, flows);
    }

    @Test
    void initializationRequiresAnOpenAccount() {
        assertError(ErrorCode.ACCOUNT_NOT_FOUND, () -> service.initializeFunds(USER_ID));

        verify(accounts).findByUserIdForUpdate(USER_ID);
        verifyNoMoreInteractions(accounts);
        verifyNoInteractions(funds, flows);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void stopsBeforeFlowWhenFundInsertHasUnexpectedRowCount(int rows) {
        activeForUpdate();
        when(funds.insert(any(FundAccount.class))).thenReturn(rows);

        assertError(ErrorCode.INTERNAL_SERVER_ERROR, () -> service.initializeFunds(USER_ID));

        verifyNoInteractions(flows);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void rejectsUnexpectedFlowRowCount(int rows) {
        activeForUpdate();
        when(funds.insert(any(FundAccount.class))).thenReturn(1);
        when(flows.insert(any(FundFlow.class))).thenAnswer(invocation -> {
            invocation.<FundFlow>getArgument(0).setId(11L);
            return rows;
        });

        assertError(ErrorCode.INTERNAL_SERVER_ERROR, () -> service.initializeFunds(USER_ID));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0L, -1L})
    void rejectsInvalidGeneratedFlowId(Long id) {
        activeForUpdate();
        when(funds.insert(any(FundAccount.class))).thenReturn(1);
        when(flows.insert(any(FundFlow.class))).thenAnswer(invocation -> {
            invocation.<FundFlow>getArgument(0).setId(id);
            return 1;
        });

        assertError(ErrorCode.INTERNAL_SERVER_ERROR, () -> service.initializeFunds(USER_ID));
    }

    @Test
    void propagatesFlowDatabaseFailure() {
        activeForUpdate();
        when(funds.insert(any(FundAccount.class))).thenReturn(1);
        var failure = new DataIntegrityViolationException("synthetic flow insert failure");
        when(flows.insert(any(FundFlow.class))).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class,
                () -> service.initializeFunds(USER_ID)));
    }

    @ParameterizedTest
    @CsvSource({
            "ACTIVE, 1000000, 0, 1000000.00, 0.00, 1000000.00",
            "ACTIVE, 0.1, 0.20, 0.10, 0.20, 0.30",
            "CLOSED, 0, 0, 0.00, 0.00, 0.00"
    })
    void returnsReadOnlyBalanceAsExactDecimalStrings(String status, String available, String frozen,
                                                       String expectedAvailable, String expectedFrozen,
                                                       String expectedTotal) {
        when(accounts.findByUserId(USER_ID)).thenReturn(account(status));
        when(funds.findByAccountId(ACCOUNT_ID)).thenReturn(fund(available, frozen));

        FundAccountVO result = service.getMyFunds(USER_ID);

        assertEquals("9007199254740993", result.getAccountId());
        assertEquals(expectedAvailable, result.getAvailableBalance());
        assertEquals(expectedFrozen, result.getFrozenBalance());
        assertEquals(expectedTotal, result.getTotalBalance());
        verify(accounts).findByUserId(USER_ID);
        verify(funds).findByAccountId(ACCOUNT_ID);
        verifyNoMoreInteractions(accounts, funds);
        verifyNoInteractions(flows);
    }

    @Test
    void neverSilentlyRoundsUnexpectedPrecision() {
        when(accounts.findByUserId(USER_ID)).thenReturn(account("ACTIVE"));
        when(funds.findByAccountId(ACCOUNT_ID)).thenReturn(fund("0.001", "0"));

        assertThrows(ArithmeticException.class, () -> service.getMyFunds(USER_ID));
    }

    @Test
    void queryRequiresAnOpenAccount() {
        assertError(ErrorCode.ACCOUNT_NOT_FOUND, () -> service.getMyFunds(USER_ID));

        verify(accounts).findByUserId(USER_ID);
        verifyNoInteractions(funds, flows);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "CLOSED"})
    void queryRequiresAnInitializedFundAccount(String status) {
        when(accounts.findByUserId(USER_ID)).thenReturn(account(status));

        assertError(ErrorCode.FUND_ACCOUNT_NOT_INITIALIZED, () -> service.getMyFunds(USER_ID));

        verify(funds).findByAccountId(ACCOUNT_ID);
        verifyNoMoreInteractions(funds);
        verifyNoInteractions(flows);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0L, -1L})
    void rejectsInvalidUserIdBeforeAccessingAnyMapper(Long userId) {
        assertError(ErrorCode.TOKEN_INVALID, () -> service.initializeFunds(userId));
        assertError(ErrorCode.TOKEN_INVALID, () -> service.getMyFunds(userId));

        verifyNoInteractions(accounts, funds, flows);
    }

    private void activeForUpdate() {
        when(accounts.findByUserIdForUpdate(USER_ID)).thenReturn(account("ACTIVE"));
    }

    private static TradeAccount account(String status) {
        TradeAccount account = new TradeAccount();
        account.setId(ACCOUNT_ID);
        account.setStatus(status);
        return account;
    }

    private static FundAccount fund(String available, String frozen) {
        FundAccount fund = new FundAccount();
        fund.setAccountId(ACCOUNT_ID);
        fund.setAvailableBalance(new BigDecimal(available));
        fund.setFrozenBalance(new BigDecimal(frozen));
        return fund;
    }

    private static void assertError(ErrorCode expected, Runnable operation) {
        assertEquals(expected, assertThrows(BusinessException.class, operation::run).getErrorCode());
    }
}
