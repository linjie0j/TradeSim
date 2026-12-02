package com.tradesim.user.service.impl;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.entity.SysUser;
import com.tradesim.user.mapper.UserMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 用户注册业务单元测试。
 *
 * 测试目标为 UserServiceImpl 中的 register 方法。
 *
 * 使用 Mockito 模拟 Mapper 和 PasswordEncoder，
 * 在不启动 Spring 容器、不连接真实数据库的情况下，
 * 独立验证用户注册业务逻辑是否正确。
 *
 * 真实 BCrypt 哈希、数据库事务及并发注册行为，
 * 将在后续集成测试中进行验证。
 */
class UserServiceImplTest {

    /**
     * 模拟用户持久层组件。
     */
    private UserMapper userMapper;

    /**
     * 模拟密码编码器。
     */
    private PasswordEncoder passwordEncoder;

    /**
     * 实际被测试的业务实现对象。
     */
    private UserServiceImpl userService;

    private static final String VALID_USERNAME = "trade_user";

    private static final String VALID_PASSWORD = "Trade1234";

    /**
     * 模拟密码编码器返回的哈希占位值。
     *
     * 该字符串不是真实 BCrypt 哈希，
     * 仅用于验证 Service 是否正确使用编码器返回值。
     */
    private static final String MOCK_PASSWORD_HASH =
            "mock_password_hash";

    /**
     * 每个测试方法执行前重新创建模拟对象。
     *
     * 保证不同测试之间的数据和调用记录相互独立。
     */
    @BeforeEach
    void setUp() {

        userMapper = mock(UserMapper.class);
        passwordEncoder = mock(PasswordEncoder.class);

        // 使用构造方法注入模拟依赖。
        userService = new UserServiceImpl(
                userMapper,
                passwordEncoder
        );
    }

    /**
     * 构建注册请求对象。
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
     * 配置用户名不存在、密码哈希及插入成功的模拟行为。
     *
     * 模拟 MyBatis 在 INSERT 成功后，
     * 将数据库生成的主键回填到 SysUser 对象。
     */

    /**
     * 配置正常注册所需的模拟行为。
     *
     * 默认使用标准测试用户名。
     */
    private void mockSuccessfulRegistration(String password) {

        mockSuccessfulRegistration(VALID_USERNAME, password);
    }

    /**
     * 配置指定用户名和密码的正常注册模拟行为。
     *
     * @param username 规范化后的预期用户名
     * @param password 原始密码
     */
    private void mockSuccessfulRegistration(
            String username,
            String password) {

        // 模拟用户名不存在。
        when(userMapper.findByUsername(username))
                .thenReturn(null);

        // 模拟密码哈希。
        when(passwordEncoder.encode(password))
                .thenReturn(MOCK_PASSWORD_HASH);

        // 模拟数据库插入成功及主键回填。
        when(userMapper.insert(any(SysUser.class)))
                .thenAnswer(invocation -> {

                    SysUser user = invocation.getArgument(0);

                    user.setId(10001L);

                    return 1;
                });
    }


    /**
     * T01：正常注册。
     *
     * 同时验证用户名规范化、密码原样传递、
     * 密码哈希存储、默认角色、默认状态及调用顺序。
     */
    @Test
    void testRegisterSuccess() {

        String rawUsername = "  Trade_User  ";
        String rawPassword = " Aa123456 ";

        mockSuccessfulRegistration(rawPassword);

        // 正常注册不应抛出任何异常。
        assertDoesNotThrow(() ->
                userService.register(
                        createRequest(rawUsername, rawPassword)
                )
        );

        // 捕获实际传递给 Mapper 的用户实体对象。
        ArgumentCaptor<SysUser> captor =
                ArgumentCaptor.forClass(SysUser.class);

        // 验证先查询用户名，再执行密码哈希，最后插入数据库。
        InOrder inOrder = inOrder(
                userMapper,
                passwordEncoder
        );

        inOrder.verify(userMapper)
                .findByUsername(VALID_USERNAME);

        // 密码必须保留首尾空格。
        inOrder.verify(passwordEncoder)
                .encode(rawPassword);

        inOrder.verify(userMapper)
                .insert(captor.capture());

        SysUser savedUser = captor.getValue();

        // 验证持久化对象是否符合注册业务规则。
        assertEquals(VALID_USERNAME, savedUser.getUsername());
        assertEquals(MOCK_PASSWORD_HASH, savedUser.getPasswordHash());

        assertNotEquals(rawPassword, savedUser.getPasswordHash());

        assertEquals("USER", savedUser.getRole());
        assertEquals("ACTIVE", savedUser.getStatus());

        assertEquals(Long.valueOf(10001L), savedUser.getId());

        // 时间字段应由数据库维护，而非 Service 主动生成。
        assertNull(savedUser.getCreateTime());
        assertNull(savedUser.getUpdateTime());

        // 确认没有执行额外的数据库操作或密码编码操作。
        verifyNoMoreInteractions(userMapper, passwordEncoder);
    }

