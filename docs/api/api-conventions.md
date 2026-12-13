# TradeSim RESTful API 接口设计规范

- 文档版本为 1.7，覆盖截至 v0.7.0 的用户、证券账户、模拟资金、证券行情和自选接口。
- API 主版本：v1
- 更新日期为 2026-12-12
- 适用范围：TradeSim 后端 JSON API；未来模块按版本逐步落实。

> [ADR-001](../decisions/ADR-001-session-authentication-v0.1.0.md) 确定 v0.1.0 的 Session 认证。[ADR-002](../decisions/ADR-002-business-first-development.md) 更新后续版本路线。已验收接口见 [v0.6.0 用户模块](v0.6.0-user-api.md)、[v0.3.0 模拟证券账户](v0.3.0-account-api.md)及 [v0.4.0 模拟资金](v0.4.0-fund-api.md)。

## 1. 基础约定

| 项目 | 规范 |
|---|---|
| 架构 | Spring Boot 单体、前后端分离 |
| 数据交换 | JSON、UTF-8 |
| API 前缀 | `/api/v1` |
| 本地示例 | `http://localhost:8080`（端口以实际配置为准） |
| 线上 | HTTPS；不公开数据库或缓存端口 |
| URL | 英文小写、复数资源名、多词以 `-` 分隔 |
| JSON 字段 | lowerCamelCase |
| 请求与响应 | DTO/VO 与持久化实体分离；不直接暴露敏感字段 |
| 响应 | 复用 `com.tradesim.pojo.Result` |
| 接口文档 | Markdown + OpenAPI + Apifox |

项目版本和 API 版本 `/api/v1` 独立。新增兼容接口/可选字段无需增加 API 主版本；删除字段、改变类型、语义或错误码等破坏兼容的变更需评估 `/api/v2`，记录迁移说明。文档随代码一起维护。

## 2. URL 与 HTTP 方法

下表包含现有用户、模拟证券账户、模拟资金接口及其他模块的设计示例。

| 方法 | URL 示例 | 语义 |
|---|---|---|
| GET | `/api/v1/orders` | 查询集合 |
| GET | `/api/v1/orders/{orderId}` | 查询单个资源 |
| POST | `/api/v1/users` | 创建用户（注册） |
| PUT | `/api/v1/watchlist/me/items/{securityId}` | 加入本人自选 |
| PATCH | `/api/v1/users/me/password` | 修改登录密码 |
| DELETE | `/api/v1/watchlist/me/items/{securityId}` | 移除本人自选 |
| POST | `/api/v1/auth/login` | 登录并签发 JWT Cookie |
| POST | `/api/v1/auth/logout` | 撤销当前 JWT，幂等成功 |
| POST | `/api/v1/accounts` | 申请模拟证券账户 |
| GET | `/api/v1/accounts/me` | 查询本人账户 |
| PATCH | `/api/v1/accounts/me` | 修改本人账户名称，相同名称幂等成功 |
| POST | `/api/v1/accounts/me/close` | 销户，重复申请幂等成功 |
| POST | `/api/v1/funds/me/initialize` | 初始化本人模拟资金，符合条件时重复申请幂等成功 |
| GET | `/api/v1/funds/me` | 查询本人资金余额 |
| POST | `/api/v1/funds/me/deposits` | 转入本人模拟资金 |
| POST | `/api/v1/funds/me/withdrawals` | 转出本人模拟资金 |
| GET | `/api/v1/funds/me/flows` | 分页查询本人资金流水 |
| GET | `/api/v1/securities` | 分页查询普通证券 |
| GET | `/api/v1/securities/{securityId}` | 查询证券详情 |
| GET | `/api/v1/securities/{securityId}/daily-bars/latest` | 查询证券最新日线 |
| GET | `/api/v1/securities/{securityId}/daily-bars` | 查询证券历史日线 |
| POST | `/api/v1/orders/{orderId}/cancel` | 撤销委托，保留历史记录 |

GET 不改变业务状态，不传 JSON 请求体。GET、PUT、DELETE 具有幂等语义；POST、PATCH 不默认保证幂等。重复 DELETE 可返回不同状态码，但目标资源最终均不存在。金融业务不得通过通用 DELETE 删除订单、成交或资金流水来表达撤单、冲正等业务动作。

