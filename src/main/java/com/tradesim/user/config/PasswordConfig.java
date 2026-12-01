package com.tradesim.user.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 用户模块密码安全配置类。
 *
 * 负责创建并配置用户模块使用的密码编码器，
 * 将密码编码器交由 Spring IOC 容器统一管理。
 *
 * TradeSim v0.1.0 采用 BCrypt 算法进行密码哈希，
 * 不允许将用户原始密码直接保存到数据库中。
 *
 * 该配置仅提供密码哈希和密码匹配能力，
 * 不负责 JWT 签发、身份认证和接口权限控制。
 */
@Configuration(proxyBeanMethods = false)
public class PasswordConfig {

    /**
     * BCrypt 密码哈希工作因子。
     *
     * 工作因子决定 BCrypt 算法的计算成本，
     * 每增加 1，主要计算工作量约增加一倍。
     *
     * Spring Security 默认工作因子为 10，
     * TradeSim v0.1.0 根据接口设计契约暂定为 12，
     * 后续可根据服务器性能及实际安全需求进行调整。
     */
    private static final int BCRYPT_STRENGTH = 12;

    /**
     * 创建 BCrypt 密码编码器。
     *
     * 通过 @Bean 注解将 PasswordEncoder 对象
     * 注册到 Spring IOC 容器中。
     *
     * 用户注册业务使用 encode() 方法，
     * 将原始密码转换为包含随机盐值的 BCrypt 哈希。
     *
     * 用户登录业务使用 matches() 方法，
     * 验证输入的原始密码是否与数据库哈希匹配。
     *
     * 返回 PasswordEncoder 接口类型，
     * 使 Service 层依赖密码编码抽象，
     * 而不是直接依赖具体的 BCrypt 实现类。
     *
     * 注意：
     * 调用编码器之前，业务层仍须按照接口契约
     * 完成密码长度、UTF-8 字节数及合法字符校验。
     *
     * @return 由 Spring 管理的 BCrypt 密码编码器
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(BCRYPT_STRENGTH);
    }
}
