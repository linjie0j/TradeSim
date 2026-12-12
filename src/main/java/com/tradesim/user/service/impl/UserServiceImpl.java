package com.tradesim.user.service.impl;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.user.dto.ChangePasswordRequest;
import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.entity.SysUser;
import com.tradesim.user.mapper.UserMapper;
import com.tradesim.user.service.UserService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Locale;
import java.util.regex.Pattern;
import com.tradesim.user.dto.LoginRequest;
import com.tradesim.user.vo.UserInfoVO;
import java.time.ZoneOffset;

/**
 * 用户业务服务实现类。
 *
 * 负责实现 TradeSim 用户模块的核心业务逻辑。
 *
 * 当前版本主要负责：
 * 1. 用户注册参数校验。
 * 2. 用户名规范化及重复检查。
 * 3. BCrypt 密码哈希。
 * 4. 用户信息持久化。
 * 5. 并发重复注册异常处理。
 *
 * Service 层只负责业务逻辑，不直接处理 HTTP 请求，
 * 不直接返回 Result 统一响应对象。
 *
 * 业务异常通过 BusinessException 向上传递，
 * 由公共异常处理组件统一转换为 HTTP 响应。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    /**
     * 用户持久层接口。
     *
     * 由 MyBatis 创建动态代理对象，
     * 用于执行用户信息查询及新增操作。
     */
    private final UserMapper userMapper;

    /**
     * 密码编码器。
     *
     * 由 PasswordConfig 配置类创建，
     * 当前实现为工作因子为 12 的 BCryptPasswordEncoder。
     */
    private final PasswordEncoder passwordEncoder;

    /**
     * 数据库 DATETIME 字段统一使用 UTC+08:00。
     *
     * 将 LocalDateTime 转换为对外响应所需的
     * OffsetDateTime 时使用此偏移量。
     */
    private static final ZoneOffset DATABASE_TIME_OFFSET =
            ZoneOffset.ofHours(8);

    /**
     * 用户名合法性校验规则。
     *
     * 仅允许 ASCII 字母、数字及下划线，
     * 长度限制为 4～20 个字符。
     */
    private static final Pattern USERNAME_PATTERN =
            Pattern.compile("^[a-zA-Z0-9_]{4,20}$");

    /**
     * 密码必须至少包含一个 ASCII 字母。
     */
    private static final Pattern PASSWORD_LETTER_PATTERN =
            Pattern.compile("[a-zA-Z]");

    /**
     * 密码必须至少包含一个 ASCII 数字。
     */
    private static final Pattern PASSWORD_DIGIT_PATTERN =
            Pattern.compile("[0-9]");

    /**
     * 注册密码最小 Unicode 码点数量。
     */
    private static final int PASSWORD_MIN_LENGTH = 8;

    /**
     * 注册密码最大 Unicode 码点数量。
     */
    private static final int PASSWORD_MAX_LENGTH = 64;

    /**
     * BCrypt 密码允许的最大 UTF-8 字节数。
     */
    private static final int PASSWORD_MAX_BYTES = 72;

    /**
     * 普通注册用户的默认角色。
     *
     * 不允许客户端自行指定管理员角色。
     */
    private static final String DEFAULT_ROLE = "USER";

    /**
     * 新注册用户的默认账户状态。
     */
    private static final String DEFAULT_STATUS = "ACTIVE";

    /**
     * sys_user 表的用户名唯一索引名称。
     *
     * 用于识别数据库重复用户名异常。
     */
    private static final String USERNAME_UNIQUE_KEY =
            "uk_sys_user_username";

    /**
     * 注册新用户。
     *
     * 对应 RESTful API：POST /api/v1/users
     *
     * 注册流程：
     * 1. 检查请求对象。
     * 2. 规范化并校验用户名。
     * 3. 校验原始密码。
     * 4. 查询用户名是否已存在。
     * 5. 使用 BCrypt 生成密码哈希。
     * 6. 构建用户实体。
     * 7. 插入数据库并检查执行结果。
     * 8. 处理并发重复注册异常。
     *
     * 注册成功后不自动登录、不签发 JWT，
     * 不开立证券账户，也不发放模拟资金。
     *
     * @param request 用户注册请求 DTO
     */
    @Override
    @Transactional
    public void register(RegisterRequest request) {

        // ==============================
        // 1. 检查注册请求
        // ==============================

        // 防止请求对象为空时发生空指针异常。
        if (request == null) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // ==============================
        // 2. 用户名规范化
        // ==============================

        // 去除首尾空白、检查格式并统一转换为小写。
        String username = normalizeUsername(
                request.getUsername()
        );

        // ==============================
        // 3. 密码合法性校验
        // ==============================

        // 获取用户输入的原始密码。
        // 不进行 trim、大小写转换等操作。
        String password = request.getPassword();

        validatePassword(password);

        // ==============================
        // 4. 检查用户名是否已经注册
        // ==============================

        SysUser existingUser =
                userMapper.findByUsername(username);

        if (existingUser != null) {
            throw new BusinessException(
                    ErrorCode.USERNAME_ALREADY_EXISTS
            );
        }

        // ==============================
        // 5. BCrypt 密码哈希
        // ==============================

        // BCrypt 会生成随机盐值，
        // 相同密码多次编码通常得到不同的哈希结果。
        String passwordHash =
                passwordEncoder.encode(password);

        // ==============================
        // 6. 构建待保存的用户实体
        // ==============================

        SysUser user = new SysUser();

        user.setUsername(username);
        user.setPasswordHash(passwordHash);

        // 角色与状态必须由服务端设置。
        user.setRole(DEFAULT_ROLE);
        user.setStatus(DEFAULT_STATUS);

        // ID 由数据库自动生成。
        // createTime 和 updateTime 由数据库自动维护。
        // 因此不需要在此处主动赋值。

        // ==============================
        // 7. 保存用户记录
        // ==============================

        try {

            int rows = userMapper.insert(user);

            // 正常情况下应当成功插入一条记录。
            if (rows != 1) {
                throw new IllegalStateException(
                        "新增用户影响行数异常"
                );
            }

            // 验证 MyBatis 自增主键回填是否成功。
            if (user.getId() == null || user.getId() <= 0) {
                throw new IllegalStateException(
                        "新增用户主键回填异常"
                );
            }

        } catch (DuplicateKeyException e) {

            // ==============================
            // 8. 处理数据库唯一约束冲突
            // ==============================

            // 注册前查询无法完全防止并发重复注册。
            // 因此必须依靠数据库唯一索引进行最终保障。
            if (isUsernameDuplicate(e)) {

                // 使用公共业务异常组件，
                // 将明确的用户名冲突转换为业务码 1003。
                throw new BusinessException(
                        ErrorCode.USERNAME_ALREADY_EXISTS,
                        e
                );
            }

            // 无法确认属于用户名唯一约束的异常，
            // 不应错误地转换为用户名重复。
            // 保留原始异常并继续向上传递。
            throw e;
        }

        // 记录必要的业务日志。
        // 此时 INSERT 已成功执行，但事务尚未正式提交。
        // 禁止输出密码、密码哈希以及完整请求对象。
        log.info(
                "用户记录插入成功，userId={}",
                user.getId()
        );
    }

    /**
     * 规范化并校验用户名。
     *
     * 处理规则：
     * 1. 用户名不能为 null。
     * 2. 去除首尾空白字符。
     * 3. 校验用户名长度及字符范围。
     * 4. 使用 Locale.ROOT 统一转换为小写。
     *
     * 必须先检查 ASCII 字符范围，再转换小写，
     * 避免某些非 ASCII 字符经过大小写转换后
     * 被意外接受。
     *
     * @param username 原始用户名
     * @return 规范化后的用户名
     */
    private String normalizeUsername(String username) {

        // 用户名不能为空。
        if (username == null) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 去除首尾空白字符。
        String normalizedUsername = username.strip();

        // 检查用户名是否符合完整正则表达式。
        if (!USERNAME_PATTERN
                .matcher(normalizedUsername)
                .matches()) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 使用与语言环境无关的小写转换规则，
        // 避免服务器操作系统语言设置影响用户名。
        return normalizedUsername.toLowerCase(Locale.ROOT);
    }

    /**
     * 校验注册密码是否合法。
     *
     * 当前注册密码必须满足以下要求：
     * 1. 不允许 null 或空字符串。
     * 2. Unicode 码点数量为 8～64。
     * 3. UTF-8 编码长度不超过 72 字节。
     * 4. 至少包含一个 ASCII 字母。
     * 5. 至少包含一个 ASCII 数字。
     * 6. 禁止 NUL 字符。
     * 7. 禁止无法合法编码的 Unicode 字符串。
     *
     * 密码必须保留用户原始输入，
     * 不进行去除空白、大小写转换或静默截断。
     *
     * @param password 原始密码
     */
    private void validatePassword(String password) {

        // 1. 检查密码是否为空。
        if (password == null || password.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 2. 计算密码包含的 Unicode 码点数量。
        int codePointCount = password.codePointCount(
                0,
                password.length()
        );

        // 检查 Unicode 码点数量是否符合要求。
        if (codePointCount < PASSWORD_MIN_LENGTH
                || codePointCount > PASSWORD_MAX_LENGTH) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 3. 禁止密码中出现 NUL 字符。
        if (password.indexOf('\0') >= 0) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 4. 检查字符串是否能够合法编码为 UTF-8。
        // 防止孤立代理字符在编码时被静默替换。
        if (!StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(password)) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 5. 计算密码 UTF-8 编码后的实际字节数。
        int byteLength = password
                .getBytes(StandardCharsets.UTF_8)
                .length;

        // BCrypt 密码字节数不能超过 72。
        if (byteLength > PASSWORD_MAX_BYTES) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 6. 检查密码是否包含至少一个 ASCII 字母。
        if (!PASSWORD_LETTER_PATTERN
                .matcher(password)
                .find()) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 7. 检查密码是否包含至少一个 ASCII 数字。
        if (!PASSWORD_DIGIT_PATTERN
                .matcher(password)
                .find()) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }
    }

    /**
     * 判断重复键异常是否属于用户名唯一约束冲突。
     *
     * MySQL 重复键错误通常具有以下特征：
     * 1. 数据库错误码为 1062。
     * 2. SQLState 为 23000。
     * 3. 异常消息中包含发生冲突的唯一索引名称。
     *
     * DuplicateKeyException 只能表明发生了重复键冲突，
     * 不能直接说明具体是哪一个唯一约束发生冲突。
     *
     * 因此必须进一步检查底层 SQLException，
     * 确认冲突的索引是 uk_sys_user_username，
     * 才能将其转换为用户名已存在业务异常。
     *
     * @param exception MyBatis-Spring 转换后的重复键异常
     * @return 是否属于用户名唯一约束冲突
     */
    private boolean isUsernameDuplicate(
            DuplicateKeyException exception) {

        // 获取异常链中的底层原因。
        Throwable cause = exception.getCause();

        // 逐层检查异常原因。
        while (cause != null) {

            // 判断当前异常是否为 JDBC 数据库异常。
            if (cause instanceof SQLException sqlException) {

                // 检查 MySQL 数据库错误码及 SQLState。
                if (sqlException.getErrorCode() == 1062
                        && "23000".equals(
                        sqlException.getSQLState()
                )) {

                    // 获取数据库异常消息。
                    // 该消息只用于内部判断，
                    // 不允许直接返回给客户端。
                    String message = sqlException.getMessage();

                    if (message != null) {

                        // MySQL 可能返回不带表名的索引名称，
                        // 也可能返回带有表名的索引名称。
                        if (message.endsWith(
                                "for key '" +
                                        USERNAME_UNIQUE_KEY + "'"
                        ) || message.endsWith(
                                "for key 'sys_user." +
                                        USERNAME_UNIQUE_KEY + "'"
                        )) {

                            return true;
                        }
                    }
                }
            }

            // 当前异常不是目标异常，
            // 继续检查更底层的异常原因。
            cause = cause.getCause();
        }

        // 无法确认属于用户名唯一约束冲突时，
        // 不进行业务异常转换。
        return false;
    }

    /**
     * 验证用户登录凭据。
     *
     * 业务流程：
     * 1. 校验请求参数。
     * 2. 规范化用户名。
     * 3. 查询数据库中的用户记录。
     * 4. 使用 BCrypt 验证密码。
     * 5. 检查账户状态。
     * 6. 返回认证成功的用户 ID 和令牌版本。
     *
     * 本方法只负责业务层身份验证，
     * Controller 在凭据验证成功后签发 JWT。
     *
     * @param request 用户登录请求
     * @return 认证成功的用户 ID 和令牌版本
     */
    @Override
    public LoginIdentity login(LoginRequest request) {

        // 1. 检查登录请求是否为空。
        if (request == null) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 2. 复用注册业务已有的用户名规范化方法。
        String username = normalizeUsername(
                request.getUsername()
        );

        // 3. 校验登录密码的基本安全规则。
        // 不对密码进行 trim 或大小写转换。
        String password = request.getPassword();

        validateLoginPassword(password);

        // 4. 根据规范化后的用户名查询用户。
        SysUser user = userMapper.findByUsername(username);

        // 用户不存在与密码错误使用同一个业务错误码，
        // 避免通过响应内容暴露用户名是否存在。
        if (user == null) {
            throw new BusinessException(
                    ErrorCode.INVALID_CREDENTIALS
            );
        }

        // 5. 使用 BCrypt 验证原始密码与数据库哈希。
        if (!passwordEncoder.matches(
                password,
                user.getPasswordHash()
        )) {

            throw new BusinessException(
                    ErrorCode.INVALID_CREDENTIALS
            );
        }

        // 6. 只有密码正确后，才检查账户是否被停用。
        if ("DISABLED".equals(user.getStatus())) {

            throw new BusinessException(
                    ErrorCode.USER_DISABLED
            );
        }

        // 防御性检查：只允许状态明确为 ACTIVE 的用户登录。
        // 未知状态属于内部数据异常，不能授予登录权限。
        if (!DEFAULT_STATUS.equals(user.getStatus())) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 确认用户 ID 合法。
        if (user.getId() == null || user.getId() <= 0) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        return new LoginIdentity(user.getId(), user.getTokenVersion());
    }

    @Override
    @Transactional
    public void changePassword(long userId, int tokenVersion, ChangePasswordRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        }
        String current = request.getCurrentPassword();
        String next = request.getNewPassword();
        validateLoginPassword(current);
        validatePassword(next);

        SysUser user = userMapper.findById(userId);
        if (user == null || user.getTokenVersion() != tokenVersion) {
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
        if (!passwordEncoder.matches(current, user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.CURRENT_PASSWORD_INCORRECT);
        }
        if (current.equals(next)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        }
        // BCrypt 计算期间不持有行锁。同版本并发请求只有一个可以提交。
        if (userMapper.changePassword(userId, tokenVersion, passwordEncoder.encode(next)) != 1) {
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
    }

    /**
     * 校验登录密码的基本安全规则。
     *
     * 与注册密码校验不同，登录不检查密码强度。
     * 仅检查非空、合法 Unicode、NUL 和 BCrypt 字节限制。
     *
     * @param password 原始登录密码
     */
    private void validateLoginPassword(String password) {

        if (password == null || password.isEmpty()) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 禁止 NUL 字符。
        if (password.indexOf('\0') >= 0) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 防止非法 Unicode 字符串在 UTF-8 编码时被替换。
        if (!StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(password)) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }

        // 复用注册业务已有的 BCrypt 字节数限制。
        int byteLength = password
                .getBytes(StandardCharsets.UTF_8)
                .length;

        if (byteLength > PASSWORD_MAX_BYTES) {

            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED
            );
        }
    }

    /**
     * 查询当前已认证用户的信息。
     *
     * 每次查询都从数据库读取最新用户状态，
     * 防止已经停用的用户继续访问受保护接口。
     *
     * 本方法与 HTTP 请求无关，
     * 认证层负责处理令牌失效。
     *
     * @param userId 服务端认证获得的用户 ID
     * @return 当前用户信息 VO
     */
    @Override
    public UserInfoVO getCurrentUser(Long userId, int tokenVersion) {

        // 1. 防御性检查，拒绝非法认证用户 ID。
        if (userId == null || userId <= 0) {
            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID
            );
        }

        // 2. 根据用户 ID 查询数据库中的最新用户信息。
        SysUser user = userMapper.findById(userId);

        // 3. 用户已经不存在，当前认证凭证不再有效。
        if (user == null || user.getTokenVersion() != tokenVersion) {
            throw new BusinessException(
                    ErrorCode.TOKEN_INVALID
            );
        }

        // 4. 检查用户当前账户状态。
        if ("DISABLED".equals(user.getStatus())) {
            throw new BusinessException(
                    ErrorCode.USER_DISABLED
            );
        }

        // 未知状态属于内部数据异常，不允许继续访问。
        if (!DEFAULT_STATUS.equals(user.getStatus())) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 5. 将数据库实体转换为 API 响应 VO。
        // ID 转换为字符串，创建时间附加数据库统一时区。
        // 不返回密码哈希、更新时间等内部字段。
        return new UserInfoVO(
                user.getId().toString(),
                user.getUsername(),
                user.getRole(),
                user.getStatus(),
                user.getCreateTime().atOffset(DATABASE_TIME_OFFSET)
        );
    }
}
