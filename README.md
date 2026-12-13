# TradeSim — 证券模拟交易系统

<img src="frontend/public/logo.webp" alt="TradeSim 标志" width="96">

**TradeSim** 是一个基于 Java Spring Boot 开发的证券模拟交易系统，旨在模拟证券交易平台的核心业务流程，包括用户管理、模拟账户、证券行情、买卖委托、成交撮合、资金管理、持仓管理及交易结算等。

项目包含 Vue 3 前端和 Spring Boot 模块化单体后端，业务数据保存在 MySQL。当前实现版本为 **v0.8.0**。本版增加当日限价买入委托、预估、查询、撤单、自动到期和模拟资金冻结解冻。API 主版本仍为 /api/v1。业务开发、隔离测试验收、本机开发库迁移、Java 17 实际运行、MySQL 8.0.46 兼容性验证和真实 Chrome 综合验收均已完成。尚未执行 Git Commit、Push、Tag 或 GitHub Release。

本项目定位为个人 Java 后端工程实践项目，同时作为学习 Java 后端开发、数据库设计、事务管理、并发控制及业务系统架构的长期实践项目。

> **项目声明：** 本项目仅用于证券交易模拟和软件工程学习，不接入真实证券交易系统，不涉及真实资金、真实支付或真实证券交易。

---

## 一、项目介绍

### 1.1 项目目标

TradeSim 希望实现一个具有真实证券交易业务特征的模拟交易平台。

与简单的 CRUD 管理系统不同，本项目重点关注具有一定业务复杂度的场景：

- 用户身份认证与权限管理。
- 模拟证券账户及虚拟资金管理。
- 证券行情数据管理。
- 买入、卖出及撤单业务。
- 交易委托与成交记录管理。
- 持仓数量、成本及可用数量计算。
- 资金冻结、解冻与流水记录。
- 模拟成交与交易结算。
- 交易风控与操作审计。

开发过程中将遵循模块化单体架构，优先保证业务逻辑正确性、数据库一致性和代码可维护性，不在早期引入不必要的微服务复杂度。

### 1.2 核心业务模块

| 模块 | 主要功能 |
|---|---|
| User 用户管理 | 注册、登录、身份认证、个人资料及权限管理 |
| Account 账户管理 | 模拟开户、账户余额、账户状态 |
| Funds 资金管理 | 虚拟资金、资金冻结与解冻、资金流水 |
| Instrument 证券管理 | 证券基础信息、证券状态 |
| Watchlist 自选证券 | 本人自选列表及加入、移除 |
| Market 行情管理 | 实时模拟行情、历史行情 |
| Order 委托管理 | 买入、卖出、撤单、委托状态 |
| Matching 撮合管理 | 模拟成交与撮合处理 |
| Position 持仓管理 | 持仓数量、成本、可卖数量 |
| Settlement 交易结算 | 成交结算、手续费、账务核对 |
| Portfolio 投资分析 | 资产概览、收益统计、投资分析 |
| Risk 风控管理 | 交易前检查、风险规则及风险事件 |
| Admin 系统管理 | 用户管理、业务管理、系统审计 |

---

## 二、技术栈

### 2.1 后端技术

| 技术 | 当前版本 / 选型 | 用途 |
|---|---|---|
| Java | 17 编译目标，JDK 17 实际运行已验证；综合 Chrome 验收使用 JDK 25.0.4.1 | 后端开发语言 |
| Spring Boot | 4.0.10 | 后端应用框架 |
| Spring MVC | Spring Boot WebMVC | RESTful API |
| MyBatis | Spring Boot Starter 4.0.1 | 数据库访问 |
| MySQL | 目标 8.0.x，MySQL 8.0.46 兼容性已验证；综合 Chrome 验收使用 26.10.0 | 开发库 trade_sim，隔离测试库 trade_sim_test |
| Lombok | 项目依赖 | 简化 Java 样板代码 |
| Jackson | Jackson 3 | JSON 序列化与反序列化 |
| Spring Security Crypto | 项目依赖 | BCrypt 密码哈希（不引入 Spring Security 认证框架） |
| Auth0 java-jwt | HS256 JWT | HttpOnly Cookie 认证与 MySQL 撤销 |
| Maven | 项目 Wrapper 使用 Maven 3.10.2 | 项目构建与依赖管理 |
| Python / BaoStock | 3.13.9 / 0.9.4（采集验收） | 证券基础信息、交易日历和日线采集 |

