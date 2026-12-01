
package com.tradesim.user.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用户模块密码编码器测试类。
 *
 * 通过加载 PasswordConfig 配置类，验证 Spring 容器
 * 中注册的 PasswordEncoder 是否符合项目安全要求。
 *
 * 主要测试内容：
 * 1. 密码编码器是否能够被 Spring 正常注入。
 * 2. BCrypt 是否能够生成符合要求的密码哈希。
 * 3. 相同密码是否能够生成不同的哈希结果。
 * 4. 正确密码是否能够通过匹配验证。
 * 5. 错误密码是否能够被拒绝。
 * 6. Unicode 字符及密码首尾空格是否被正确保留。
 *
 * 本测试不依赖数据库，不启动 Web 服务，
 * 也不涉及用户注册及登录的具体业务逻辑。
 *
 * 所有测试密码均为虚构数据，
 * 不允许在测试代码中使用真实用户密码。
 */
@SpringJUnitConfig(PasswordConfig.class)
class PasswordEncoderTest {

    /**
     * 注入 PasswordConfig 中注册的密码编码器。
     *
     * 使用 PasswordEncoder 接口类型，
     * 与后续 Service 层的依赖注入方式保持一致。
     *
     * 不在测试中手动创建 BCryptPasswordEncoder，
     * 确保测试的是项目实际配置的密码编码器。
     */
    @Autowired
    private PasswordEncoder passwordEncoder;

    /**
     * 虚构的正常测试密码。
     *
     * 满足当前注册接口约定的基本密码规则，
     * 仅用于验证密码哈希和匹配功能。
     */
    private static final String TEST_PASSWORD =
            "TradeSim123";

    /**
     * T01：验证密码编码器能否被 Spring 正常注入。
     *
     * 同时检查实际注入的对象是否为 BCrypt 实现，
     * 防止后续配置修改时意外使用其他编码器。
     */
    @Test
    void testPasswordEncoderInjection() {

        // 验证 Spring 容器成功提供密码编码器。
        assertNotNull(
                passwordEncoder,
                "密码编码器注入失败"
        );

        // 验证实际实现类型为 BCryptPasswordEncoder。
        assertInstanceOf(
                BCryptPasswordEncoder.class,
                passwordEncoder,
                "密码编码器不是 BCrypt 实现"
        );
    }

    /**
     * T02：验证 BCrypt 密码哈希生成结果。
     *
     * 标准 BCrypt 哈希通常由 60 个字符组成，
     * 其中包含算法版本、工作因子、随机盐值和哈希结果。
     *
     * 当前项目约定 BCrypt 工作因子为 12。
     */
    @Test
    void testEncodePassword() {

        // 将测试密码转换为 BCrypt 哈希。
        String encodedPassword =
                passwordEncoder.encode(TEST_PASSWORD);

        // 哈希结果不允许为空。
        assertNotNull(
                encodedPassword,
                "密码哈希生成失败"
        );

        // 哈希结果不能与原始密码完全相同。
        assertFalse(
                TEST_PASSWORD.equals(encodedPassword),
                "密码未被正确哈希处理"
        );

        // 标准 BCrypt 哈希长度应为 60 个字符。
        assertEquals(
                60,
                encodedPassword.length(),
                "BCrypt 哈希长度错误"
        );

        // BCrypt 支持不同的版本标识。
        // 检查版本、工作因子及剩余字符格式。
        // 12 表示当前项目配置的工作因子。
        assertTrue(
                encodedPassword.matches(
                        "\\$2[aby]\\$12\\$[./A-Za-z0-9]{53}"
                ),
                "BCrypt 哈希格式或工作因子错误"
        );
    }

    /**
     * T03：验证 BCrypt 随机盐值机制。
     *
     * BCrypt 每次生成密码哈希时都会使用随机盐值。
     * 因此，即使输入完全相同的原始密码，
     * 两次生成的哈希结果通常也不相同。
     *
     * 两个不同的哈希仍然必须能够匹配同一个原始密码。
     */
    @Test
    void testRandomSalt() {

        // 对同一个密码分别执行两次哈希。
        String firstHash =
                passwordEncoder.encode(TEST_PASSWORD);

        String secondHash =
                passwordEncoder.encode(TEST_PASSWORD);

        // 验证两次生成的哈希结果不同。
        assertFalse(
                firstHash.equals(secondHash),
                "相同密码的两次哈希结果不应相同"
        );

        // 验证不同盐值生成的哈希均能正确匹配原始密码。
        assertTrue(
                passwordEncoder.matches(
                        TEST_PASSWORD,
                        firstHash
                ),
                "第一次生成的哈希无法匹配原始密码"
        );

        assertTrue(
                passwordEncoder.matches(
                        TEST_PASSWORD,
                        secondHash
                ),
                "第二次生成的哈希无法匹配原始密码"
        );
    }

    /**
     * T04：验证正确密码匹配。
     *
     * 模拟用户注册时生成密码哈希，
     * 以及用户登录时输入正确密码的场景。
     */
    @Test
    void testCorrectPasswordMatches() {

        // 模拟注册时生成密码哈希。
        String encodedPassword =
                passwordEncoder.encode(TEST_PASSWORD);

        // 模拟登录时验证用户输入的密码。
        boolean matched = passwordEncoder.matches(
                TEST_PASSWORD,
                encodedPassword
        );

        // 正确密码必须能够匹配成功。
        assertTrue(
                matched,
                "正确密码应当匹配成功"
        );
    }

    /**
     * T05：验证错误密码无法匹配。
     *
     * 模拟用户登录时输入错误密码的场景。
     *
     * 密码区分大小写，
     * 即使仅有字母大小写不同，也不应通过验证。
     */
    @Test
    void testIncorrectPasswordDoesNotMatch() {

        String encodedPassword =
                passwordEncoder.encode(TEST_PASSWORD);

        // 使用一个完全不同的密码进行验证。
        assertFalse(
                passwordEncoder.matches(
                        "WrongPassword123",
                        encodedPassword
                ),
                "错误密码不应匹配成功"
        );

        // 使用仅大小写不同的密码进行验证。
        assertFalse(
                passwordEncoder.matches(
                        "tradesim123",
                        encodedPassword
                ),
                "密码应当区分大小写"
        );
    }

    /**
     * T06：验证 Unicode 字符及首尾空格的处理。
     *
     * 根据 TradeSim 接口契约，
     * 用户密码允许包含合法 Unicode 字符及空格。
     *
     * 密码不同于用户名：
     * 用户名需要规范化，
     * 密码则必须保留用户输入的原始内容。
     *
     * 本测试验证密码编码器不会忽略首尾空格。
     */
    @Test
    void testUnicodePasswordAndWhitespace() {

        // 创建包含中文字符和首尾空格的虚构密码。
        String password = " Trade123中文 ";

        // 根据完整的原始密码生成哈希。
        String encodedPassword =
                passwordEncoder.encode(password);

        // 原始密码应能够成功匹配。
        assertTrue(
                passwordEncoder.matches(
                        password,
                        encodedPassword
                ),
                "Unicode 密码应能够正常匹配"
        );

        // 删除首尾空格之后，密码内容已经发生改变。
        // 此时不应通过密码匹配。
        assertFalse(
                passwordEncoder.matches(
                        password.strip(),
                        encodedPassword
                ),
                "密码首尾空格不应被忽略"
        );
    }
}
