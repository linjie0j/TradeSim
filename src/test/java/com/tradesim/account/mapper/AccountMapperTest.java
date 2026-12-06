package com.tradesim.account.mapper;

import com.tradesim.account.entity.TradeAccount;
import com.tradesim.user.entity.SysUser;
import com.tradesim.user.mapper.UserMapper;
import com.tradesim.testing.IsolatedDatabaseTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.context.transaction.AfterTransaction;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 使用真实 MySQL 数据库验证账户 Mapper。
 *
 * 测试事务结束后自动回滚。
 */
@IsolatedDatabaseTest
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
@Transactional
class AccountMapperTest {

    @Autowired
    private AccountMapper accountMapper;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long testUserId;

    @BeforeEach
    void setUp() {

        // 创建独立的临时用户
        SysUser user = new SysUser();

        user.setUsername(
                "am_" + UUID.randomUUID()
                        .toString()
                        .replace("-", "")
                        .substring(0, 16)
        );

        user.setPasswordHash("mapper_test_placeholder");
        user.setRole("USER");
        user.setStatus("ACTIVE");

        assertEquals(1, userMapper.insert(user));

        testUserId = user.getId();

        assertNotNull(testUserId);
    }

    /**
     * 构建待插入的测试证券账户。
     */
    private TradeAccount createAccount() {

        TradeAccount account = new TradeAccount();

        account.setUserId(testUserId);
        account.setAccountName("Mapper测试账户");
        account.setStatus("ACTIVE");

        return account;
    }

    /**
     * 验证插入、主键回填和字段映射。
     */
    @Test
    void shouldInsertAndFindAccount() {

        TradeAccount account = createAccount();

        assertNull(account.getId());

        assertEquals(1, accountMapper.insert(account));

        assertNotNull(account.getId());
        assertTrue(account.getId() > 0);

        TradeAccount saved =
                accountMapper.findByUserId(testUserId);

        assertNotNull(saved);
        assertEquals(account.getId(), saved.getId());
        assertEquals(testUserId, saved.getUserId());
        assertEquals("Mapper测试账户", saved.getAccountName());
        assertEquals("ACTIVE", saved.getStatus());

        assertNotNull(saved.getCreateTime());
        assertNotNull(saved.getUpdateTime());
        assertNull(saved.getCloseTime());
    }

    /**
     * 未开户时应返回 null。
     */
    @Test
    void shouldReturnNullWhenAccountDoesNotExist() {

        assertNull(
                accountMapper.findByUserId(testUserId)
        );
    }

    /**
     * 验证数据库唯一约束能够阻止重复开户。
     */
    @Test
    void shouldRejectDuplicateAccount() {

        accountMapper.insert(createAccount());

        assertThrows(
                DuplicateKeyException.class,
                () -> accountMapper.insert(createAccount())
        );
    }

    /**
     * 测试事务回滚后验证数据已经清理。
     */
    @AfterTransaction
    void verifyRollback() {

        if (testUserId == null) {
            return;
        }

        assertEquals(
                0,
                jdbcTemplate.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM trade_account
                        WHERE user_id = ?
                        """,
                        Integer.class,
                        testUserId
                )
        );

        assertEquals(
                0,
                jdbcTemplate.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM sys_user
                        WHERE id = ?
                        """,
                        Integer.class,
                        testUserId
                )
        );
    }

    /**
     * 验证正常账户允许修改名称。
     */
    @Test
    void shouldUpdateActiveAccountName() {

        TradeAccount original = createAccount();
        assertEquals(1, accountMapper.insert(original));

        assertEquals(
                1,
                accountMapper.updateAccountName(
                        testUserId,
                        "修改后的测试账户"
                )
        );

        TradeAccount updated =
                accountMapper.findByUserId(testUserId);

        assertEquals(original.getId(), updated.getId());
        assertEquals("修改后的测试账户", updated.getAccountName());
        assertEquals("ACTIVE", updated.getStatus());
        assertNull(updated.getCloseTime());
    }

    /**
     * 验证销户状态转换以及 CLOSED 状态下的条件更新限制。
     */
    @Test
    void shouldPreserveClosedAccount() {

        TradeAccount original = createAccount();
        assertEquals(1, accountMapper.insert(original));

        // 首次销户成功
        assertEquals(1, accountMapper.closeAccount(testUserId));

        TradeAccount closed =
                accountMapper.findByUserIdForUpdate(testUserId);

        assertEquals(original.getId(), closed.getId());
        assertEquals("CLOSED", closed.getStatus());
        assertNotNull(closed.getCloseTime());

        // 已销户账户无法修改名称
        assertEquals(
                0,
                accountMapper.updateAccountName(
                        testUserId,
                        "不应保存的新名称"
                )
        );

        // 重复销户不会再次更新记录
        assertEquals(0, accountMapper.closeAccount(testUserId));

        TradeAccount saved =
                accountMapper.findByUserIdForUpdate(testUserId);

        assertEquals(original.getId(), saved.getId());
        assertEquals(closed.getStatus(), saved.getStatus());
        assertEquals(closed.getAccountName(), saved.getAccountName());
        assertEquals(closed.getCloseTime(), saved.getCloseTime());
        assertEquals(closed.getUpdateTime(), saved.getUpdateTime());
    }
}