### 2.2 前端技术

| 技术 | 本地验收版本 | 用途 |
|---|---|---|
| Node.js / npm | 22.14.0 / 10.9.2 | 前端运行环境与依赖管理 |
| Vue | 3.5.47 | 页面和组件 |
| Vite | 8.4.1 | 开发服务器、API 代理与构建 |
| Vue Router | 4.6.5 | 路由与访问拦截 |
| Axios | 1.22.0 | HTTP 请求与统一错误处理 |
| Element Plus | 2.14.9 | 表单、弹窗和界面组件 |

### 2.3 测试技术

| 技术 | 用途 |
|---|---|
| JUnit Jupiter | 单元测试与集成测试 |
| Mockito | 模拟依赖对象 |
| Spring Boot Test | Spring 容器及应用集成测试 |
| MockMvc | HTTP 接口及异常处理测试 |

### 2.4 开发工具

| 工具 | 用途 |
|---|---|
| IntelliJ IDEA | Java 开发 |
| DataGrip | 数据库管理 |
| Apifox | API 调试与接口测试 |
| Git | 版本管理 |
| GitHub | 代码托管与项目展示 |

### 2.5 后续计划引入的技术

以下技术不属于当前已经完成的技术实现，将根据业务发展逐步引入：

- Refresh Token、Spring Security 认证框架及复杂 RBAC 按实际认证与权限需求评估。
- Redis 按行情缓存或多实例会话等实际需求评估。
- Nginx：前后端部署及反向代理。
- Docker：应用容器化部署。

---

## 三、系统架构

项目采用前后端分离的模块化单体架构。

### 3.1 后端分层架构

```text
Client
  |
  | HTTP / JSON
  v
Controller
  |
  v
Service
  |
  v
Mapper
  |
  v
MySQL
```

各层职责：

| 层次 | 职责 |
|---|---|
| Controller | 接收 HTTP 请求，处理接口参数及响应 |
| Service | 实现业务逻辑，控制业务流程 |
| Mapper | 执行 SQL，完成数据库访问 |
| Entity | 表示数据库实体 |
| DTO | 接收前端请求数据 |
| VO | 封装返回给前端的数据 |

### 3.2 公共组件

项目采用统一响应和异常处理机制：

- Result：统一 API 响应结构。
- ErrorCode：业务错误码管理。
- BusinessException：自定义业务异常。
- GlobalExceptionHandler：全局异常处理。
- PasswordEncoder：密码哈希处理。
- JacksonConfig：严格 JSON 反序列化。
- Bean Validation：请求参数校验。

统一响应示例：

```json
{
  "code": 0,
  "message": "success",
  "data": null
}
```

错误响应示例：

```json
{
  "code": 1003,
  "message": "用户名已存在",
  "data": null
}
```

### 3.3 身份认证路线

自 v0.6.0 起通过 HS256 签发固定有效期的 JWT，由浏览器保存在 HttpOnly Cookie 中。鉴权逐请求验证 JWT、MySQL 撤销记录、用户状态及令牌版本。改密后旧令牌在所有设备失效，升级前缺少 `ver` 的 JWT 也需重新登录。[令牌版本决策](docs/decisions/ADR-004-token-version-v0.7.0.md) 退出先持久化撤销，再清除 Cookie。[JWT 架构决策](docs/decisions/ADR-003-jwt-authentication-v0.6.0.md)

历史决策见 [ADR-001](docs/decisions/ADR-001-session-authentication-v0.1.0.md) 和 [ADR-002](docs/decisions/ADR-002-business-first-development.md)。

本地开发时，浏览器访问 **http://localhost:5173**，前端通过 Axios 向同源的 `/api/v1` 发起请求，Vite 将 `/api` 转发到 **http://localhost:8080**。浏览器自动处理 HttpOnly JWT Cookie。前端通过查询当前用户恢复内存中的身份状态，并在进入受保护路由或返回标签页时重新验证。

