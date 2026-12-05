# TradeSim 变更记录

## v0.1.0

### 用户模块

- 新增四条接口，包括注册 `POST /api/v1/users`、登录 `POST /api/v1/auth/login`、查询当前用户 `GET /api/v1/users/me` 和退出 `POST /api/v1/auth/logout`。
- 注册校验输入与用户名唯一性，并使用 BCrypt 保存密码哈希。
- 登录使用服务端内存中的 Servlet HttpSession。会话只保存用户 ID，空闲超时 30 分钟，仅通过 `JSESSIONID` Cookie 跟踪。登录成功创建会话或轮换会话 ID。
- 查询当前用户时校验账户状态，用户停用或删除时使原会话失效。退出销毁会话并清理 Cookie，支持匿名和重复退出。
- 统一 API 响应，按契约处理凭据、权限、参数及数据库故障。

### 本地验收

- 业务验收基线为 `ef4551f18307adc01f21faae3007579ccf55493e`。
- 四条接口通过 Apifox 联调。84 项自动化测试通过，失败、异常和跳过均为 0。
- Maven 打包成功，测试用户残留 0 条。

### 后续路线

- v0.2.0 建设基础前端并与 v0.1.0 用户接口联调，继续复用 Cookie Session。[ADR-002](docs/decisions/ADR-002-business-first-development.md) 记录新版业务路线及按需引入 JWT、Redis 等技术的决策。
- 公开部署前的安全工作见 [README](README.md#十一公开部署前的安全待办)。
