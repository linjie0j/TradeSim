package com.tradesim.user.mapper;

import com.tradesim.user.entity.SysUser;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 系统用户数据访问接口。
 *
 * 负责对 sys_user 用户表执行数据库操作，
 * 是用户模块的持久层组件。
 *
 * 当前版本主要提供以下功能：
 * 1. 新增用户记录。
 * 2. 根据用户名查询用户。
 * 3. 根据用户 ID 查询用户。
 * 4. 按版本原子更新密码和令牌版本。
 *
 * Mapper 层只负责数据访问，不负责用户名规范化、
 * 密码哈希、账户状态判断及其他业务规则。
 * 上述业务逻辑统一由 Service 层处理。
 *
 * MyBatis 会在运行时为该接口生成代理实现对象，
 * 因此无需手动编写 UserMapperImpl 实现类。
 */
@Mapper
public interface UserMapper {

    /**
     * 新增系统用户。
     *
     * 用于用户注册业务，将经过 Service 层处理后的
     * 用户实体对象保存到 sys_user 表中。
     *
     * 插入时只需要提供以下字段：
     * 1. username：规范化后的用户名。
     * 2. password_hash：BCrypt 密码哈希。
     * 3. role：用户角色。
     * 4. status：账户状态。
     *
     * id 由 MySQL 自动生成。
     * create_time 和 update_time 由数据库自动维护，
     * 因此不需要在 INSERT 语句中显式指定。
     *
     * 插入成功后，MyBatis 将数据库生成的自增主键
     * 自动回填到传入的 SysUser 对象的 id 属性中。
     *
     * 如果用户名违反数据库唯一约束，
     * 数据库将抛出异常，由上层业务进行统一处理。
     *
     * @param user 待保存的用户实体对象
     * @return INSERT 语句影响的记录数，正常插入时为 1
     */
    @Insert("""
            INSERT INTO sys_user (
                username,
                password_hash,
                role,
                status
            )
            VALUES (
                #{username},
                #{passwordHash},
                #{role},
                #{status}
            )
            """)
    @Options(
            useGeneratedKeys = true,
            keyProperty = "id",
            keyColumn = "id"
    )
    int insert(SysUser user);


    /**
     * 根据用户名查询系统用户。
     *
     * 主要用于以下业务场景：
     * 1. 用户注册前检查用户名是否已经存在。
     * 2. 用户登录时查询用户的密码哈希及账户状态。
     *
     * 调用该方法前，Service 层应当完成用户名规范化，
     * 包括去除首尾空白及统一转换为小写。
     *
     * 由于数据库已经为 username 建立唯一索引，
     * 正常情况下最多只能查询到一条用户记录。
     *
     * 查询结果中的下划线命名字段，
     * 通过 MyBatis 驼峰映射配置自动映射到 Java 属性。
     *
     * @param username 规范化后的用户名
     * @return 对应的用户实体；用户不存在时返回 null
     */
    @Select("""
            SELECT
                id,
                username,
                password_hash,
                token_version,
                role,
                status,
                create_time,
                update_time
            FROM sys_user
            WHERE username = #{username}
            """)
    SysUser findByUsername(
            @Param("username") String username
    );


    /**
     * 根据用户主键 ID 查询系统用户。
     *
     * 主要用于以下业务场景：
     * 1. JWT 身份认证后查询对应的用户记录。
     * 2. 检查账户是否存在及是否已被禁用。
     * 3. 获取当前已认证用户的个人信息。
     *
     * id 是 sys_user 表的主键，
     * 数据库可以通过主键索引高效定位用户记录。
     *
     * 注意：
     * 本方法只负责查询数据，不负责判断调用者
     * 是否具有访问该用户信息的权限。
     *
     * 查询结果包含密码哈希等内部数据，
     * 不允许将返回的 SysUser 对象直接作为 API 响应。
     *
     * @param id 用户主键 ID
     * @return 对应的用户实体；用户不存在时返回 null
     */
    @Select("""
            SELECT
                id,
                username,
                password_hash,
                token_version,
                role,
                status,
                create_time,
                update_time
            FROM sys_user
            WHERE id = #{id}
            """)
    SysUser findById(
            @Param("id") Long id
    );

    @Update("""
            UPDATE sys_user
            SET password_hash = #{hash}, token_version = token_version + 1
            WHERE id = #{id} AND token_version = #{version} AND status = 'ACTIVE'
            """)
    int changePassword(@Param("id") long id, @Param("version") int version, @Param("hash") String hash);
}