---

## 四、项目目录结构

当前项目核心目录如下：

```text
TradeSim/
├── frontend/                             # Vue 3 前端
├── scripts/market-data/                  # BaoStock 采集器、依赖和 Python 测试
├── src/main/java/com/tradesim/
│   ├── user/                             # 用户与 JWT 认证
│   ├── watchlist/                        # 用户自选证券
│   ├── account/                          # 模拟证券账户
│   ├── fund/                             # 模拟资金
│   └── market/                           # 进程、JSONL、持久层和导入 Service
├── src/main/resources/application.yml    # 数据源和采集进程配置
├── src/test/java/com/tradesim/            # Java 单元与集成测试
├── sql/
│   ├── schema.sql                         # v0.4.0 基础四表
│   ├── v0.7.0-user-watchlist.sql         # 令牌版本及自选
│   ├── v0.8.0-order-fund.sql              # 委托与冻结流水增量
│   └── v0.8.0-order-finalize.sql          # 冻结快照过渡默认值收尾
│   ├── v0.6.0-jwt-revocation.sql          # JWT 撤销记录
│   └── v4.1-market-data.sql               # v0.5.0 市场四表冻结基线
├── docs/                                 # API、产品、数据库、决策、参考和验收
├── CHANGELOG.md
├── pom.xml
├── mvnw
├── mvnw.cmd
└── README.md
```

说明：上述为当前主要代码的目录概览，随着其他业务模块开发，目录结构将持续扩展。

---

## 五、当前开发进度

项目采用分阶段迭代开发，所有功能以实际代码实现和测试结果为准。

### 5.1 已完成

#### 项目基础建设

- [x] Spring Boot 项目初始化
- [x] Maven 依赖配置
- [x] Git 版本管理
- [x] GitHub 仓库建立
- [x] 跨平台 Git 配置
- [x] MySQL 数据库连接
- [x] 数据库密码配置

#### 公共组件

- [x] Result 统一响应封装
- [x] ErrorCode 统一错误码
- [x] BusinessException 业务异常
- [x] GlobalExceptionHandler 全局异常处理
- [x] 公共组件测试
- [x] Jackson 严格 JSON 反序列化
- [x] Bean Validation 参数校验

#### 数据库

- [x] 用户模块数据库需求分析
- [x] sys_user 表结构设计
- [x] 主键及唯一约束
- [x] CHECK 约束
- [x] 索引设计
- [x] 数据库建表 SQL
- [x] 数据库约束测试

#### 用户模块

- [x] 用户实体 SysUser
- [x] 注册请求 DTO
- [x] UserMapper 数据访问
- [x] UserService 业务接口
- [x] 用户注册业务
- [x] BCrypt 密码哈希
- [x] 用户名规范化与重复检查
- [x] 用户注册 Controller
- [x] 用户注册单元测试
- [x] 用户注册集成测试
- [x] Apifox 注册接口验收

- [x] 登录、JWT 签发与撤销、当前用户查询、幂等退出
- [x] 账户状态检查与数据库故障异常处理
- [x] 四条接口的 HTTP 集成测试与 Apifox 联调

v0.1.0 用户模块本地综合验收共 84 项测试通过，失败、异常及跳过均为 0，Maven 打包成功，测试用户残留 0 条。验收基线为业务提交 `ef4551f`。版本变更见 [CHANGELOG](CHANGELOG.md)。

#### 前端基础建设与联调（v0.2.0）

- 已实现登录（`/login`）、注册（`/register`）、首页与工作台（`/home`）、个人中心（`/profile`）。
- 已实现公共侧边栏和顶部导航、退出确认、正式 Logo 与 Favicon。
- 已接入会话恢复、路由拦截、标签页返回时的身份验证，以及网络、业务错误和会话失效提示。
- 证券行情、资金管理、自选证券和当日限价买入委托已开放。当前不产生模拟成交或持仓。

#### 模拟证券账户（v0.3.0）

- 受保护路由 `/account` 提供开户、账户详情、改名和销户。已销户账户保留历史记录，只可查询。
- 首页根据本人账户查询结果提供开户、账户管理、历史账户和失败重试入口。
- 公共 Origin 白名单覆盖 `/api/v1/**` 写请求。账户接口复用公共认证。