    /**
     * T02：允许恰好达到 72 个 UTF-8 字节的合法密码。
     *
     * A1 占 2 字节；
     * 22 个中文字符占 66 字节；
     * abcd 占 4 字节；
     * 合计 72 字节。
     */
    @Test
    void testPasswordAt72ByteBoundary() {

        String password = "A1" + "中".repeat(22) + "abcd";

        mockSuccessfulRegistration(password);

        assertDoesNotThrow(() ->
                userService.register(
                        createRequest(VALID_USERNAME, password)
                )
        );

        verify(passwordEncoder).encode(password);
        verify(userMapper).insert(any(SysUser.class));
    }

    /**
     * T03：允许恰好包含 64 个 Unicode 码点的合法密码。
     */
    @Test
    void testPasswordAt64CodePointBoundary() {

        String supplementaryCharacter =
                new String(Character.toChars(0x1F600));

        // 2个字符 + 61个x + 1个补充平面字符 = 64个码点。
        String password =
                "A1" + "x".repeat(61) + supplementaryCharacter;

        // Unicode码点数量为64。
        assertEquals(
                64,
                password.codePointCount(0, password.length())
        );

        // UTF-16代码单元数量为65。
        assertEquals(65, password.length());

        mockSuccessfulRegistration(password);

        assertDoesNotThrow(() ->
                userService.register(
                        createRequest(VALID_USERNAME, password)
                )
        );

        verify(passwordEncoder).encode(password);
        verify(userMapper).insert(any(SysUser.class));
    }

    /**
     * T04：拒绝空注册请求。
     */
    @Test
    void testNullRequest() {

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> userService.register(null)
        );

        assertEquals(
                ErrorCode.VALIDATION_FAILED,
                exception.getErrorCode()
        );

