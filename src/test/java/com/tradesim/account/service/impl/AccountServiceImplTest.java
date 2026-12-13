package com.tradesim.account.service.impl;

import com.tradesim.account.dto.OpenAccountRequest;
import com.tradesim.account.entity.TradeAccount;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.account.service.AccountService;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.fund.mapper.FundAccountMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountServiceImplTest {

    private static final long USER_ID = 42L;
    private static final String USER_ID_KEY = "trade_account.uk_trade_account_user_id";
    private static final String DUPLICATE_USER_MESSAGE =
            "Duplicate entry '42' for key '" + USER_ID_KEY + "'";

    @Mock
    private AccountMapper accountMapper;

    @Mock
    private FundAccountMapper fundAccountMapper;

    private AccountService accountService;
    private OpenAccountRequest request;

    @BeforeEach
    void setUp() {
        accountService = new AccountServiceImpl(accountMapper, fundAccountMapper,
                org.mockito.Mockito.mock(com.tradesim.order.mapper.TradeOrderMapper.class));
        request = new OpenAccountRequest();
        request.setAccountName("模拟证券账户");
        when(accountMapper.findByUserId(USER_ID)).thenReturn(null);
    }

    @ParameterizedTest
    @ValueSource(strings = {USER_ID_KEY, "uk_trade_account_user_id"})
    void shouldMapUserIdDuplicateAfterLookupMiss(String key) {
        var cause = new SQLIntegrityConstraintViolationException(
                "Duplicate entry '42' for key '" + key + "'", "23000", 1062);
        var duplicate = new DuplicateKeyException("AccountMapper.insert", cause);
        when(accountMapper.insert(any(TradeAccount.class))).thenThrow(duplicate);

        BusinessException error = assertThrows(BusinessException.class,
                () -> accountService.openAccount(USER_ID, request));

        assertEquals(ErrorCode.ACCOUNT_ALREADY_EXISTS, error.getErrorCode());
        assertEquals(2001, error.getCode());
        assertSame(duplicate, error.getCause());
    }

    @Test
    void shouldPropagateDuplicateOnAnotherKey() {
        assertDuplicatePropagates(new SQLIntegrityConstraintViolationException(
                "Duplicate entry '42' for key 'trade_account.PRIMARY'", "23000", 1062));
    }

    @Test
    void shouldPropagateDuplicateWithDifferentMysqlErrorNumber() {
        assertDuplicatePropagates(new SQLIntegrityConstraintViolationException(
                DUPLICATE_USER_MESSAGE, "23000", 1586));
    }

    @Test
    void shouldPropagateDuplicateWithDifferentSqlState() {
        assertDuplicatePropagates(new SQLException(DUPLICATE_USER_MESSAGE, "HY000", 1062));
    }

    @Test
    void shouldPropagateOtherDatabaseExceptions() {
        var cause = new SQLIntegrityConstraintViolationException(
                "Cannot add or update a child row: a foreign key constraint fails",
                "23000", 1452);
        var failure = new DataIntegrityViolationException("AccountMapper.insert", cause);
        when(accountMapper.insert(any(TradeAccount.class))).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class,
                () -> accountService.openAccount(USER_ID, request)));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldReportInternalErrorWhenInsertAffectsUnexpectedRows(int rows) {
        when(accountMapper.insert(any(TradeAccount.class))).thenAnswer(invocation -> {
            TradeAccount account = invocation.getArgument(0);
            account.setId(100L);
            return rows;
        });

        assertInternalError();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0L, -1L})
    void shouldReportInternalErrorWhenGeneratedIdIsMissingOrInvalid(Long id) {
        when(accountMapper.insert(any(TradeAccount.class))).thenAnswer(invocation -> {
            TradeAccount account = invocation.getArgument(0);
            account.setId(id);
            return 1;
        });

        assertInternalError();
    }

    private void assertDuplicatePropagates(SQLException cause) {
        var duplicate = new DuplicateKeyException("AccountMapper.insert", cause);
        when(accountMapper.insert(any(TradeAccount.class))).thenThrow(duplicate);

        assertSame(duplicate, assertThrows(DuplicateKeyException.class,
                () -> accountService.openAccount(USER_ID, request)));
    }

    private void assertInternalError() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> accountService.openAccount(USER_ID, request));
        assertEquals(ErrorCode.INTERNAL_SERVER_ERROR, error.getErrorCode());
    }
}