#### 模拟资金（v0.4.0）

- 受保护路由 `/funds` 提供 100 万元模拟资金初始化、转入转出、余额及分页流水。已销户账户可查询历史资金和核对待确认请求。
- 金额按十进制字符串传输，前端使用整数分校验。主动重试待确认请求时复用原 UUID、金额和操作类型。确认流水后，通过 F002 查询最新余额。
- 后端在事务中更新余额及写入流水，使用账户行锁和联合唯一键控制并发。未初始化账户及可用和冻结余额均为零的已初始化账户可申请销户。

#### 证券信息与行情（v0.5.0）

已完成证券基础信息、交易日历和日线入库。同步日志、人工 CLI 和日线定时同步已实现。定时同步默认关闭，启用后处理收盘后的当日行情和有限范围内的缺失交易日。证券列表、证券详情、最新日线和历史日线查询已实现。第七批证券行情前端与联调最终验收为 PASS。第五批同步日志、人工入口与调度为 PASS WITH MINOR ISSUES，第六批证券与行情查询 API 为 PASS。[开发进度与各批验收](docs/product/v0.5.0-market-data-development.md) · [第七批报告](docs/testing/v0.5.0-stage7-frontend-acceptance.md)

按历史补齐报告和第七批只读快照，开发库有 5,567 条证券、1,258,986 条日线、365 条日历及 18 条同步日志，覆盖 2025-12-10 至 2026-12-09 区间的 242/242 个交易日。[缺口补齐验收](docs/testing/v0.5.0-backfill-gap-repair-acceptance.md)

#### JWT 认证（v0.6.0）与用户自助服务（v0.7.0）

- v0.6.0 已发布。登录后浏览器自动携带 HttpOnly JWT Cookie，退出时撤销当前令牌。
- v0.7.0 支持用户自助服务。用户可在个人中心修改密码，成功后所有设备重新登录。
- 证券详情可加入和移除自选。登录后访问 `/watchlist` 可分页查看最新证券状态，无需开立证券账户。已选项后续变为 ST、状态未知或退市仍会保留。

#### 当日限价买入与资金冻结（v0.8.0）

- 新增 `/trade` 与 `/orders`。支持 O001–O005 预估、提交、本人委托分页、详情、撤单及到期解冻。
- 共享 `FundLedgerService` 统一初始化、转入、转出、冻结和解冻流水，记录真实可用与冻结余额快照。
- 每单只冻结可用资金，不扣除总资金，不产生实际成交、手续费支出或持仓。
验收报告记录 494 项 Maven 测试、Node 与 Python 回归、生产构建、MySQL 事务测试和真实 Chrome 流程。本机开发库迁移已 PASS，MySQL 8.0.46 兼容性已验证，正式提交和发布仍待审批。

详见 [v0.8.0 综合验收](docs/testing/v0.8.0-acceptance.md)、[最终发布前收尾验收](docs/testing/v0.8.0-final-release-acceptance.md)、[技术复盘](docs/testing/v0.8.0-technical-retrospective.md)、[委托 API](docs/api/v0.8.0-order-api.md) 与 [资金流水增量](docs/api/v0.8.0-fund-api.md)。
### 5.2 后续规划

| 版本 | 主要目标 |
|---|---|
| v0.1.0 | 用户基础模块：注册、登录、Session、当前用户、退出 |
| v0.2.0 | 前端基础建设与前后端联调 |
| v0.3.0 | 模拟证券账户 |
| v0.4.0 | 资金管理、事务、并发与幂等 |
| v0.5.0 | 证券信息与行情 |
| v0.6.0 | JWT 身份认证、Cookie 和 MySQL 撤销 |
| v0.7.0 | 修改密码、全设备 JWT 失效与自选证券 |
| v0.8.0 | 当日限价买入、资金冻结解冻与到期处理（业务已完成，提交与发布待审批） |
| 后续版本 | 模拟成交与持仓（尚未实现） |
| v0.9.0 | 清算对账与风控（规划） |
| 后续版本 | 资产统计与投资分析（规划） |