        // 非法请求不应触发数据库操作及密码哈希。
        verifyNoInteractions(userMapper, passwordEncoder);
    }

    /**
     * T05：拒绝不符合规则的用户名。
     */
    @Test
    void testInvalidUsernames() {

        String[] invalidUsernames = {
                null,
                "",
                "   ",
                "abc",
                "a".repeat(21),
                "trade user",
                "trade-user",
                "用户1234",
                "trade@user",
                "Kabc"
        };

        for (String username : invalidUsernames) {

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> userService.register(
                            createRequest(username, VALID_PASSWORD)
                    )
            );

            assertEquals(
                    ErrorCode.VALIDATION_FAILED,
                    exception.getErrorCode()
            );
        }

        verifyNoInteractions(userMapper, passwordEncoder);
    }

    /**
     * T06：拒绝不符合规则的密码。
     *
     * 覆盖空密码、长度越界、缺少字母或数字、
     * UTF-8 字节数越界、NUL 字符及非法代理字符。
     */
    @Test
    void testInvalidPasswords() {

        String[] invalidPasswords = {
                null,
                "",
                "   ",
                "Aa12345",
                "A1" + "x".repeat(63),
                "12345678",
                "abcdefgh",
                "A1" + "中".repeat(22) + "abcde",
                "Trade1234" + '\0',
                "Trade1234" + (char) 0xD800
        };

        for (String password : invalidPasswords) {

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> userService.register(
                            createRequest(VALID_USERNAME, password)
                    )
            );

            assertEquals(
                    ErrorCode.VALIDATION_FAILED,
                    exception.getErrorCode()
            );
        }

        // 校验失败后不能继续查询或写入数据库。
        verifyNoInteractions(userMapper, passwordEncoder);
    }

    /**
     * T07：注册前发现用户名已经存在。
     *
     * 此时应立即拒绝注册，
     * 不执行耗时的 BCrypt，也不执行 INSERT。
     */
    @Test
    void testUsernameAlreadyExists() {

        SysUser existingUser = new SysUser();
        existingUser.setId(10001L);
        existingUser.setUsername(VALID_USERNAME);

        when(userMapper.findByUsername(VALID_USERNAME))
                .thenReturn(existingUser);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> userService.register(
                        createRequest(
                                VALID_USERNAME,
                                VALID_PASSWORD
                        )
                )
        );

        assertEquals(
                ErrorCode.USERNAME_ALREADY_EXISTS,
                exception.getErrorCode()
        );

        verify(userMapper).findByUsername(VALID_USERNAME);

        verify(userMapper, never())
                .insert(any(SysUser.class));

        verifyNoInteractions(passwordEncoder);
    }


    /**
     * T14：用户名恰好为4个字符时允许注册。
     */
    @Test
    void testUsernameAt4CharacterBoundary() {

        String rawUsername = "Ab_1";
        String normalizedUsername = "ab_1";

        mockSuccessfulRegistration(
                normalizedUsername,
                VALID_PASSWORD
        );

        assertDoesNotThrow(() ->
                userService.register(
                        createRequest(rawUsername, VALID_PASSWORD)
                )
        );

        ArgumentCaptor<SysUser> captor =
                ArgumentCaptor.forClass(SysUser.class);

        verify(userMapper).insert(captor.capture());

        assertEquals(
                normalizedUsername,
                captor.getValue().getUsername()
        );
    }

    /**
     * T15：用户名恰好为20个字符时允许注册。
     */
    @Test
    void testUsernameAt20CharacterBoundary() {

        String rawUsername = "A".repeat(20);
        String normalizedUsername = "a".repeat(20);

        mockSuccessfulRegistration(
                normalizedUsername,
                VALID_PASSWORD
        );

        assertDoesNotThrow(() ->
                userService.register(
                        createRequest(rawUsername, VALID_PASSWORD)
                )
        );

        ArgumentCaptor<SysUser> captor =
                ArgumentCaptor.forClass(SysUser.class);

        verify(userMapper).insert(captor.capture());

        assertEquals(
                normalizedUsername,
                captor.getValue().getUsername()
        );
    }

    /**
     * T16：密码恰好为8个Unicode码点时允许注册。
     */
    @Test
    void testPasswordAt8CodePointBoundary() {

        // 7个ASCII字符 + 1个补充平面Unicode字符 = 8个码点。
        String supplementaryCharacter =
                new String(Character.toChars(0x1F600));

        String password = "A1abcde" + supplementaryCharacter;

        assertEquals(
                8,
                password.codePointCount(0, password.length())
        );

        mockSuccessfulRegistration(password);

        assertDoesNotThrow(() ->
                userService.register(
                        createRequest(VALID_USERNAME, password)
                )
        );

        verify(passwordEncoder).encode(password);
        verify(userMapper).insert(any(SysUser.class));
    }


    /**
     * 构造模拟 MySQL 重复键异常。
     *
     * MySQL 重复键错误码为 1062，
     * SQLState 为 23000。
     *
     * indexName 用于模拟不同的唯一索引冲突。
     */
    private DuplicateKeyException createDuplicateException(
            String indexName) {

        SQLException sqlException = new SQLException(
                "Duplicate entry 'trade_user' for key '"
                        + indexName + "'",
                "23000",
                1062
        );

        return new DuplicateKeyException(
                "模拟数据库重复键异常",
                sqlException
        );
    }

    /**
     * 验证指定用户名唯一索引冲突能够转换为业务异常。
     */
    private void assertUsernameDuplicate(String indexName) {

        when(userMapper.findByUsername(VALID_USERNAME))
                .thenReturn(null);

        when(passwordEncoder.encode(VALID_PASSWORD))
                .thenReturn(MOCK_PASSWORD_HASH);

        DuplicateKeyException duplicateException =
                createDuplicateException(indexName);

        // 模拟注册前查询不存在，但 INSERT 时发生冲突。
        when(userMapper.insert(any(SysUser.class)))
                .thenThrow(duplicateException);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> userService.register(
                        createRequest(
                                VALID_USERNAME,
                                VALID_PASSWORD
                        )
                )
        );

        assertEquals(
                ErrorCode.USERNAME_ALREADY_EXISTS,
                exception.getErrorCode()
        );

        // 验证业务异常保留了原始数据库异常。
        assertSame(duplicateException, exception.getCause());

        verify(userMapper).insert(any(SysUser.class));
    }

    /**
     * T08：识别带表名的用户名唯一索引冲突。
     */
    @Test
    void testDuplicateUsernameWithTableName() {

        assertUsernameDuplicate(
                "sys_user.uk_sys_user_username"
        );
    }

    /**
     * T09：识别不带表名的用户名唯一索引冲突。
     */
    @Test
    void testDuplicateUsernameWithoutTableName() {

        assertUsernameDuplicate(
                "uk_sys_user_username"
        );
    }

    /**
     * T10：其他唯一约束冲突不能转换为用户名已存在。
     */
    @Test
    void testOtherDuplicateKeyException() {

        when(userMapper.findByUsername(VALID_USERNAME))
                .thenReturn(null);

        when(passwordEncoder.encode(VALID_PASSWORD))
                .thenReturn(MOCK_PASSWORD_HASH);

        DuplicateKeyException originalException =
                createDuplicateException("PRIMARY");

        when(userMapper.insert(any(SysUser.class)))
                .thenThrow(originalException);

        DuplicateKeyException actualException = assertThrows(
                DuplicateKeyException.class,
                () -> userService.register(
                        createRequest(
                                VALID_USERNAME,
                                VALID_PASSWORD
                        )
                )
        );

        // 必须保留并传播原始异常。
        assertSame(originalException, actualException);
    }

    /**
     * T11：数据库连接异常不能被错误转换为用户名重复。
     */
    @Test
    void testDatabaseConnectionFailure() {

        DataAccessResourceFailureException originalException =
                new DataAccessResourceFailureException(
                        "模拟数据库连接失败"
                );

        when(userMapper.findByUsername(VALID_USERNAME))
                .thenThrow(originalException);

        DataAccessResourceFailureException actualException =
                assertThrows(
                        DataAccessResourceFailureException.class,
                        () -> userService.register(
                                createRequest(
                                        VALID_USERNAME,
                                        VALID_PASSWORD
                                )
                        )
                );

        assertSame(originalException, actualException);

        verify(userMapper, never())
                .insert(any(SysUser.class));

        verifyNoInteractions(passwordEncoder);
    }

    /**
     * T12：INSERT 影响行数异常。
     *
     * 注册业务不能将影响行数为 0 的情况视为成功。
     */
    @Test
    void testInsertAffectedRowsInvalid() {

        when(userMapper.findByUsername(VALID_USERNAME))
                .thenReturn(null);

        when(passwordEncoder.encode(VALID_PASSWORD))
                .thenReturn(MOCK_PASSWORD_HASH);

        when(userMapper.insert(any(SysUser.class)))
                .thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                () -> userService.register(
                        createRequest(
                                VALID_USERNAME,
                                VALID_PASSWORD
                        )
                )
        );
    }

    /**
     * T13：INSERT 成功，但数据库主键未正确回填。
     */
    @Test
    void testGeneratedIdMissing() {

        when(userMapper.findByUsername(VALID_USERNAME))
                .thenReturn(null);

        when(passwordEncoder.encode(VALID_PASSWORD))
                .thenReturn(MOCK_PASSWORD_HASH);

        // 返回影响行数 1，但不执行主键回填。
        when(userMapper.insert(any(SysUser.class)))
                .thenReturn(1);

        assertThrows(
                IllegalStateException.class,
                () -> userService.register(
                        createRequest(
                                VALID_USERNAME,
                                VALID_PASSWORD
                        )
                )
        );
    }
}
