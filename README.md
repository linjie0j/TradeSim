# TradeSim — 证券模拟交易系统

**TradeSim** 是一个基于 Java Spring Boot 开发的证券模拟交易系统，旨在模拟证券交易平台的核心业务流程，包括用户管理、模拟账户、证券行情、买卖委托、成交撮合、资金管理、持仓管理及交易结算等。

项目采用前后端分离架构，后端使用 Spring Boot 构建 RESTful API，MySQL 负责业务数据持久化，逐步实现一个具有完整业务闭环的证券模拟交易平台。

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
| Instrument 证券管理 | 证券基础信息、证券状态、自选股 |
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
| Java | 17 编译目标 | 后端开发语言 |
| Spring Boot | 4.0.10 | 后端应用框架 |
| Spring MVC | Spring Boot WebMVC | RESTful API |
| MyBatis | Spring Boot Starter 4.0.1 | 数据库访问 |
| MySQL | 8.0.46 | 关系型数据库 |
| Lombok | 项目依赖 | 简化 Java 样板代码 |
| Jackson | Jackson 3 | JSON 序列化与反序列化 |
| Spring Security Crypto | 项目依赖 | BCrypt 密码哈希（不引入 Spring Security 认证框架） |
| Servlet HttpSession | v0.1.0 已确定，待实现 | 服务端会话认证；JSESSIONID Cookie |
| Maven | Maven Wrapper | 项目构建与依赖管理 |

### 2.2 测试技术

| 技术 | 用途 |
|---|---|
| JUnit 5 | 单元测试与集成测试 |
| Mockito | 模拟依赖对象 |
| Spring Boot Test | Spring 容器及应用集成测试 |
| MockMvc | HTTP 接口及异常处理测试 |

### 2.3 开发工具

| 工具 | 用途 |
|---|---|
| IntelliJ IDEA | Java 开发 |
| DataGrip | 数据库管理 |
| Apifox | API 调试与接口测试 |
| Git | 版本管理 |
| GitHub | 代码托管与项目展示 |

### 2.4 后续计划引入的技术

以下技术不属于当前已经完成的技术实现，将根据业务发展逐步引入：

- JWT：v0.2.0 学习及身份认证升级。
- Spring Security：是否引入在 v0.2.0 按实际需求另行评估。
- Redis：缓存、行情数据及必要的并发控制。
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

依据 [ADR-001](docs/decisions/ADR-001-session-authentication-v0.1.0.md)，v0.1.0 使用 Servlet HttpSession、JSESSIONID Cookie 与服务器内存会话，只保存用户 ID。登录成功更新 Session ID，当前用户接口检查最新用户状态，退出销毁 Session 并清理 Cookie。空闲超时在实现阶段确定；服务器重启后会话失效。登录、退出、当前用户响应采用 `Cache-Control: no-store`。本版本不引入 JWT、Redis、Spring Security 认证框架；JWT 升级安排在 v0.2.0。

---

## 四、项目目录结构

当前项目核心目录如下：

```text
TradeSim/
│
├── src/
│   ├── main/
│   │   ├── java/com/tradesim/
│   │   │   │
│   │   │   ├── TradesimApplication.java
│   │   │   │
│   │   │   ├── enums/
│   │   │   │   └── ErrorCode.java
│   │   │   │
│   │   │   ├── exception/
│   │   │   │   ├── BusinessException.java
│   │   │   │   └── GlobalExceptionHandler.java
│   │   │   │
│   │   │   ├── pojo/
│   │   │   │   └── Result.java
│   │   │   │
│   │   │   └── user/
│   │   │       ├── config/
│   │   │       │   └── PasswordConfig.java
│   │   │       ├── controller/
│   │   │       │   └── UserController.java
│   │   │       ├── dto/
│   │   │       │   ├── RegisterRequest.java
│   │   │       │   └── LoginRequest.java
│   │   │       ├── entity/
│   │   │       │   └── SysUser.java
│   │   │       ├── mapper/
│   │   │       │   └── UserMapper.java
│   │   │       ├── service/
│   │   │       │   ├── UserService.java
│   │   │       │   └── impl/
│   │   │       │       └── UserServiceImpl.java
│   │   │       └── vo/
│   │   │           ├── LoginResponse.java
│   │   │           └── UserInfoVO.java
│   │   │
│   │   └── resources/
│   │       └── application.yml
│   │
│   └── test/
│       └── java/com/tradesim/
│           ├── DatabaseConnectionTest.java
│           ├── exception/
│           └── user/
│
├── sql/
│   └── schema.sql
│
├── docs/
│   ├── api/
│   ├── database/
│   ├── decisions/
│   │   └── ADR-001-session-authentication-v0.1.0.md
│   └── product/
│
├── pom.xml
├── mvnw
├── mvnw.cmd
├── .gitattributes
├── .gitignore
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

截至 2026-12-02，最近一次全量回归：68 项通过，0 failures、0 errors、0 skipped（认证升级前基线）。

### 5.2 正在开发

- [ ] 用户登录接口
- [ ] HttpSession 身份认证与 Session ID 更新
- [ ] 当前用户信息查询
- [ ] 用户退出登录与 Session/Cookie 清理
- [ ] Session 失效与用户状态检查
- [ ] 用户模块完整 HTTP 接口测试
- [ ] v0.1.0 用户模块验收

### 5.3 后续规划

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

注：版本规划是目标路线，不代表相关功能已经实现。

---

## 六、本地开发环境配置

### 6.1 环境要求

| 软件 | 要求 |
|---|---|
| JDK | 17 或兼容的更高版本 |
| Maven | 优先使用项目自带 Maven Wrapper |
| MySQL | 8.0.x |
| IntelliJ IDEA | 支持 Spring Boot 开发的版本 |
| Git | 已安装并配置 |

项目以 Java 17 为编译目标。

### 6.2 克隆项目

```bash
git clone https://github.com/linjie0j/TradeSim.git

