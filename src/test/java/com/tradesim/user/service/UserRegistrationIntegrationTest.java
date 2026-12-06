
package com.tradesim.user.service;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.entity.SysUser;
import com.tradesim.user.mapper.UserMapper;
import com.tradesim.testing.IsolatedDatabaseTest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用户注册业务集成测试。
 *
 * 使用真实的 Spring Boot、MyBatis、BCrypt 和 MySQL，
 * 验证用户注册业务的完整执行过程。
 *
 * 与 Mockito 单元测试不同，本测试会真正操作数据库。
 *
 * 注意事项：
 * 1. 仅允许在本地开发数据库中执行。
 * 2. 每次测试使用独立的随机用户名。
 * 3. 测试结束后精确删除本次测试创建的数据。
 * 4. 不在测试类上统一添加 @Transactional，
 *    避免影响多线程并发测试及真实事务提交验证。
 */
@IsolatedDatabaseTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class UserRegistrationIntegrationTest {

    /**
     * 注入真实的用户业务服务。
     *
     * 通过 Spring 管理的 Service 对象调用注册方法，
     * 确保 @Transactional 等机制能够正常参与执行。
     */
    @Autowired
    private UserService userService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    /**
     * 用于独立检查数据库记录数量及清理测试数据。
     */
    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * Spring 事务管理器，用于验证事务回滚行为。
     */
    @Autowired
    private PlatformTransactionManager transactionManager;

    /**
     * 虚构测试密码，故意保留首尾空格，
     * 用于验证注册过程不会擅自修改原始密码。
     */
    private static final String TEST_PASSWORD = " Trade1234 ";

    /**
     * 当前测试专用用户名。
     */
    private String testUsername;

    /**
     * 每个测试方法执行前生成独立用户名。
     *
     * it_ 为注册集成测试专用前缀，
     * 加上16个随机字符后，总长度为19。
     */
    @BeforeEach
    void setUp() {

        String candidate = "it_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 16);

        // 确保随机用户名没有与已有用户发生冲突。
        assertEquals(0, countUsers(candidate));

        testUsername = candidate;
    }

    /**
     * 每个测试结束后清理测试数据。
     *
     * 只删除当前测试生成的完整用户名，
     * 不使用模糊匹配或清空用户表等危险操作。
     */
    @AfterEach
    void cleanUp() {

        if (testUsername != null) {

            jdbcTemplate.update(
                    "DELETE FROM sys_user WHERE username = ?",
                    testUsername
            );

            // 验证测试数据已经清理完成。
            assertEquals(0, countUsers(testUsername));
        }
    }

    /**
     * 构建用户注册请求。
     */
    private RegisterRequest createRequest(
            String username,
            String password) {

        RegisterRequest request = new RegisterRequest();

        request.setUsername(username);
        request.setPassword(password);

        return request;
    }

    /**
     * 使用 JDBC 独立统计指定用户名的记录数量。
     *
     * 不依赖被测试的 UserMapper 查询逻辑，
     * 直接验证数据库中的实际数据。
     */
    private int countUsers(String username) {

        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM sys_user
                WHERE username = ?
                """,
                Integer.class,
                username
        );

        assertNotNull(count);

        return count;
    }

    /**
     * T01：真实用户注册测试。
     *
     * 验证用户名规范化、BCrypt 密码哈希、
     * 默认角色、账户状态及数据库时间字段。
     */
    @Test
    void testRegisterSuccess() {

        // 故意将用户名转换为大写并添加首尾空格。
        String rawUsername =
                "  " + testUsername.toUpperCase(Locale.ROOT) + "  ";

        // 调用真实注册业务。
        userService.register(
                createRequest(rawUsername, TEST_PASSWORD)
        );

        // 注册方法返回后，数据库中应该存在一条记录。
        assertEquals(1, countUsers(testUsername));

        SysUser savedUser =
                userMapper.findByUsername(testUsername);

        assertNotNull(savedUser);

        // 验证数据库主键。
        assertNotNull(savedUser.getId());
        assertTrue(savedUser.getId() > 0);

        // 验证实际存储的用户名已经规范化。
        assertEquals(testUsername, savedUser.getUsername());

        // 验证默认角色及账户状态。
        assertEquals("USER", savedUser.getRole());
        assertEquals("ACTIVE", savedUser.getStatus());

        // 验证数据库存储的是哈希，而不是原始密码。
        String passwordHash = savedUser.getPasswordHash();

        assertNotNull(passwordHash);

        assertFalse(
                TEST_PASSWORD.equals(passwordHash),
                "数据库不允许保存原始密码"
        );

        assertEquals(60, passwordHash.length());

        // 使用真实 BCrypt 验证原始密码能够正确匹配。
        assertTrue(
                passwordEncoder.matches(
                        TEST_PASSWORD,
                        passwordHash
                ),
                "原始密码与数据库哈希不匹配"
        );

        // 去掉首尾空格后的密码不应匹配。
        assertFalse(
                passwordEncoder.matches(
                        TEST_PASSWORD.strip(),
                        passwordHash
                ),
                "注册过程不应擅自去除密码首尾空格"
        );

        // 验证数据库自动维护时间字段。
        assertNotNull(savedUser.getCreateTime());
        assertNotNull(savedUser.getUpdateTime());

        assertFalse(
                savedUser.getUpdateTime()
                        .isBefore(savedUser.getCreateTime())
        );
    }

    /**
     * T02：重复用户名注册测试。
     *
     * 第一次注册成功后，使用大小写不同的相同用户名
     * 再次注册，必须返回用户名已存在的业务异常。
     */
    @Test
    void testDuplicateRegistration() {

        userService.register(
                createRequest(testUsername, TEST_PASSWORD)
        );

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> userService.register(
                        createRequest(
                                testUsername.toUpperCase(Locale.ROOT),
                                TEST_PASSWORD
                        )
                )
        );

        // 验证业务异常类型及业务错误码。
        assertEquals(
                ErrorCode.USERNAME_ALREADY_EXISTS,
                exception.getErrorCode()
        );

        assertEquals(
                Integer.valueOf(1003),
                exception.getCode()
        );

        // 重复注册失败后，数据库仍然只能存在一条记录。
        assertEquals(1, countUsers(testUsername));
    }

    /**
     * T03：并发重复注册测试。
     *
     * 创建两个独立线程，同时尝试注册同一个用户名。
     *
     * 预期：
     * 1. 一个注册请求成功。
     * 2. 另一个请求抛出用户名已存在异常。
     * 3. 数据库最终只保存一条用户记录。
     */
    @Test
    void testConcurrentRegistration() throws Exception {

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        // 用于确认两个线程都已经准备完成。
        CountDownLatch readyLatch = new CountDownLatch(2);

        // 用于让两个线程尽可能同时发起注册。
        CountDownLatch startLatch = new CountDownLatch(1);

        try {

            Future<Boolean> first = executor.submit(() ->
                    executeConcurrentRegistration(
                            readyLatch,
                            startLatch
                    )
            );

            Future<Boolean> second = executor.submit(() ->
                    executeConcurrentRegistration(
                            readyLatch,
                            startLatch
                    )
            );

            // 等待两个线程准备完成，设置超时防止无限等待。
            assertTrue(
                    readyLatch.await(10, TimeUnit.SECONDS),
                    "并发测试线程准备超时"
            );

            // 同时释放两个线程。
            startLatch.countDown();

            // 获取两个线程的实际注册结果。
            boolean firstSuccess =
                    first.get(30, TimeUnit.SECONDS);

            boolean secondSuccess =
                    second.get(30, TimeUnit.SECONDS);

            // 两个结果必须不同，即一个成功、一个失败。
            assertNotEquals(
                    firstSuccess,
                    secondSuccess,
                    "并发重复注册必须恰好有一个请求成功"
            );

            // 数据库唯一约束必须保证只有一条用户记录。
            assertEquals(1, countUsers(testUsername));

        } finally {

            // 即使测试出现异常，也应释放等待线程。
            startLatch.countDown();

            // 关闭线程池，避免测试线程继续运行。
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            30,
                            TimeUnit.SECONDS
                    ),
                    "并发测试线程未正常结束"
            );
        }
    }

    /**
     * 执行单个并发注册任务。
     *
     * 返回 true 表示注册成功。
     * 返回 false 表示用户名已存在。
     *
     * 其他异常不允许被吞掉，必须继续向上传递，
     * 使并发测试能够发现真正的系统故障。
     */
    private boolean executeConcurrentRegistration(
            CountDownLatch readyLatch,
            CountDownLatch startLatch)
            throws InterruptedException {

        // 通知主测试线程：当前线程已经准备完成。
        readyLatch.countDown();

        // 等待统一开始信号。
        if (!startLatch.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException(
                    "等待并发注册开始信号超时"
            );
        }

        try {

            userService.register(
                    createRequest(testUsername, TEST_PASSWORD)
            );

            return true;

        } catch (BusinessException e) {

            // 只有预期的用户名重复异常才视为正常业务失败。
            if (e.getErrorCode()
                    == ErrorCode.USERNAME_ALREADY_EXISTS) {

                return false;
            }

            // 其他业务异常必须导致测试失败。
            throw e;
        }
    }

    /**
     * T04：事务参与及回滚测试。
     *
     * 通过 TransactionTemplate 创建外层事务，
     * 验证注册方法能够加入该事务。
     *
     * 注册完成后主动标记事务回滚，
     * 确认数据库不会保留本次事务创建的用户。
     */
    @Test
    void testRegistrationRollback() {

        TransactionTemplate transactionTemplate =
                new TransactionTemplate(transactionManager);

        transactionTemplate.executeWithoutResult(status -> {

            // 使用恰好72个UTF-8字节的合法密码，
            // 同时验证真实 BCrypt 的密码长度边界。
            String boundaryPassword =
                    "A1" + "中".repeat(22) + "abcd";

            userService.register(
                    createRequest(
                            testUsername,
                            boundaryPassword
                    )
            );

            // 当前事务内部应该能够查询到新注册用户。
            assertEquals(1, countUsers(testUsername));

            SysUser savedUser =
                    userMapper.findByUsername(testUsername);

            assertNotNull(savedUser);

            assertTrue(
                    passwordEncoder.matches(
                            boundaryPassword,
                            savedUser.getPasswordHash()
                    )
            );

            // 主动要求 Spring 回滚当前事务。
            status.setRollbackOnly();
        });

        // 此时事务已经结束，数据库不应保留注册记录。
        assertEquals(
                0,
                countUsers(testUsername),
                "事务回滚后不应存在测试用户"
        );
    }
}
