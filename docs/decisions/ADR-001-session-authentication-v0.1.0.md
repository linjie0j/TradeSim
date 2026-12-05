> 后续决策：[ADR-002](ADR-002-business-first-development.md) 调整了 JWT 的引入时机及后续版本路线。
> 本文关于 v0.1.0 Session 认证的决策仍然有效，
> 但 JWT 不再固定安排于 v0.2.0。

# ADR-001：v0.1.0 采用 Session 身份认证，JWT 延后至 v0.2.0

- **决策编号：** ADR-001
- **决策日期：** 2026-12-02
- **决策状态：** Accepted（已确认）
- **适用项目：** TradeSim
- **影响版本：** v0.1.0、v0.2.0

---

## 1. 背景与问题

TradeSim v0.1.0 已经完成用户注册、BCrypt 密码哈希、统一响应、业务异常、全局异常处理、Jackson 严格反序列化及 Bean Validation 参数校验。

接下来需要完成用户登录、身份认证、当前用户信息查询及退出登录。

原始设计计划在 v0.1.0 引入 JWT（JSON Web Token），采用 HS256 签名算法，默认有效期 7200 秒。

但目前项目开发者尚未系统学习 JWT 及相关身份认证机制。如果在第一个版本中同时引入 JWT、Token 解析、签名验证及认证拦截机制，会增加不必要的学习和开发负担。

项目采用循序渐进的开发原则，应优先使用当前已经学习过的 JavaWeb 技术完成第一个完整业务闭环。

## 2. 最终决策

**v0.1.0 使用基于 Servlet HttpSession 的服务端会话机制，不引入 JWT。**

JWT 及 JWT 身份认证升级延后至 v0.2.0。

### 2.1 v0.1.0 接口范围

| 编号 | 方法 | 路径 | 功能 |
|---|---|---|---|
| U001 | POST | /api/v1/users | 用户注册 |
| U002 | POST | /api/v1/auth/login | 用户登录 |
| U003 | GET | /api/v1/users/me | 获取当前用户信息 |
| U004 | POST | /api/v1/auth/logout | 用户退出登录 |

### 2.2 Session 技术方案

- 使用 Spring Boot 默认 Servlet Session 机制。
- 通过 HttpSession 管理用户登录状态。
- 使用 JSESSIONID Cookie 作为客户端会话标识。
- Session 暂时保存在应用服务器内存中。
- Session 中只保存必要的当前用户 ID。
- 登录成功后确保 Session ID 更新，防止 Session Fixation。
- 受保护请求从服务端 Session 获取用户身份，不信任客户端提交的 userId。
- 受保护请求需要检查用户当前状态。
- 退出登录时销毁服务端 Session，并清理客户端会话 Cookie。
- 登录、退出及用户信息响应遵循 Cache-Control: no-store。

Cookie 的 HttpOnly、Secure、SameSite 等属性在接口与实现设计阶段确定。正式 HTTPS 环境必须启用 Secure。

Session 空闲超时时间在实现阶段结合项目实际情况确定，不提前固定数值。

### 2.3 明确暂缓的技术

v0.1.0 不引入：

- JWT。
- Refresh Token。
- Redis Token 黑名单。
- Spring Security。
- Redis Session 共享。
- 复杂 RBAC 权限体系。
- 分布式认证架构。

## 3. 决策原因

1. Session 属于 JavaWeb 基础技术，能够巩固 Cookie、Session、HttpSession 等知识。
2. 当前项目采用单体架构，单服务器 Session 足以满足 v0.1.0 需求。
3. Session 能够完整支持用户登录、身份识别、当前用户查询和退出登录。
4. 不需要额外引入 JWT 依赖及 Token 管理逻辑。
5. 将 JWT 独立安排到后续版本，有利于对比有状态与无状态认证机制。

本决策并不意味着 JWT 不适合 TradeSim，而是调整其学习和引入时机。

## 4. v0.1.0 验收范围

v0.1.0 用户模块需要完成：