cd TradeSim
```

### 6.3 初始化数据库

1. 启动本地 MySQL 服务。
2. 使用 DataGrip 连接 MySQL。
3. 打开项目中的 `sql/schema.sql`。
4. 执行建表 SQL。
5. 确认 `trade_sim` 数据库及 `sys_user` 表创建成功。

### 6.4 配置数据库连接

打开：

```text
src/main/resources/application.yml
```

根据本地 MySQL 环境配置数据源连接信息。

数据库用户名和密码应使用本地配置或环境变量管理，不要将真实密码提交到 GitHub。

### 6.5 启动项目

Windows PowerShell：

```powershell
.\mvnw.cmd spring-boot:run
```

macOS / Linux：

```bash
./mvnw spring-boot:run
```

默认服务地址：

```text
http://localhost:8080
```

实际端口以项目配置为准。

### 6.6 执行测试

Windows：

```powershell
.\mvnw.cmd test
```

macOS / Linux：

```bash
./mvnw test
```

注意：用户注册集成测试会连接实际 MySQL 数据库，需要提前完成数据库初始化及连接配置。测试会使用独立测试用户名，并清理自身创建的数据。

---

## 七、API 接口

当前用户模块已实现并验收注册接口；其余三个接口为 v0.1.0 待实现契约。登录成功将通过 Set-Cookie 返回 JSESSIONID，不在 JSON 中返回 Token。

| 方法 | 接口 | 功能 | 当前状态 |
|---|---|---|---|
| POST | `/api/v1/users` | 用户注册 | 已实现 |
| POST | `/api/v1/auth/login` | 用户登录 | 待实现 |
| GET | `/api/v1/users/me` | 获取当前用户（Session Cookie） | 待实现 |
| POST | `/api/v1/auth/logout` | 用户退出登录 | 待实现 |

### 用户注册

请求：

```http
POST /api/v1/users
Content-Type: application/json
```

请求体：

```json
{
  "username": "demo_user",
  "password": "Demo1234"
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

注意：接口文档包含未来接口的设计契约，不能将尚未实现的接口视为当前可用功能。

---

## 八、数据库设计

当前已完成用户模块数据库设计。

核心数据表：

| 表名 | 说明 | 状态 |
|---|---|---|
| sys_user | 系统用户表 | 已创建 |

用户表主要包含：

- 用户 ID
- 用户名
- 密码哈希
- 用户角色
- 账户状态
- 创建时间
- 更新时间

数据库设计遵循以下原则：

1. 使用数据库唯一约束保证用户名唯一性。
2. 密码不以明文形式存储。
3. 用户角色及账户状态由服务端控制。
4. 合理使用索引和数据约束。
5. 通过数据库事务保证关键业务的数据一致性。

后续随着模拟账户、资金、证券和交易模块开发，将逐步扩展数据库结构。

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
- 密码、密码哈希、JSESSIONID、未来 Token 等敏感信息不得写入日志。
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

## 十一、项目声明

TradeSim 是个人学习与工程实践项目，主要用于探索 Java 后端开发及证券交易业务系统设计。

项目中的证券、资金、行情和交易均为模拟数据，不代表真实市场行情或真实交易结果。

项目持续开发中，功能及技术架构可能随着实际需求进行调整。

---

**Repository:** https://github.com/linjie0j/TradeSim

**Author:** HeHe

**Current Version:** v0.1.0（开发中）