路径参数定位资源；查询参数用于过滤、排序、分页；JSON 请求体用于提交字段；JWT 认证凭证通过 Cookie 请求头传递。示例：`GET /api/v1/orders?page=1&pageSize=20&status=PENDING`。

## 3. HTTP 状态码与 Result

HTTP 状态表达协议层面的处理结果，`Result.code` 表达应用层结果。不得把所有业务错误都伪装为 HTTP 200。Spring MVC 可用 `ResponseEntity<Result>` 或等价方式分别设置状态与响应体；全局异常处理与认证过滤链的错误响应保持一致。

| HTTP | 使用情形 |
|---|---|
| 200 OK | 查询、登录、修改或有响应体的业务操作成功 |
| 201 Created | 创建用户、账户、委托等资源成功；如有可访问的资源 URI，可返回 Location |
| 204 No Content | 无响应体成功；不能同时返回 Result；初期优先 200 + Result |
| 400 Bad Request | JSON 无法解析、缺少字段、参数格式或值非法、业务输入不合法 |
| 401 Unauthorized | 登录凭据错误、缺少/无效/过期认证凭证 |
| 403 Forbidden | 账户停用、权限不足或写请求未通过 Origin 校验 |
| 404 Not Found | 资源不存在；必要时也用于隐藏越权访问的资源是否存在 |
| 405 Method Not Allowed | 路径存在但 HTTP 方法不支持 |
| 409 Conflict | 用户名重复、账户重复创建、状态冲突、幂等键冲突、余额或可卖数量不足 |
| 415 Unsupported Media Type | 请求体媒体类型不受支持 |
| 429 Too Many Requests | 请求频率受限，适用时返回 Retry-After |
| 500 Internal Server Error | 未预期服务器异常 |
| 503 Service Unavailable | 服务暂不可用；适用时返回 Retry-After |

业务 HTTP 401 使用应用自定义 `WWW-Authenticate: Cookie realm="TradeSim"`。401 表示登录凭据错误或没有有效身份，403 表示账户停用、权限不足或 Origin 校验失败。网关或反向代理的错误可能缺少 Result 结构。

### 3.1 统一 JSON 响应（统一形态）

成功（HTTP 200）：

```json
{"code":0,"message":"success","data":{"id":"1001","username":"<DEMO_USERNAME>"}}
```

失败（HTTP 409，示例业务码）：

```json
{"code":1003,"message":"用户名已存在","data":null}
```

不需要业务数据的成功请求使用 `data: null`；空集合为 `[]`。保持三个字段稳定。`message` 为人可读提示，不作为客户端业务分支的判断依据；不返回 SQL、异常堆栈、密码哈希等内部数据。HTTP 成功时 code=0；HTTP 失败时 code 为非零。保留 null 字段。复用现有 Result 工厂方法，不修改 Java 源码。

### 3.2 业务错误码

| code | HTTP | 含义 |
|---|---|---|
| 0 | 2xx | success |
| 1001 | 400 | 参数校验失败 |
| 1002 | 400 | JSON 格式错误 |
| 1003 | 409 | 用户名已存在 |
| 1004 | 401 | 用户名或密码错误 |
| 1005 | 403 | 用户已停用 |
| 1006 | 401 | 未提供登录凭证（JWT Cookie 缺失或为空） |
| 1007 | 401 | 登录凭证无效或过期（JWT 无效、过期、已撤销或用户不存在） |
| 1008 | 403 | 权限不足（包括写请求未通过 Origin 校验） |
| 1009 | 404 | 资源不存在 |
| 1010 | 405 | 请求方法不支持 |
| 1011 | 415 | 请求媒体类型不支持 |
| 1012 | 429 | 请求过于频繁（后续限流） |
| 1013 | 400 | 当前密码不正确 |
| 1098 | 503 | 服务暂不可用 |
| 1099 | 500 | 系统内部错误 |
| 2001 | 409 | 模拟证券账户已存在 |
| 2002 | 404 | 模拟证券账户不存在 |
| 2003 | 409 | 模拟证券账户已销户 |
| 2004 | 409 | 资金账户尚未初始化 |
| 2005 | 409 | 可用资金不足 |
| 2006 | 409 | 幂等请求内容不一致 |
| 2007 | 409 | 账户存在资金，无法销户 |
| 2008 | 409 | 资金余额超过上限 |
| 3001 | 400 | 证券 ID 无效 |
| 3002 | 404 | 证券不存在 |
| 3003 | 404 | 证券日线不存在 |
| 3004 | 400 | 行情日期格式无效 |
| 3005 | 400 | 开始日期不能晚于结束日期 |
| 3006 | 400 | 证券分页参数无效 |
| 3007 | 400 | 行情查询范围不能超过 366 个自然日 |
| 3008 | 400 | 证券筛选参数无效 |
| 3009 | 409 | 该证券当前不可加入自选 |
| 4001 | 409 | 非交易日 |
| 4002 | 409 | 当前不在委托时段 |
| 4003 | 409 | 交易日历缺失 |
| 4004 | 409 | 证券不符合委托条件 |
| 4005 | 400 | 委托价格无效 |
| 4006 | 400 | 委托数量无效 |
| 4007 | 404 | 委托不存在 |
| 4008 | 409 | 委托状态冲突 |
| 4009 | 409 | 委托幂等请求内容不一致 |
| 4010 | 409 | 存在待处理委托，无法销户 |
| 4011 | 400 | 委托冻结金额超过上限 |
| 4012 | 409 | 当前证券账户与提交时不一致 |

