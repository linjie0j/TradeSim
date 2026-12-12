# ADR-003 JWT Cookie 身份认证

状态为 v0.6.0 已实现。历史设计见 [ADR-001](ADR-001-session-authentication-v0.1.0.md)。

## 签发与校验

Auth0 `com.auth0:java-jwt:4.6.2` 使用 HS256 签名和验签。BCrypt 完成登录验证后，签发仅含 `sub`、`jti`、`iat`、`exp`、`iss`、`aud` 的 JWT。 `sub` 为正整数用户 ID 的十进制字符串，`jti` 为随机 UUID。有效期默认 30 分钟，自签发起固定计算。每次访问都使用原 `exp`，到期重新登录。

`CsrfOriginFilter` 先检查写请求。随后 `JwtAuthenticationFilter` 提取唯一认证 Cookie，验证 JWT 的签名、算法、必要 Claims、签发方、受众和时间。注册与登录是公开 POST。退出 POST 允许匿名，由控制器验证并撤销提交的 JWT。`OPTIONS` 交回 Web 层。Filter 检查 MySQL 撤销记录，再复用 `UserService.getCurrentUser` 查询账户。用户身份保存在请求属性中。Controller 通过 `RequestAuthHelper` 读取它，Filter 在结束时移除属性。Filter 鉴权错误通过 MVC 异常解析器输出统一 Result。

已经停用的用户收到 403。停用或删除账户提交的有效 JWT 同时被记入撤销表，这些 JWT 在重新启用后也会被拒绝。某个 JWT 在停用期间从未提交时，重新启用后仍按签名、固定有效期和当前状态判断。当前模型按请求检查账户状态，停用动作本身发生在现有用户状态管理流程。

## Cookie 与撤销

`TRADESIM_ACCESS_TOKEN` 为 host-only Cookie，使用 `HttpOnly`、`SameSite=Lax`、API 路径 `/api/v1` 和与 JWT 过期对应的 `Max-Age`。默认启用 `Secure`。前端保留 Axios 凭证模式，用当前用户 API 查询身份，凭据由浏览器管理。同站 HTTPS 代理将 UI 与 API 放在同一站点。Cookie 会由浏览器自动附带，所以所有写请求仍须通过 Origin 校验。

退出将 `jti`、到期时间和首次撤销时间写入 MySQL，提交成功后清除 Cookie。并发与重复退出由主键和幂等写入保护。库故障按公共 Result 返回，客户端可以保留当前 Cookie 并重试。撤销在应用重启后继续有效。已经通过认证并开始执行的请求可能继续完成。

受保护请求依赖账户状态和撤销状态查询，两个服务端状态均由 MySQL 提供。以相同密钥和配置重启后，仍在有效期内且未被撤销的 JWT 可以继续认证。更换密钥将使原签发 JWT 重新认证。

## 运行环境配置

| 配置 | 约定 |
| --- | --- |
| `TRADESIM_JWT_SECRET` | 必填，使用密码学安全随机数生成器生成至少 32 字节，再用标准 Base64 编码。缺失、编码无效、长度不足或明显重复的密钥会阻止启动。 |
| `TRADESIM_JWT_TTL` | 默认 `30m`，支持正整数秒的 Spring Duration，例如 `15m`。 |
| `TRADESIM_JWT_ISSUER` | 默认 `TradeSim`。 |
| `TRADESIM_JWT_AUDIENCE` | 默认 `TradeSim-Web`。 |
| `TRADESIM_CSRF_TRUSTED_ORIGINS` | 默认 `http://localhost:5173`。正式部署填写浏览器访问的完整 HTTPS Origin，多个用逗号分隔。 |
| Spring `local` profile | 本地回环 HTTP 开发显式启用。默认 profile 的认证 Cookie 为 Secure。 |

PowerShell 可以将随机密钥直接写入当前进程环境变量。

```powershell
$secretBytes = [byte[]]::new(32)
[Security.Cryptography.RandomNumberGenerator]::Fill($secretBytes)
$env:TRADESIM_JWT_SECRET = [Convert]::ToBase64String($secretBytes)
Remove-Variable secretBytes
```

部署通过环境变量或部署密钥管理注入。多实例使用相同密钥、签发方和受众，应用及数据库保持时钟同步。切换前按 [数据库迁移说明](../database/v0.6.0-jwt-revocation-migration.md) 部署撤销表。
