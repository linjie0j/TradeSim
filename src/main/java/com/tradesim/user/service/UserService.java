package com.tradesim.user.service;

import com.tradesim.user.dto.RegisterRequest;
import com.tradesim.user.dto.LoginRequest;
import com.tradesim.user.vo.UserInfoVO;
/**
 * 用户业务服务接口。
 *
 * 用于定义 TradeSim 用户模块对外提供的业务能力，
 * 是 Controller 控制层与用户业务实现层之间的调用契约。
 *
 * 本接口只负责声明业务方法，不负责具体业务逻辑实现。
 * 具体实现由 UserServiceImpl 类负责。
 *
 * TradeSim v0.1.0 用户模块计划提供以下业务能力：
 * 1. 用户注册。
 * 2. 用户登录。
 * 3. 当前用户信息查询。
 *
 * 当前开发阶段仅实现用户注册业务，
 * 登录及用户信息查询方法将在对应阶段逐步补充。
 */
public interface UserService {

    /**
     * 注册新用户。
     *
     * 对应接口：POST /api/v1/users
     *
     * 用户注册业务需要完成以下处理：
     *
     * 1. 检查注册请求及请求参数是否合法。
     * 2. 对用户名进行规范化处理。
     * 3. 校验用户名及密码是否符合接口契约。
     * 4. 检查用户名是否已经被注册。
     * 5. 使用 BCrypt 对原始密码进行哈希处理。
     * 6. 构建 SysUser 用户实体对象。
     * 7. 将用户角色设置为 USER。
     * 8. 将用户账户状态设置为 ACTIVE。
     * 9. 调用 UserMapper 将用户信息保存至数据库。
     * 10. 处理数据库用户名唯一约束冲突。
     *
     * 安全及业务约束：
     *
     * 1. 不允许保存或记录用户原始密码。
     * 2. 不允许客户端指定用户 ID、角色及账户状态。
     * 3. 用户 ID、创建时间和更新时间由数据库生成或维护。
     * 4. 数据库唯一约束是防止并发重复注册的最终保障。
     * 5. 注册成功后不自动登录，不签发 JWT。
     * 6. 注册成功后不自动创建证券账户或发放模拟资金。
     *
     * 返回值说明：
     *
     * 注册成功时方法正常结束，无需返回业务数据。
     * 注册失败时抛出对应异常，由统一异常处理机制
     * 转换为符合 API 契约的 HTTP 响应及业务响应码。
     *
     * @param request 用户注册请求 DTO，包含用户名和原始密码
     */
    void register(RegisterRequest request);

    /**
     * 验证用户登录凭据。
     *
     * 登录成功时返回用户 ID。
     * 登录失败时抛出对应的业务异常。
     *
     * 本方法不负责创建 Session，不操作 HTTP 请求，
     * 不返回密码哈希及完整用户实体。
     *
     * @param request 用户登录请求
     * @return 登录成功的用户 ID
     */
    Long login(LoginRequest request);


    /**
     * 根据已经认证的用户 ID 查询当前用户信息。
     *
     * 查询数据库中的最新用户信息和账户状态，
     * 不依赖 Session 中缓存的角色或状态。
     *
     * 用户不存在或已经停用时抛出对应业务异常。
     *
     * @param userId 服务端认证得到的用户 ID
     * @return 当前用户信息 VO
     */
    UserInfoVO getCurrentUser(Long userId);
}