保留现有枚举名称、编号和 message；TOKEN_MISSING 和 TOKEN_INVALID 分别表达缺失和无效的 JWT Cookie。2001–2008 由已验收的账户及资金接口使用。后续模块按号段分配：2000–2999 账户与资金；3000–3999 证券与行情；4000–4999 委托与成交；5000–5999 持仓与资产；6000–6999 清算对账；7000–7999 风控；8000–8999 运营管理。公共错误复用已有 code，不按模块重复定义。

## 4. 请求参数与数据类型

有 JSON 请求体的接口使用 `Content-Type: application/json`，可发送 `Accept: application/json`。字段小驼峰，例如 `username`、`createTime`、`availableBalance`；枚举建议大写下划线，例如 `ACTIVE`、`PENDING`、`PARTIALLY_FILLED`，具体枚举由版本接口文档定义。布尔用 JSON true/false，数量用整数，ID 对外建议统一为字符串（避免 JavaScript 长整数精度丢失），后端可用 Long 持久化。日期 `YYYY-MM-DD`，时间采用带时区的 ISO 8601，例如 `2026-12-01T09:00:00+08:00`；内部时间以 UTC 或明确统一的数据库时区处理，不能隐式依赖机器默认时区。

### 4.1 金融精度

- 精确小数使用 Java `BigDecimal`、MySQL `DECIMAL` 和 JSON 十进制字符串，避免二进制浮点误差。
- 模拟人民币资金金额统一使用恰好两位小数的字符串，如 `"0.00"` 和 `"1000000.00"`，不使用科学计数法。证券价格、费率等精度由对应接口另行定义。记账时按业务规则处理精度，禁止依赖展示时舍入。
- 数量使用整数；交易单位和数量上下限由证券规则约束；金额/价格的非负或正值约束按业务语义设定。
- 数据库资金流水必须可核对；金额不可使用 float/double 进行核心记账。

### 4.2 校验边界

Controller/DTO：非空、长度、正则、取值范围、JSON 格式；Service：用户名唯一、账户归属、余额、持仓、订单状态；数据库：唯一索引、非空约束、事务与必要的并发控制。不能只依赖前端验证，也不能用先查询后插入替代数据库唯一约束。

v0.1.0 约定：username 去除首尾空白、4–20 位英文字母数字下划线，统一转 ASCII 小写后存储且唯一；注册密码 8–64 Unicode 码点且含 ASCII 字母与数字，不自动 trim，UTF-8 最多 72 字节，不允许 NUL。采用 BCrypt，禁止静默截断；登录仅检查必要字段和安全输入长度，不重新执行注册强度规则。confirmPassword 仅前端校验，不持久化、不作为正式注册请求字段。详细规则见版本接口文档。