- 用户注册。
- BCrypt 密码哈希。
- 用户登录及密码验证。
- HttpSession 会话创建与管理。
- 当前用户信息查询。
- 用户退出登录。
- 用户状态检查。
- Session 失效及过期处理。
- Apifox 接口验收。
- JUnit 自动化测试。

登录接口成功后通过 Set-Cookie 返回会话标识，不再通过 JSON 返回 JWT。

退出接口负责销毁服务端 Session，而不仅仅依靠客户端删除 Cookie。

退出接口的幂等性、无有效 Session 时的响应行为及具体 HTTP 响应契约，以后续 API 文档为准。

## 5. 安全与实现边界

- 密码仍然使用 BCrypt，不保存明文。
- Session 中不保存密码及密码哈希。
- 不允许通过请求参数切换当前用户身份。
- 登录成功后更新 Session ID。
- 用户被禁用后，不允许继续访问受保护接口。
- 不在日志中记录 JSESSIONID 或其他敏感认证信息。
- 登录、退出和用户信息响应设置 Cache-Control: no-store。
- 评估 Cookie 自动携带产生的 CSRF 风险；后续引入已认证的业务写操作前必须确定相应防护方案。
- 跨 Origin 前后端联调时，再配置严格的 CORS 凭证策略。
- 当前暂不实现 Redis Session 共享。

由于 Session 暂时保存在服务器内存中，应用重启后原有登录状态会失效。这是当前单体学习项目可以接受的限制。

## 6. v0.2.0 JWT 升级计划

v0.2.0 将学习并实现 JWT 身份认证升级。

初步技术方案：

| 项目 | 方案 |
|---|---|
| 签名算法 | HS256 |
| Token 有效期 | 7200 秒 |
| Token 类型 | Bearer |
| Refresh Token | 暂不实现 |
| Redis Token 黑名单 | 暂不实现 |
| 密钥 | 外部环境变量 |
| 身份识别 | 验证 Token 后获取可信用户 ID |

v0.2.0 需要完成：

1. 学习 JWT 的 Header、Payload、Signature。
2. 理解 HS256 签名和验证。
3. 实现 Token 生成与解析。
4. 实现签名及过期时间验证。
5. 将当前 Session 认证机制迁移至 JWT。
6. 调整 API 认证契约。
7. 完成 JWT 相关自动化测试。

是否引入 Spring Security，届时根据实际学习进度和业务需要另行评估，不作为 JWT 升级的强制依赖。

## 7. 调整后的版本路线

| 版本 | 主要目标 |
|---|---|
| v0.1.0 | 用户基础模块：注册、登录、Session、当前用户、退出 |
| v0.2.0 | JWT 学习与身份认证升级 |
| v0.3.0 | 模拟证券账户模块 |
| v0.4.0 | 资金管理、事务与并发 |
| v0.5.0 | 证券基础信息与行情 |
| v0.6.0 | Redis 行情缓存 |
| v0.7.0 | 证券委托、撤单 |
| v0.8.0 | 模拟成交、持仓与交易闭环 |
| v0.9.0 | 清算对账、投资分析与风控 |
| v1.0.0 | 完整项目测试、部署及发布 |

独立撮合引擎继续保留为项目长期目标，具体版本归属在相关业务设计阶段确定。

## 8. 受影响的文档

本决策需要同步更新：

- README.md
- docs/product/01-system-architecture.md
- docs/api/api-conventions.md
- docs/api/v0.1.0-user-api.md
- docs/api/v0.1.0-user-api.openapi.json
- docs/product/03-user-prototype-v0.1.0.html

Apifox 项目需要同步移除 Bearer JWT 配置，改为 Cookie Session 测试。

数据库设计、sys_user 表结构、sql/schema.sql、Result 及已完成的公共基础组件不需要修改。

## 9. 决策结论

TradeSim v0.1.0 正式采用 Session 身份认证。

JWT 不再属于 v0.1.0 的开发范围，调整至 v0.2.0。

本次决策优先考虑学习路径、开发效率和业务完整性，不以增加技术栈数量作为项目质量标准。

后续开发必须遵循本决策，除非经过明确讨论并形成新的架构决策记录。