| v1.0.0 | 完整系统测试、优化及部署发布 |

Redis 的引入取决于后续性能测量。独立撮合引擎仍为长期目标，交易业务版本在设计阶段确定。

注：版本规划是目标路线，不代表相关功能已经实现。

### 5.3 v0.5.0 证券信息与行情文档

Java 使用 ProcessBuilder 启动 BaoStock Python 采集器。采集器写入 UTF-8 JSONL，Java 逐行解析、校验与分类，再经事务导入 Service、MyBatis 写入 MySQL。

- [V4.1 市场数据库设计基线](docs/database/v0.5.0-market-database-design.md)
- [证券代码分类规则](docs/product/v0.5.0-security-classification.md)
- [证券分类测试矩阵](docs/testing/v0.5.0-security-classification-test-matrix.md)
- [人工 CLI、定时配置和同步日志](docs/product/v0.5.0-market-data-development.md#人工同步-cli)
- [第五批同步日志、CLI 和调度验收](docs/testing/v0.5.0-stage3-batch5-acceptance.md)
- [阶段验收证据索引](docs/product/v0.5.0-market-data-development.md#验收证据)
- [第四批 Service 与事务验收](docs/testing/v0.5.0-stage3-batch4-acceptance.md)
- [交易所官方原件](docs/references/market-data/README.md)
- [BaoStock 与 JSONL 数据契约](docs/product/v0.5.0-baostock-jsonl-contract.md)
- [证券信息与行情开发基线](docs/product/v0.5.0-market-data-development.md)
- [S001–S004 证券与行情查询 API](docs/api/v0.5.0-security-market-api.md)及 [OpenAPI JSON](docs/api/v0.5.0-security-market-api.openapi.json)
- [第六批 API 开发与验收报告](docs/testing/v0.5.0-stage3-batch6-acceptance.md)
- [第七批证券行情前端与联调验收](docs/testing/v0.5.0-stage7-frontend-acceptance.md)
- [v0.5.0 版本收尾与工作区审计](docs/testing/v0.5.0-release-readiness-audit.md)
- [第四批后项目文档审计](docs/testing/v0.5.0-documentation-audit-stage3-batch4.md)

---

## 六、本地开发环境配置

### 6.1 环境要求

| 软件 | 要求 |
|---|---|
| JDK | 17 或兼容的更高版本 |
| Maven | 优先使用项目自带 Maven Wrapper |
| Node.js / npm | 本地验收使用 22.14.0 / 10.9.2 |
| MySQL | 目标 MySQL 8.0.x，8.0.46 兼容性已验证；浏览器综合验收使用 26.10.0 |
| Python / BaoStock | 行情采集验收环境为 3.13.9 / 0.9.4，详见[采集器 README](scripts/market-data/README.md) |
| IntelliJ IDEA | 支持 Spring Boot 开发的版本 |
| Git | 已安装并配置 |

项目以 Java 17 为编译目标。

### 6.2 克隆项目

```bash
git clone https://github.com/linjie0j/TradeSim.git

cd TradeSim
```

### 6.3 初始化数据库

项目数据库目标为 MySQL 8.0.x。冻结 V4.1 DDL 的历史本地验收使用 MySQL 26.10.0。

1. 启动 MySQL 并准备目标数据库。开发库名为 trade_sim，隔离测试库名为 trade_sim_test。
2. 先创建用户、账户、资金账户和资金流水四张基础表。`schema.sql` 里的 `USE`、建表名和外键引用有显式库名，初始化 `trade_sim_test` 时使用统一指向测试库的执行副本。[基础初始化脚本](sql/schema.sql)
3. 然后创建证券、日线、交易日历及同步日志四张市场表。冻结原件指向 `trade_sim_test`，开发库使用明确指向 `trade_sim` 的已验收执行副本。执行前核对所有目标库和外键引用。[V4.1 初始化说明](docs/database/v0.5.0-market-database-design.md#初始化顺序)

4. 在选定的目标库执行 [v0.6.0 JWT 撤销迁移](docs/database/v0.6.0-jwt-revocation-migration.md)。
5. 升级 v0.7.0 前按[数据库设计和迁移说明](docs/database/v0.7.0-user-watchlist.md)执行增量 SQL。本机开发库已完成 v0.7.0，执行前先核对状态，禁止重复迁移。
6. v0.8.0 目标环境先备份并验证恢复，再执行 [委托与资金增量 SQL](sql/v0.8.0-order-fund.sql)。完成所有资金写入器和读取端的显式冻结快照适配后，暂停写入，再执行 [冻结快照收尾 SQL](sql/v0.8.0-order-finalize.sql)，验证省略快照的写入会失败。严格约束验收通过后才能启用新委托写入。
本机开发库已完成 v0.8.0 结构迁移、交易日历同步和 R1–R4 对账，迁移验收为 PASS。隔离测试库也已完成 v0.8.0 结构及收尾验收，勿重复执行迁移。尚未迁移的其他目标环境仍须按本节顺序核实目标库、交易日历覆盖和备份恢复方案。

### 6.4 配置数据库与 JWT

打开：

```text
src/main/resources/application.yml
```

根据本地 MySQL 环境配置数据源连接信息，并在启动后端的终端中设置 `DB_PASSWORD`。JWT 密钥、有效期、同源 HTTPS 和 Origin 白名单的配置见 [运行环境配置](docs/decisions/ADR-003-jwt-authentication-v0.6.0.md#运行环境配置)。

数据库用户名和密码应使用本地配置或环境变量管理，不要将真实密码提交到 GitHub。

### 6.5 同时启动前后端

1. 启动本地 MySQL，完成目标库迁移并设置 `DB_PASSWORD` 和 `TRADESIM_JWT_SECRET`。本地 HTTP 在 PowerShell 执行 `$env:SPRING_PROFILES_ACTIVE = "local"`，再运行 `.\mvnw.cmd spring-boot:run`。也可用 `java -jar target/tradesim-0.8.0.jar --spring.profiles.active=local`。后端默认端口 8080。
2. 保持后端运行，另开一个终端，从仓库根目录启动前端。

```bash
cd frontend
npm ci
npm run dev
```

3. 在浏览器打开 http://localhost:5173。开发服务器会将 `/api` 请求转发到后端的 8080 端口。

在 `frontend/` 中执行 `npm run build`，静态产物输出到 `frontend/dist/`。更多说明见[前端 README](frontend/README.md)。

### 6.6 执行测试

Windows：

```powershell
.\mvnw.cmd test
```

macOS / Linux：

```bash
./mvnw test
```

数据库集成测试与浏览器写操作验收使用独立的 `trade_sim_test`。全新测试库按基础表、V4.1、v0.6.0、v0.7.0、v0.8.0 的顺序迁移；v0.8.0 先运行 `sql/v0.8.0-order-fund.sql`，再完成全部资金写入器显式快照适配后运行 `sql/v0.8.0-order-finalize.sql`。当前隔离测试库已完成 v0.8.0 结构及收尾验收，勿重复执行。设置 `DB_PASSWORD` 后使用独立测试配置。测试数据库守卫检查实际 JDBC 连接；浏览器验收后端仅监听回环地址，使用独立用户并定向清理数据。

2026-12-06 本地 v0.3.0 验收通过。Maven `clean test` 通过 144 项，失败、错误和跳过均为 0。Python 隔离 HTTP 回归通过 112 项，报告成功生成且进程退出码为 0。前端生产构建成功，Chrome 完成 9 组隔离浏览器检查，包括账户生命周期、会话失效、停用、网络及数据库故障和 CSRF。验收结束后 `trade_sim_test` 用户与账户均为 0 行。

v0.4.0 本地验收通过前端生产构建、Maven 299 项、旧版 Python HTTP 112 项、资金 Python HTTP 15 项及 Chrome 27 个场景。详见 [v0.4.0 综合验收](docs/testing/v0.4.0-acceptance.md)。

第四批市场专项 105/105，Maven `clean test` 和带测试 `package` 各 404/404。完整结果与实机环境见[第四批验收报告](docs/testing/v0.5.0-stage3-batch4-acceptance.md)。

使用 `./mvnw clean verify` 或 Windows 上的 `.\mvnw.cmd clean verify` 构建 `target/tradesim-0.8.0.jar`。v0.8.0 的 `clean test` 与带测试 `package` 各通过 494 项，失败、错误和跳过均为 0。Node 测试 10/10、Python 离线测试 14/14、前端生产构建及 OpenAPI 样例校验通过。详细结果见 [v0.8.0 综合验收报告](docs/testing/v0.8.0-acceptance.md)。

---

## 七、API 接口

当前接口包括 [用户 U001–U004](docs/api/v0.6.0-user-api.md)、[证券账户 A001–A004](docs/api/v0.3.0-account-api.md)、[资金 F001–F005 v0.8.0 增量](docs/api/v0.8.0-fund-api.md)及 [OpenAPI](docs/api/v0.8.0-fund-api.openapi.json)、[证券行情 S001–S004](docs/api/v0.5.0-security-market-api.md)、[U005 密码与 W001–W004 自选](docs/api/v0.7.0-user-watchlist-api.md)和[委托 O001–O005](docs/api/v0.8.0-order-api.md)及 [OpenAPI](docs/api/v0.8.0-order-api.openapi.json)。所有受保护接口遵循 [JWT 与 Origin 约定](docs/api/api-conventions.md#5-认证与授权)。

| 方法 | 接口 | 功能 | 当前状态 |
|---|---|---|---|
| POST | `/api/v1/users` | 用户注册 | 已验收 |
| POST | `/api/v1/auth/login` | 用户登录 | 已验收 |
| GET | `/api/v1/users/me` | 获取当前用户（JWT Cookie） | 已验收 |
| POST | `/api/v1/auth/logout` | 用户退出登录 | 已验收 |
| PATCH | `/api/v1/users/me/password` | 修改本人密码 | 本地开发 |
| GET | `/api/v1/watchlist/me/items` | 本人自选分页 | 本地开发 |
| GET / PUT / DELETE | `/api/v1/watchlist/me/items/{securityId}` | 查询状态、加入、移除 | 本地开发 |
| POST | `/api/v1/orders/preview` | 委托预估 O001 | v0.8.0 本地验收 |
| POST | `/api/v1/orders` | 限价买入 O002 | v0.8.0 本地验收 |
| GET | `/api/v1/orders` | 委托分页 O003 | v0.8.0 本地验收 |
| GET | `/api/v1/orders/{orderId}` | 委托详情 O004 | v0.8.0 本地验收 |
| POST | `/api/v1/orders/{orderId}/cancel` | 撤单 O005 | v0.8.0 本地验收 |

### 用户注册

在本地测试环境自行准备专用演示账户。可通过下方接口注册，并用自行设置的用户名和密码替换占位符，再使用该账户登录。

请求：

```http
POST /api/v1/users
Origin: http://localhost:5173
Content-Type: application/json
```

请求体：

```json
{
  "username": "<DEMO_USERNAME>",
  "password": "<DEMO_PASSWORD>"
}
```

成功响应：

HTTP 201 Created

```json
{
  "code": 0,
  "message": "success",
  "data": null
}
```

重复用户名：

HTTP 409 Conflict

```json
{
  "code": 1003,
  "message": "用户名已存在",
  "data": null
}
```

更多接口约定及请求响应示例：

`docs/api/`

当前接口以[用户模块接口文档](docs/api/v0.1.0-user-api.md)及同目录的 OpenAPI 文件为准。

---

## 八、数据库设计

v0.8.0 在既有十张表基础上新增 `trade_order`，并扩展 `fund_flow` 的冻结前后余额快照和关联委托字段。沿用 `fund_account.available_balance` 与 `fund_account.frozen_balance`，不新增独立冻结账户表。委托、资金更新及流水写入处于同一事务。

| 表 | 用途 | 当前开发库 |
|---|---|---|
| `sys_user`、`trade_account`、`fund_account`、`fund_flow` | 用户、证券账户及共享资金账务 | 本机开发库已迁移并验收 |
| `security`、`security_daily_bar`、`market_trade_calendar`、`market_sync_log` | 证券基础数据、历史行情、交易日历及同步记录 | 本机开发库已迁移，日历同步至 2026-12-31 |
| `auth_jwt_revocation`、`user_watchlist_item` | JWT 撤销及自选关系 | 本机开发库已迁移并验收 |
| `trade_order` | 当日限价买入委托和终态 | 本机开发库及隔离测试库均已完成结构验收 |

在终态仍保留订单初始冻结金额。冻结不改变资金总额。`sql/v0.8.0-order-reconcile.sql` 提供 R1–R4 对账查询，检查账户冻结汇总、委托与流水唯一性、双余额流水连续性及错户或孤儿记录。

本机开发库已完成 v0.8.0 DDL、交易日历同步、备份恢复演练和 R1–R4 对账，结果见开发库迁移验收。尚未迁移的其他目标环境仍必须按数据库设计与顺序执行，并在启用委托前完成最终约束收尾。隔离测试库的迁移结果和浏览器范围见最终发布前收尾验收。

数据库设计遵循唯一约束、外键、CHECK 和事务保护关键数据的一致性。跨表汇总不能由单表 CHECK 保证，需通过统一事务、条件状态转换和对账 SQL 协同验证。

---

## 九、开发规范

### 9.1 Git 提交规范

采用 Conventional Commits 风格。

常用提交类型：

| 类型 | 说明 |
|---|---|
| feat | 新功能 |
| fix | 修复问题 |
| refactor | 重构代码 |
| test | 增加或修改测试 |
| docs | 文档修改 |
| chore | 构建、配置及其他维护工作 |

提交示例：

```bash
git add .

git commit -m "feat(user): implement user login"

git push origin main
```

### 9.2 开发原则

- 保持 Controller、Service、Mapper 职责清晰。
- 优先保证业务逻辑正确，再考虑性能优化。
- 重要业务操作使用数据库事务。
- 关键业务数据必须具备必要的数据库约束。
- 密码、密码哈希、JWT、签名密钥 等敏感信息不得写入日志。
- 新功能应包含必要的单元测试和集成测试。
- 完成阶段任务后同步更新文档。
- 避免过早引入复杂架构和不必要的技术。

---

## 十、项目后续方向

TradeSim 不仅是一个用户管理系统，最终目标是实现一个具有完整模拟交易闭环的证券交易平台。

核心业务流程：

```text
用户注册
   |
   v
用户登录与身份认证
   |
   v
模拟账户开户
   |
   v
获取证券行情
   |
   v
提交买入 / 卖出委托
   |
   v
交易检查与资金冻结
   |
   v
模拟成交撮合
   |
   v
交易结算
   |
   v
更新资金与持仓
   |
   v
投资收益分析
```

后续重点关注：

1. 数据库事务与资金一致性。
2. 交易委托与状态流转。
3. 并发场景下的数据安全。
4. 资金冻结、解冻及流水设计。
5. 模拟撮合与交易结算。
6. RESTful API 设计与系统测试。
7. 项目部署及生产环境配置。

---

## 十一、公开部署前的安全待办

Origin 校验覆盖现有写接口。公开部署前需要落实并验证以下措施。

- 配置实际前端的可信 Origin，并核对反向代理转发原始 Origin。
- 跨 Origin 联调时，明确允许的来源和凭证策略。公开访问使用 HTTPS 并验证默认 Secure Cookie、可信 Origin 和反向代理行为。
- 增加登录频率限制，评估用户名枚举与认证耗时差异。
- 为应用配置最小权限数据库账号，明确 JWT 密钥轮换、撤销清理及多实例部署时的密钥管理。
- 验证目标 MySQL 的二进制日志配置及资金事务运行条件。

## 十二、项目声明

TradeSim 是个人学习与工程实践项目，主要用于探索 Java 后端开发及证券交易业务系统设计。

项目中的交易、账户和资金为模拟业务。行情模块使用 BaoStock 历史数据作为输入，详见 [BaoStock 与 JSONL 数据契约](docs/product/v0.5.0-baostock-jsonl-contract.md)。

项目持续开发中，功能及技术架构可能随着实际需求进行调整。

---

**Repository:** https://github.com/linjie0j/TradeSim

**Author:** HeHe

**Current Version:** v0.8.0（业务完成，Git 提交与正式发布待审批）