F003、F004 专用 JSON 校验将未知字段、类型不符、字段值为显式 `null`、重复字段和尾随 JSON 值归为 `400/1002`。金额文本格式、取值范围、必填项和空请求体归为 `400/1001`。用户和证券账户接口沿用各自的 JSON 错误规则。详见 [资金请求格式](v0.4.0-fund-api.md#f003-与-f004-的请求格式)。

## 5. 认证与授权

### 5.1 JWT Cookie

`POST /api/v1/auth/login` 通过 BCrypt 校验后签发 30 分钟固定有效期 JWT。登录成功响应的 `data` 为 `null`，凭证由浏览器或 HTTP 客户端 Cookie Jar 保存。以下示例为 HTTPS 部署。

```http
Set-Cookie: TRADESIM_ACCESS_TOKEN=<jwt>; Path=/api/v1; Max-Age=1800; Secure; HttpOnly; SameSite=Lax
```

所有受保护接口均校验签名、Claims、MySQL 撤销状态和实时账户状态。v0.7.0 要求整数 `ver` 与用户当前 `token_version` 一致，缺失或不符返回 401/1007。改密成功后此前所有令牌失效。身份从已验证的 `sub` 得到。身份字段使用十进制字符串承载用户 ID。请求通过 Cookie 传输凭证，原 `JSESSIONID` 在 v0.6.0 作为未知 Cookie 处理。

退出接口接收可选 JWT。有效 JWT 先持久化撤销，再通过同属性、`Max-Age=0` 的 Cookie 清除。缺失、过期或无效的单个 Cookie 返回幂等成功。密码、哈希、JWT 和密钥禁止进入业务日志、URL 和 JSON 响应。[用户 API](v0.6.0-user-api.md)

### 5.2 写请求 Origin 校验

自 v0.3.0 起对 `/api/v1/**` 的非安全方法统一进行 CSRF Origin 校验，覆盖注册、登录、退出、模拟证券账户写操作、资金接口 F001、F003、F004、改密和自选写入。GET、HEAD、OPTIONS、TRACE 保持原有处理。请求必须携带且仅携带一个与服务端白名单精确匹配的 `Origin`。缺失、`null`、重复、合并值、异常格式及未列出的来源统一返回 HTTP 403、业务码 1008、消息「权限不足」、`data: null` 和 `Cache-Control: no-store`。拒绝发生在 JWT 验证、请求体验证和业务执行前。

`tradesim.csrf.trusted-origins` 默认是 `http://localhost:5173`。通过 `TRADESIM_CSRF_TRUSTED_ORIGINS` 设置逗号分隔的完整 HTTP(S) Origin（协议、主机及可选端口，不含路径、尾斜杠或通配符）。匹配区分协议、主机和端口，也不读取请求 Host 或转发头作为白名单来源。此配置不开放 CORS。

浏览器通过同源前端及代理访问 API，由浏览器生成 Origin，代理原样转发。Apifox、Python 和 Java 等非浏览器客户端的写请求应显式发送可信 Origin。本地默认请求头为 `Origin: http://localhost:5173`，直接调用后端时也使用配置的可信来源。

## 6. 分页、过滤、排序

分页响应在 `data` 中返回 `total`、`page`、`pageSize`、`records`。`total` 表示匹配记录总数，`records` 始终为数组，越界页返回空数组及原页码。F005 按流水 ID 倒序，参数默认值、范围、校验及请求内快照见 [资金流水分页](v0.4.0-fund-api.md#f005-分页查询本人资金流水)。

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "page": 1,
    "pageSize": 20,
    "total": 2,
    "records": [
      {"id": "1001", "status": "PENDING"},
      {"id": "1002", "status": "FILLED"}
    ]
  }
}
```

实际支持的过滤和排序字段由各接口定义。排序必须稳定，SQL 仅接受服务端允许的排序字段。

## 7. 幂等性、并发与审计

资金写接口应定义重试作用域及业务结果，并在并发重试下保证同一业务意图只生效一次。资金余额和相应流水在同一事务中提交。F001 按本人证券账户实现一次性初始化，无需客户端幂等键。符合条件的重复请求保留原余额、时间戳及流水。

已要求幂等头的写接口使用 `Idempotency-Key`。同一业务意图的重试使用同一键，不同业务意图使用不同键。F003、F004 要求单一小写 UUID 文本值，在本人账户及操作类型内按键查找原成功流水。失败请求不留下成功记录，业务条件满足后可原键重试。其他接口的键作用域、保留期限及处理中响应由各自契约定义。详见 [资金幂等及历史重放](v0.4.0-fund-api.md#f003-与-f004-的幂等及历史重放)。

交易及资金记录不可无痕删除或修改。日志可记录 requestId、操作人、业务编号、操作时间、结果，但不可记录密码、完整 JWT 或签名密钥；不要求现在增加追踪字段到 Result，可在后续通过响应头及日志关联。

## 8. 已实现模块

### v0.6.0 用户模块

以下接口的完整契约见 [用户 API](v0.6.0-user-api.md)：

| 方法 | 路径 | 认证 | 功能 |
|---|---|---|---|
| POST | `/api/v1/users` | 否 | 创建平台用户（注册），201 |
| POST | `/api/v1/auth/login` | 否 | 登录，200 |
| GET | `/api/v1/users/me` | JWT Cookie | 查询当前用户，200 |
| POST | `/api/v1/auth/logout` | 可选 JWT | 退出，200（幂等） |

注册不创建证券账户，不发放模拟资金；默认角色和状态由后端设置；用户资料响应只包含允许展示的字段。不提供用户管理 CRUD、分页、资金交易等尚未开放的接口。

### v0.3.0 模拟证券账户

A001–A004 均使用 JWT Cookie 和 `Cache-Control: no-store`。改名与销户成功统一返回 HTTP 200 和 `{"code":0,"message":"success","data":null}`，销户请求体为空。账户名称的长度按 Java `strip()` 后的 UTF-16 代码单元计算。已销户记录可查，重复销户幂等，禁止改名和重新开户。详见 [账户 API](v0.3.0-account-api.md)。

### v0.4.0 模拟资金

F001–F005 均要求 JWT Cookie，响应带 `Cache-Control: no-store`。F001、F003、F004 要求可信 Origin。F002 和 F005 支持查询已销户账户的资金历史。详见 [资金 API](v0.4.0-fund-api.md)。

### v0.8.0 模拟买入委托及资金冻结

O001–O005 提供限价买入预估、提交、本人分页、详情和撤单。F003–F005 继续提供普通资金业务，同时返回委托关联 ID 与冻结前后快照。[委托 API](v0.8.0-order-api.md) · [资金 API 增量](v0.8.0-fund-api.md) · [OpenAPI](v0.8.0-order-api.openapi.json)

O002 要求 `X-Expected-Account-Id` 断言请求发起时本人证券账户。服务器仍仅从已认证用户确定账户归属，不以此请求头定位账户。身份变化返回 409/4012。委托仅模拟冻结、撤单及到期解冻，不成交或实际扣费。数据库收尾迁移完成且严格模式有效前，新订单提交返回 503/1098。

### v0.5.0 证券信息与行情

已提供 S001–S004 只读接口，覆盖普通证券列表、证券详情、最新日线及有界历史日线。四个接口使用 JWT Cookie 认证。[证券与行情查询 API](v0.5.0-security-market-api.md)及[市场数据开发进度](../product/v0.5.0-market-data-development.md)

### v0.7.0 用户安全与自选证券

U005 使用 PATCH 修改本人密码，W001–W004 提供分页查询、状态查询、幂等加入和移除。统一使用 JWT Cookie，写入要求可信 Origin。[接口契约](v0.7.0-user-watchlist-api.md) · [OpenAPI](v0.7.0-user-watchlist-api.openapi.json)

## 9. 文档与验收规范

每个接口文档包含：名称、版本、方法及路径、是否认证、请求头、路径/查询/请求体字段（类型、必填、约束、示例）、成功 HTTP 与 JSON、失败 HTTP 与业务码、业务规则和测试用例。Apifox 使用统一 baseUrl、Cookie 管理与 Result 响应模型；关闭旧 Bearer 鉴权和 accessToken 脚本。检查登录 Set-Cookie、后续请求 Cookie、登出清除及旧会话重放失败；区分缺失和无效 Cookie，检查 HTTP、业务码和响应模型。不得保存真实会话标识到共享变量或 Git。

新增接口在对应版本的接口文档详细定义，不提前编写未来版本全部接口。实际实现与文档不一致时，先确认业务契约，再同步更新二者。

## 10. 参考资料

- RFC 9110: HTTP Semantics — https://www.rfc-editor.org/rfc/rfc9110.html
- RFC 6750: Bearer Token Usage — https://www.rfc-editor.org/rfc/rfc6750.html （供未来评估 Bearer 认证时参考）
- OWASP REST Security Cheat Sheet — https://cheatsheetseries.owasp.org/cheatsheets/REST_Security_Cheat_Sheet.html
- 项目总体设计指导书、`docs/product/01-system-architecture.md` 与 `docs/product/03-user-prototype-v0.1.0.html`。
