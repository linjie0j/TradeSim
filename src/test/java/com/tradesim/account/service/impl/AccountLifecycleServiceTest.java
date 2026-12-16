package com.tradesim.account.service.impl;

import com.tradesim.account.dto.UpdateAccountRequest;
import com.tradesim.account.entity.TradeAccount;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.account.service.AccountService;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.fund.entity.FundAccount;
import com.tradesim.fund.mapper.FundAccountMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AccountLifecycleServiceTest {

    private static final Long USER_ID = 42L;
    private static final Long ACCOUNT_ID = 17L;
    private static final String NEW_NAME = "新的投资账户";

    @Mock
    private AccountMapper accountMapper;

    @Mock
    private FundAccountMapper fundAccountMapper;

    @Mock private com.tradesim.order.mapper.TradeOrderMapper orders;
    private AccountService accountService;

    @BeforeEach
    void setUp() {
        accountService = new AccountServiceImpl(accountMapper, fundAccountMapper, orders);
    }

    private UpdateAccountRequest request(String name) {
        UpdateAccountRequest request = new UpdateAccountRequest();
        request.setAccountName(name);
        return request;
    }

    private TradeAccount account(String status, String name) {
        TradeAccount account = new TradeAccount();
        account.setId(ACCOUNT_ID);
        account.setUserId(USER_ID);
        account.setStatus(status);
        account.setAccountName(name);
        return account;
    }

    private void assertBusinessError(
            ErrorCode expected,
            Runnable operation) {

        BusinessException exception = assertThrows(
                BusinessException.class,
                operation::run
        );

        assertEquals(expected, exception.getErrorCode());
    }

    // ---------- A003 修改名称 ----------

    @Test
    void shouldUpdateNormalizedAccountName() {
        when(accountMapper.updateAccountName(USER_ID, NEW_NAME))
                .thenReturn(1);

        assertDoesNotThrow(() ->
                accountService.updateAccountName(
                        USER_ID, request("  " + NEW_NAME + "  ")
                )
        );

        verify(accountMapper).updateAccountName(USER_ID, NEW_NAME);
        verify(accountMapper, never())
                .findByUserIdForUpdate(USER_ID);
    }

    @Test
    void shouldSucceedWhenSameNameUpdateReturnsZero() {
        when(accountMapper.updateAccountName(USER_ID, NEW_NAME))
                .thenReturn(0);

        when(accountMapper.findByUserIdForUpdate(USER_ID))
                .thenReturn(account("ACTIVE", NEW_NAME));

        assertDoesNotThrow(() ->
                accountService.updateAccountName(
                        USER_ID, request(NEW_NAME)
                )
        );
    }

    @Test
    void shouldRejectRenameWhenAccountDoesNotExist() {
        when(accountMapper.updateAccountName(USER_ID, NEW_NAME))
                .thenReturn(0);

        when(accountMapper.findByUserIdForUpdate(USER_ID))
                .thenReturn(null);

        assertBusinessError(
                ErrorCode.ACCOUNT_NOT_FOUND,
                () -> accountService.updateAccountName(
                        USER_ID, request(NEW_NAME)
                )
        );
    }

    @Test
    void shouldRejectRenameWhenAccountIsClosed() {
        when(accountMapper.updateAccountName(USER_ID, NEW_NAME))
                .thenReturn(0);

        // 即使新旧名称相同，已销户也不能修改
        when(accountMapper.findByUserIdForUpdate(USER_ID))
                .thenReturn(account("CLOSED", NEW_NAME));

        assertBusinessError(
                ErrorCode.ACCOUNT_CLOSED,
                () -> accountService.updateAccountName(
                        USER_ID, request(NEW_NAME)
                )
        );
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            "   ",
            "\t\n",
            "1234567890123456789012345678901",
            "\0"
    })
    void shouldRejectInvalidName(String name) {
        assertBusinessError(
                ErrorCode.VALIDATION_FAILED,
                () -> accountService.updateAccountName(
                        USER_ID, request(name)
                )
        );

        // 非法输入不应访问账户数据库
        verifyNoInteractions(accountMapper);
    }

    @Test
    void shouldRejectNullRenameRequest() {
        assertBusinessError(
                ErrorCode.VALIDATION_FAILED,
                () -> accountService.updateAccountName(USER_ID, null)
        );

        verifyNoInteractions(accountMapper);
    }

    @Test
    void shouldRejectUnexpectedRenameResult() {
        when(accountMapper.updateAccountName(USER_ID, NEW_NAME))
                .thenReturn(0);

        when(accountMapper.findByUserIdForUpdate(USER_ID))
                .thenReturn(account("ACTIVE", "不同名称"));

        assertBusinessError(
                ErrorCode.INTERNAL_SERVER_ERROR,
                () -> accountService.updateAccountName(
                        USER_ID, request(NEW_NAME)
                )
        );
    }

    @Test
    void shouldRejectUnexpectedRenameRowCount() {
        when(accountMapper.updateAccountName(USER_ID, NEW_NAME))
                .thenReturn(2);

        assertBusinessError(
                ErrorCode.INTERNAL_SERVER_ERROR,
                () -> accountService.updateAccountName(
                        USER_ID, request(NEW_NAME)
                )
        );
    }

    // ---------- A004 销户 ----------

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void closesWhenFundsAreAbsentOrZero(boolean initialized) {
        when(orders.lockHolding(ACCOUNT_ID)).thenReturn(null);
        when(orders.lockPending(ACCOUNT_ID)).thenReturn(null);
        when(accountMapper.findByUserIdForUpdate(USER_ID))
                .thenReturn(account("ACTIVE", NEW_NAME));
        when(fundAccountMapper.findByAccountIdForUpdate(ACCOUNT_ID))
                .thenReturn(initialized ? fund("0", "0.00") : null);
        when(accountMapper.closeAccount(USER_ID)).thenReturn(1);

        accountService.closeAccount(USER_ID);

        var order = inOrder(accountMapper, fundAccountMapper, orders);
        order.verify(accountMapper).findByUserIdForUpdate(USER_ID);
        order.verify(fundAccountMapper).findByAccountIdForUpdate(ACCOUNT_ID);
        order.verify(orders).lockHolding(ACCOUNT_ID);
        order.verify(orders).lockPending(ACCOUNT_ID);
        order.verify(accountMapper).closeAccount(USER_ID);
        verifyNoMoreInteractions(accountMapper, fundAccountMapper);
    }

    @ParameterizedTest
    @CsvSource({"0.01, 0.00", "0.00, 0.01"})
    void rejectsCloseWithAvailableOrFrozenFunds(String available, String frozen) {
        when(orders.lockHolding(ACCOUNT_ID)).thenReturn(null);
        when(orders.lockPending(ACCOUNT_ID)).thenReturn(null);
        when(accountMapper.findByUserIdForUpdate(USER_ID))
                .thenReturn(account("ACTIVE", NEW_NAME));
        when(fundAccountMapper.findByAccountIdForUpdate(ACCOUNT_ID))
                .thenReturn(fund(available, frozen));

        assertBusinessError(ErrorCode.ACCOUNT_HAS_FUNDS, () -> accountService.closeAccount(USER_ID));

        var order = inOrder(accountMapper, fundAccountMapper, orders);
        order.verify(accountMapper).findByUserIdForUpdate(USER_ID);
        order.verify(fundAccountMapper).findByAccountIdForUpdate(ACCOUNT_ID);
        order.verify(orders).lockHolding(ACCOUNT_ID);
        order.verify(orders).lockPending(ACCOUNT_ID);
        verifyNoMoreInteractions(accountMapper, fundAccountMapper);
    }

    @Test
    void shouldSucceedWhenAccountAlreadyClosed() {
        when(accountMapper.findByUserIdForUpdate(USER_ID))
                .thenReturn(account("CLOSED", NEW_NAME));

        accountService.closeAccount(USER_ID);

        verify(accountMapper).findByUserIdForUpdate(USER_ID);
        verifyNoMoreInteractions(accountMapper);
        verifyNoInteractions(fundAccountMapper);
    }

    @Test
    void shouldRejectCloseWhenAccountDoesNotExist() {
        assertBusinessError(ErrorCode.ACCOUNT_NOT_FOUND, () -> accountService.closeAccount(USER_ID));

        verify(accountMapper).findByUserIdForUpdate(USER_ID);
        verifyNoMoreInteractions(accountMapper);
        verifyNoInteractions(fundAccountMapper);
    }

    @Test
    void shouldRejectUnexpectedStateBeforeLookingUpFunds() {
        when(accountMapper.findByUserIdForUpdate(USER_ID))
                .thenReturn(account("UNKNOWN", NEW_NAME));

        assertBusinessError(ErrorCode.INTERNAL_SERVER_ERROR, () -> accountService.closeAccount(USER_ID));

        verify(accountMapper).findByUserIdForUpdate(USER_ID);
        verifyNoMoreInteractions(accountMapper);
        verifyNoInteractions(fundAccountMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldRejectUnexpectedCloseRowCount(int rows) {
        when(orders.lockHolding(ACCOUNT_ID)).thenReturn(null);
        when(orders.lockPending(ACCOUNT_ID)).thenReturn(null);
        when(accountMapper.findByUserIdForUpdate(USER_ID))
                .thenReturn(account("ACTIVE", NEW_NAME));
        when(accountMapper.closeAccount(USER_ID)).thenReturn(rows);

        assertBusinessError(ErrorCode.INTERNAL_SERVER_ERROR, () -> accountService.closeAccount(USER_ID));

        var order = inOrder(accountMapper, fundAccountMapper, orders);
        order.verify(accountMapper).findByUserIdForUpdate(USER_ID);
        order.verify(fundAccountMapper).findByAccountIdForUpdate(ACCOUNT_ID);
        order.verify(orders).lockHolding(ACCOUNT_ID);
        order.verify(orders).lockPending(ACCOUNT_ID);
        order.verify(accountMapper).closeAccount(USER_ID);
    }

    private static FundAccount fund(String available, String frozen) {
        FundAccount fund = new FundAccount();
        fund.setAvailableBalance(new BigDecimal(available));
        fund.setFrozenBalance(new BigDecimal(frozen));
        return fund;
    }
}
