
package com.tradesim.user.mapper;

import com.tradesim.user.entity.SysUser;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用户持久层集成测试类。
 *
 * 通过真实的 Spring Boot 容器、MyBatis 和 MySQL 数据库，
 * 验证 UserMapper 中定义的数据库操作是否正确。
 *
 * 主要测试内容：
 * 1. Mapper 是否能够被 Spring 容器正常注入。
 * 2. 用户记录是否能够成功插入数据库。
 * 3. 数据库自增主键是否能够正确回填。
 * 4. 根据用户名和用户 ID 查询用户是否正确。
 * 5. 数据库字段与 Java 实体属性是否正确映射。
 * 6. 数据库唯一约束是否能够正常生效。
 * 7. 测试事务结束后，测试数据是否成功回滚。
 *
 * 注意：
 * 本测试应连接本地开发数据库，
 * 不允许连接生产环境数据库执行。
 */
@IsolatedDatabaseTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class UserMapperTest {

    /**
     * 注入 MyBatis 自动生成的 UserMapper 代理对象。
     *
     * 测试中直接调用 Mapper 方法，
     * 不经过 Controller 和 Service 层。
     */
    @Autowired
    private UserMapper userMapper;

    /**
     * 注入 Spring JDBC 工具类。
     *
     * 仅用于在测试事务结束后检查数据库，
     * 确认测试数据已经被成功回滚。
     */
    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * 持久层专用测试占位值。
     *
     * 当前阶段尚未引入 BCrypt，
     * 因此使用虚构字符串测试数据库字段存储及映射。
     *
     * 这不是合法的 BCrypt 哈希，
     * 不允许在实际用户注册业务中使用。
     */
    private static final String TEST_PASSWORD_HASH =
            "mapper_test_hash_placeholder";

    /**
     * 当前测试方法使用的随机用户名。
     *
     * 每次测试前重新生成，
     * 避免不同测试之间以及测试与已有数据之间发生冲突。
     */
    private String testUsername;

    /**
     * 每个测试方法执行前自动调用。
     *
     * 使用 UUID 生成随机字符串，
     * 截取其中的 16 个字符并添加 mt_ 前缀。
     *
     * 最终用户名长度为 19，
     * 符合 TradeSim 用户名长度及字符规则。
     */
    @BeforeEach
    void setUp() {
        testUsername = "mt_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 16);
    }

    /**
     * 创建一个尚未保存到数据库的测试用户对象。
     *
     * 该方法只负责构造测试数据，
     * 不会直接执行数据库操作。
     *
     * id、createTime、updateTime 不主动设置，
     * 由数据库在插入记录时自动生成。
     *
     * @param username 测试用户名
     * @return 待插入数据库的用户实体
     */
    private SysUser createTestUser(String username) {
        SysUser user = new SysUser();

        user.setUsername(username);
        user.setPasswordHash(TEST_PASSWORD_HASH);
        user.setRole("USER");
        user.setStatus("ACTIVE");

        return user;
    }

    /**
     * 测试 Spring 容器是否能够正常注入 UserMapper。
     *
     * 如果 Mapper 未被扫描或未正确注册，
     * Spring 容器通常会在测试初始化阶段直接报错。
     */
    @Test
    void testMapperInjection() {
        assertNotNull(userMapper, "UserMapper 注入失败");
    }

    /**
     * 测试新增用户、INSERT 影响行数及主键回填。
     *
     * 同时验证通过用户名和用户 ID 查询数据库时，
     * MyBatis 能否正确完成实体字段映射。
     */
    @Test
    void testInsertAndQueryUser() {

        // 1. 创建尚未保存到数据库的用户对象。
        SysUser user = createTestUser(testUsername);

        // 插入之前，数据库尚未为用户分配主键。
        assertNull(user.getId(), "插入前 ID 应为 null");

        // 2. 执行 INSERT 操作。
        int rows = userMapper.insert(user);

        // 正常插入一条记录时，影响行数应为 1。
        assertEquals(1, rows, "新增用户影响行数错误");

        // MyBatis 应将数据库生成的主键回填到原对象。
        assertNotNull(user.getId(), "数据库主键未成功回填");
        assertTrue(user.getId() > 0, "用户 ID 应为正数");

        // 3. 根据用户名重新查询数据库。
        SysUser byUsername =
                userMapper.findByUsername(testUsername);

        assertNotNull(byUsername, "根据用户名查询失败");

        // 检查数据库记录是否与插入时的数据一致。
        assertEquals(user.getId(), byUsername.getId());
        assertEquals(testUsername, byUsername.getUsername());
        assertEquals("USER", byUsername.getRole());
        assertEquals("ACTIVE", byUsername.getStatus());

        // 验证 password_hash 到 passwordHash 的驼峰映射。
        // 使用布尔断言，避免断言失败时直接输出哈希内容。
        assertTrue(
                TEST_PASSWORD_HASH.equals(
                        byUsername.getPasswordHash()
                ),
                "密码哈希字段存储或映射错误"
        );

        // 验证数据库是否自动生成创建时间和更新时间。
        assertNotNull(
                byUsername.getCreateTime(),
                "创建时间未自动生成或映射失败"
        );

        assertNotNull(
                byUsername.getUpdateTime(),
                "更新时间未自动生成或映射失败"
        );

        // 更新时间不应早于创建时间。
        assertFalse(
                byUsername.getUpdateTime()
                        .isBefore(byUsername.getCreateTime()),
                "更新时间不应早于创建时间"
        );

        // 4. 根据数据库生成的主键重新查询用户。
        SysUser byId = userMapper.findById(user.getId());

        assertNotNull(byId, "根据 ID 查询失败");

        // 验证两个查询方法返回的用户记录一致。
        assertEquals(byUsername.getId(), byId.getId());
        assertEquals(byUsername.getUsername(), byId.getUsername());
        assertEquals(byUsername.getRole(), byId.getRole());
        assertEquals(byUsername.getStatus(), byId.getStatus());
        assertEquals(byUsername.getCreateTime(), byId.getCreateTime());
        assertEquals(byUsername.getUpdateTime(), byId.getUpdateTime());

        assertTrue(
                TEST_PASSWORD_HASH.equals(byId.getPasswordHash()),
                "根据 ID 查询时密码哈希映射错误"
        );
    }

    /**
     * 测试查询不存在的用户。
     *
     * 当前 Mapper 方法返回单个 SysUser 对象，
     * 当数据库没有匹配记录时，应当返回 null。
     *
     * 后续 Service 层将根据 null 判断用户是否存在。
     */
    @Test
    void testFindNonexistentUser() {

        // 当前测试未插入该随机用户名对应的记录。
        SysUser byUsername =
                userMapper.findByUsername(testUsername);

        assertNull(byUsername, "不存在的用户名应返回 null");

        // 正常自增主键为正数。
        // 此处使用 -1 作为约定不存在的测试 ID。
        SysUser byId = userMapper.findById(-1L);

        assertNull(byId, "不存在的用户 ID 应返回 null");
    }

    /**
     * 测试用户名唯一约束。
     *
     * 即使 Service 层未来已经实现重复用户名检查，
     * 数据库唯一索引仍然是防止重复注册的最终保障。
     */
    @Test
    void testDuplicateUsername() {

        // 第一次插入用户名，应当成功。
        SysUser firstUser = createTestUser(testUsername);

        assertEquals(1, userMapper.insert(firstUser));

        // 创建具有相同用户名的第二个用户。
        SysUser secondUser = createTestUser(testUsername);

        // 第二次插入应违反数据库唯一约束。
        // MyBatis-Spring 应将数据库异常转换为
        // Spring 的 DuplicateKeyException。
        assertThrows(
                DuplicateKeyException.class,
                () -> userMapper.insert(secondUser),
                "重复用户名应触发数据库唯一约束异常"
        );
    }

    /**
     * 测试用户名唯一索引是否区分大小写。
     *
     * TradeSim 数据库设计规定 username 唯一索引
     * 不区分大小写。
     *
     * 因此，同一个用户名的小写形式和大写形式
     * 不允许同时存在于数据库中。
     */
    @Test
    void testCaseInsensitiveUsername() {

        // 首先插入小写形式的用户名。
        SysUser firstUser = createTestUser(testUsername);

        assertEquals(1, userMapper.insert(firstUser));

        // 将相同用户名转换为大写。
        // 使用 Locale.ROOT 避免操作系统语言环境影响结果。
        String upperUsername =
                testUsername.toUpperCase(Locale.ROOT);

        // 验证数据库能够通过大写用户名查询到原记录。
        SysUser queriedUser =
                userMapper.findByUsername(upperUsername);

        assertNotNull(queriedUser);
        assertEquals(firstUser.getId(), queriedUser.getId());

        // 尝试插入只有大小写不同的用户名。
        SysUser secondUser = createTestUser(upperUsername);

        // 由于用户名唯一索引不区分大小写，
        // 数据库应拒绝本次插入。
        assertThrows(
                DuplicateKeyException.class,
                () -> userMapper.insert(secondUser),
                "用户名唯一索引应不区分大小写"
        );
    }

    /**
     * 测试事务结束后自动执行。
     *
     * @Transactional 默认会让 Spring 测试事务
     * 在每个测试方法结束后自动回滚。
     *
     * @AfterTransaction 标记的方法会在测试事务
     * 完成回滚之后执行，因此能够独立检查数据库，
     * 确认测试用户没有残留。
     */
    @AfterTransaction
    void verifyRollback() {

        // 如果测试未完成初始化，则不进行用户名检查。
        if (testUsername == null) {
            return;
        }

        // 使用 JdbcTemplate 直接查询数据库，
        // 不依赖正在被测试的 UserMapper 查询方法。
        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM sys_user
                WHERE username = ?
                """,
                Integer.class,
                testUsername
        );

        // 事务回滚之后，测试用户名对应的记录数应为 0。
        assertEquals(
                Integer.valueOf(0),
                count,
                "测试事务回滚失败，数据库中存在残留测试数据"
        );
    }
}
