# TradeSim 证券模拟交易系统

<img src="frontend/public/logo.webp" alt="TradeSim 标志" width="96">

**当前版本为 v0.11.0。** TradeSim 是面向个人工程实践的证券模拟交易系统，采用 Spring Boot 模块化单体、Vue 3 和 MySQL，实现身份认证、模拟资金、日线限价买卖、T+1、持仓成本，以及资产估值和投资收益分析。v0.11.0 增加 Docker Compose、MySQL 8.4 LTS 容器部署、受控 ECS 运维、备份恢复与升级回退能力。

本项目仅用于模拟交易与软件工程学习，不连接真实证券交易系统，不提供真实资金交易。v0.11.0 已在隔离网络入口的 ECS 完成受控 Docker Compose 部署和隧道验收，不代表公网正式开放或具备大规模生产容量。

[快速运行](#六本地运行) · [Docker 部署](docs/deployment/v0.11.0-docker-deployment.md) · [空库初始化](docs/database/v0.10.0-clean-install.md) · [资产 API](docs/api/v0.11.0-portfolio-api.openapi.json) · [CHANGELOG](CHANGELOG.md) · [验收证据](#九测试与验收)

## v0.11.0 部署入口

部署结构、外置秘密、资源限制和健康检查见 [Docker 部署说明](docs/deployment/v0.11.0-docker-deployment.md)。ECS 受控入口、备份及维护见 [ECS 部署说明](docs/deployment/v0.11.0-aliyun-ecs.md)、[备份恢复](docs/deployment/v0.11.0-backup-and-restore.md)和[升级回退](docs/deployment/v0.11.0-upgrade-and-rollback.md)。云端验收范围及 2 GiB 资源限制见[部署验收](docs/testing/v0.11.0-deployment-acceptance.md)与[资源基线](docs/testing/v0.11.0-resource-baseline.md)。

## 一、核心功能

| 模块 | 当前能力 |
|---|---|
| 身份与账户 | 注册、登录、当前用户、修改密码、退出、模拟证券账户开户与销户 |
| 模拟资金 | 初始化、转入转出、可用与冻结余额、流水、幂等请求与人工恢复 |
| 证券与行情 | 证券基础资料、交易日历、最新与历史日线、同步日志、自选证券 |
| 委托与交易 | 下一交易日限价买卖、撤单、整单日线撮合、到期释放、成交记录 |
| 持仓 | 总量、可卖、卖出冻结、T+1 锁定、加权平均成本 |
| 资产管理 | P001 资产总览、P002 持仓估值、P003 历史资产、P004 已实现盈亏、P005 资产分布 |
| 收益分析 | 已实现及未实现盈亏、Modified Dietz 日收益率、累计收益率、断链与异常处理 |
| 快照 | 日终估值、历史行情修订、不可变版本、租约接管、批次原子发布 |
| 前端 | 首页资产摘要、资产中心、历史曲线、估值明细、分布图和移动布局 |

不提供实时订单簿、实时撮合、部分成交、真实支付、印花税或过户费计算。页面保留未开户、未初始化、空持仓、无快照和行情不足等状态。

## 二、架构与模块

~~~mermaid
flowchart LR
    Browser[Vue 3 浏览器] -->|同源 /api/v1| Web[Spring MVC]
    Web --> Auth[JWT 身份与本人范围校验]
    Auth --> Service[账户 资金 委托 持仓 资产服务]
    Service --> Mapper[MyBatis 与事务]
    Mapper --> DB[(MySQL InnoDB)]
    CLI[行情 CLI 或定时任务] --> Python[Python BaoStock]
    Python --> JSONL[UTF-8 JSONL]
    JSONL --> Import[严格校验与导入]
    Import --> DB
    DB --> Snapshot[资产快照计算与发布]
~~~

后端按 Controller、Service、Mapper、Entity/DTO/VO 分层。业务请求由已认证主体定位证券账户，资产接口不接受其他用户的账户 ID。

| 目录 | 内容 |
|---|---|
| src/main/java/com/tradesim/user | JWT Cookie、密码哈希、本人信息和密码修改 |
| account、fund | 模拟账户、余额、资金账本和流水 |
| market、watchlist | 行情导入、查询、交易日历和自选 |
| order、position、trade | 委托、撮合、T+1、持仓及成交 |
| portfolio | 成本重放、行情估值、收益率、快照及 P001–P005 |
| frontend/src | Vue 页面、认证状态、API、精度处理及图表 |
| sql | 冻结 DDL、正式增量、对账及历史草案 |
| scripts | BaoStock、契约检查、隔离验收及性能复现 |
| docs | API、数据库、决策、产品、操作与验收文档 |

## 三、技术栈

以下版本来自项目声明、锁文件及已有本地验收记录。构建前应记录目标环境实际版本。

| 技术 | 版本与用途 |
|---|---|
| Java | 编译及正式运行目标 17，class major 61 |
| Spring Boot | 4.0.10，Spring MVC 与事务 |
| MyBatis | Starter 4.0.1 |
| MySQL | 8.0.46 隔离兼容性验收，开发库使用 26.10.0 |
| Connector/J | Spring Boot 管理版本，既有验收为 26.10.0 |
| Auth0 java-jwt | 4.6.2，HS256 与 HttpOnly Cookie |
| Spring Security Crypto | BCrypt，未引入完整认证框架 |
| Maven | Wrapper 声明 3.10.2，既有隔离验收使用 3.9.16 |
| Node.js / npm | 既有验收为 22.14.0 / 10.9.2 |
| Vue / Vue Router | 锁文件为 3.5.47 / 4.6.5 |
| Vite | 锁文件为 8.4.1 |
| Element Plus / Axios | 锁文件为 2.14.9 / 1.22.0 |
| ECharts | 锁文件为 6.1.0，折线图与分布图 |
| Python / BaoStock | 已有采集验收为 3.13.9 / 0.9.4 |
| 测试 | JUnit Jupiter、Mockito、Spring Boot Test、Node 原生测试、Python unittest |

## 四、交易、账务与并发

### 日线模拟撮合

交易日提交的限价单以下一个实际交易日为目标日。买入冻结限价本金和预估佣金，卖出冻结股份。目标日上海时间 15:00 截止撤单。

最新覆盖目标日的 DAILY_BAR 日志必须成功，才能判定成交或到期。同步失败时保留待处理和冻结。同步成功后，无有效日线、停牌、ST、ST 未知或未触价的委托到期释放。

| 方向 | 触价条件 | 整单价格 | 结算 |
|---|---|---|---|
| 买入 | 最低价 ≤ 限价 | 开盘价与限价取小 | 从冻结扣款，退余款，含佣金计成本 |
| 卖出 | 最高价 ≥ 限价 | 开盘价与限价取大 | 扣冻结股份，净收入入账并分摊成本 |

双边佣金取 5 元与成交金额万分之三的较大值，按分向上取整。最低佣金可能使低价零股净收入非正，余额上限也可能使卖出等待结算。

~~~mermaid
flowchart TD
    Submit[本人提交限价单与 UUID] --> Lock[锁账户并检查资金或股份]
    Lock --> Reserve[同事务冻结并记录委托与流水]
    Reserve --> Wait[等待目标日收盘及成功日线]
    Wait --> Check{行情及触价满足规则}
    Check -->|满足| Fill[整单成交]
    Check -->|不满足| Release[到期释放资金或股份]
    Fill --> Settle[同事务更新成交 资金 持仓 流水]
    Settle --> T1[买入股份等待 T+1 解禁]
~~~

### 资金一致性与幂等

- 资金写入统一经过 FundLedgerService，在调用方事务中更新余额，并记录前后可用、冻结及结算金额。
- 成交、资金、持仓和配套流水在同一事务提交。约束、条件更新和对账共同检查一致性。
- 写路径以交易账户行锁串行化，遵循账户、资金、按证券排序的持仓、订单、流水和快照的锁顺序。
- 记账时间在取得账户锁后单独读取数据库时间，使用 Asia/Shanghai，防止等待行锁的请求落入错误截止周期。
- 资金及委托使用账户与请求 UUID 去重，相同键只用于相同输入。
- 响应丢失时先查历史，再由原用户主动使用原键重试。待确认信息在标签页 sessionStorage 中，关闭标签页可能丢失恢复信息。

### T+1 与成本

买入股份先计入 T+1 锁定，可信日历确定解禁日。持仓总量等于可卖、卖出冻结和 T+1 锁定之和。缺日历时拒绝依赖该日期的业务，不按星期推算。

成本按 trade_execution.id 顺序重放。买入金额加佣金计入剩余成本，部分卖出按加权平均成本分摊并保留四位小数，清仓时分摊全部余成本。迁移水位内历史 SELL 可重放成本，新成交缺失成本不能伪装成历史兼容。

[交易 API](docs/api/v0.9.0-trading-api.md) · [事务决策](docs/decisions/ADR-005-order-fund-consistency.md)

## 五、估值、收益率与发布

现金资产为可用加冻结资金。市值包含全部持有股份。未实现盈亏为市值减剩余成本，已实现盈亏为卖出净收入减分摊成本，净投入只计 INIT、DEPOSIT 和 WITHDRAW。

正常估值使用 BaoStock 来源、有效日线及实际 adjustment_flag=3 的不复权收盘价。1 为后复权，2 为前复权。历史 NULL 保留未知口径，不批量推断。停牌估算最多回溯 20 个交易日，逐日验证停牌、来源、同步及口径。

行情或口径不可信时返回具体原因与已知市值，完整总资产和相关收益为 null。NULL 显示“—”，真实零值显示零，不绘制虚假收益。

### Modified Dietz

周期收益率为 `r = (V1 − V0 − ΣCF) / (V0 + ΣwCF)`。V0/V1 为前后截止资产，CF 为有符号外部资金流，w 为该资金流到本期截止的剩余时间比例。内部使用 BigDecimal，保存 12 位小数的比例值，前端乘 100 一次展示百分比。

首个可信正资产日只建立基线。分母非正、行情不足或周期缺失时回报为空并断链。累计收益按完整周期连乘。日收益或累计收益超出 DECIMAL(24,12) 时保留合法资产与盈亏，返回 RETURN_OUT_OF_RANGE，停止异常累计链。仅累计越界时保留合法日收益。

### 快照与修订

~~~mermaid
flowchart TD
    Task[收盘后扫描] --> Lease[领取数据库租约与递增 token]
    Lease --> Replay[按账本 行情 日历重建历史]
    Replay --> Candidate[分日短事务生成候选与明细]
    Candidate --> Verify[核验摘要 清单 账户与租约]
    Verify --> Publish[短事务切换发布指针]
    Publish --> Read[按活动批次清单读取]
    Candidate -->|失败或失去租约| Keep[原发布版本继续有效]
~~~

同输入按摘要去重，行情修订重建受影响区间及收益依赖。完整候选核验后才切换单行指针，读端避免混读新旧日期。租约及 fencing token 支持多实例接管，过期 worker 无权发布。

快照调度默认关闭。启用 `tradesim.snapshot.enabled=true` 后，启动和定时扫描通过 PortfolioSnapshotScheduler 执行。当前没有公开快照写入 API 或独立快照 CLI。初始化前需确认账本、截止时间、行情与日历就绪。

[API 契约](docs/api/v0.10.0-portfolio-api.md) · [OpenAPI 3.1](docs/api/v0.10.0-portfolio-api.openapi.json) · [估值决策](docs/decisions/ADR-006-portfolio-valuation-and-return.md) · [租约与发布](docs/decisions/ADR-007-snapshot-publication-and-lease.md) · [恢复手册](docs/operations/v0.10.0-portfolio-recovery.md)

## 六、本地运行

### 数据库与环境

Java 17、MySQL 8.0.46、Node 22 与 Python 3.13 已完成本地验证。v0.11.0 还在 MySQL 8.4.13 空库完成 21 表初始化。先按 [空库初始化手册](docs/database/v0.10.0-clean-install.md) 建库。应用不会自动执行全套迁移。

从 v0.9.0 升级时，备份并验证恢复后，按顺序执行 portfolio、market-price-basis、portfolio-constraints、snapshot-publication 和 phase62-return-reasons 五份正式增量。冻结原件含历史目标库守卫，应按手册审查执行副本，禁止盲跑。已迁移数据库不得重复执行。Phase 6.1 收益率草案已被 Phase 6.2 替代。

最终 21 张业务表由原 14 张及 7 张资产相关表组成，新增账户汇总、持仓快照、历史成本水位、运行任务、批次、批次清单和发布指针。[迁移记录与恢复](docs/database/v0.10.0-development-migration-runbook.md)

| 配置项 | 用途 |
|---|---|
| JAVA_HOME | Java 17 目录 |
| SPRING_DATASOURCE_URL | 显式目标 JDBC URL，避免误用默认开发库 |
| SPRING_DATASOURCE_USERNAME | 数据库账号，部署使用最小权限 |
| DB_PASSWORD | 从环境或受保护配置提供口令 |
| TRADESIM_JWT_SECRET | 至少 32 个随机字节的标准 Base64 编码密钥 |
| TRADESIM_JWT_TTL、TRADESIM_JWT_ISSUER、TRADESIM_JWT_AUDIENCE | 有效期、签发方及接收方 |
| TRADESIM_CSRF_TRUSTED_ORIGINS | 精确信任的前端 Origin |
| TRADESIM_PYTHON_EXECUTABLE | BaoStock 所在 Python |
| TRADESIM_MARKET_DATA_WORKING_DIRECTORY、TRADESIM_MARKET_DATA_SCRIPT_PATH | 进程工作目录及脚本 |
| TRADESIM_MARKET_DATA_OUTPUT_DIRECTORY、TRADESIM_MARKET_DATA_LOG_DIRECTORY | 行情输出及日志 |
| TRADESIM_MARKET_DATA_SCHEDULER_ENABLED | 行情任务，默认 false |
| tradesim.snapshot.enabled | 快照任务，默认 false |
| tradesim.orders.expiry-enabled / tradesim.positions.t1-release-enabled | 到期及解禁任务 |

数据库和签名密钥不得写入 Git、命令行参数、截图或公开日志。运行前通过安全环境配置显式指定数据库连接，避免使用默认开发库地址。

### 开发启动

先安全配置上述环境变量并确认目标库。Windows 可用 mvnw.cmd 与 npm.cmd。运行前核对 `JAVA_HOME`、`java -version` 和 `mvn -version` 指向同一个 Java 17 安装。本轮验收使用 Temurin 17.0.21.1。当前工作站未经限定的 `java.exe` 在 PATH 上另指向 Java 25，直接运行产物前应先对齐 PATH。

~~~bash
./mvnw clean test
./mvnw package
java -jar target/tradesim-0.11.0.jar --spring.profiles.active=local
~~~

local profile 只用于回环 HTTP，将 Cookie Secure 关闭。HTTPS 部署保留默认 Secure=true。后端默认 8080，前端开发端 5173。

~~~bash
cd frontend
npm ci
npm run dev
~~~

前端用相对 /api/v1 请求。Vite 开发代理默认 localhost:8080，可用 TRADESIM_VITE_API_TARGET 覆盖。

### 生产构建

~~~bash
cd frontend
npm ci
npm run build
~~~

生产资源为 frontend/dist，后端为 target/tradesim-0.11.0.jar。推荐使用仓库内 Docker Compose 及 Nginx 容器部署静态资源，并将同源 /api 代理至后端。Vue Router history 路由刷新应回退 index.html。

## 七、行情采集

在虚拟环境安装 [requirements.txt](scripts/market-data/requirements.txt)，设置 TRADESIM_PYTHON_EXECUTABLE。Java 使用 ProcessBuilder 运行采集器，UTF-8 JSONL 经严格校验后由 MyBatis 导入，价格及真实复权标记一同保存。

以下参数由源码定义。日期应选择可信日历确认、已收盘且数据源提供完整日线的区间。

~~~bash
java -jar target/tradesim-0.11.0.jar --market-data.command=security-basic
java -jar target/tradesim-0.11.0.jar --market-data.command=trade-calendar --market-data.start-date=2026-01-01 --market-data.end-date=2026-12-31
java -jar target/tradesim-0.11.0.jar --market-data.command=daily-bar --market-data.start-date=2026-12-10 --market-data.end-date=2026-12-21
~~~

首次完整日线导入可使用 initial-daily-bar，日期参数相同。同步前核验目标、备份和后台任务，增量行情可能触发等待该行情的交易业务，应按维护流程执行。

只有完成导入且日志 SUCCESS 才算成功。失败、PARTIAL 和零行按同步规则核验，不以文件存在判断完整。未来日历不可用时保留缺口并拒绝相关业务，不编造日期。公网展示前须独立确认数据使用许可。

[采集器与离线测试](scripts/market-data/README.md) · [CLI 与定时配置](docs/product/v0.5.0-market-data-development.md#人工同步-cli)

## 八、API 与前端契约

API 保留 /api/v1。成功返回 code=0、message="success" 与 data，错误包含 HTTP 状态及业务码。JWT 使用 HttpOnly Cookie，写请求检查 Origin，退出持久化撤销，改密使旧令牌版本失效。

P001–P005 只读取本人账户。ID 与股数用十进制字符串，现金两位，市值、成本及盈亏四位，收益率为至少 12 位比例字符串。历史最多查询 366 个自然日，分页默认 20、最大 100。最新估值日期与正式收益快照日期分开返回。

前端用十进制字符串及 BigInt 舍入，仅将图表坐标转为 Number。空值断线，提示保留原始精度。用户或路由切换时取消旧请求并核验身份版本，防止旧响应覆盖新身份。

## 九、测试与验收

写库测试只能连接 TestDatabaseGuard 保护的专用 trade_sim_test。不要在开发库或共享测试库直接运行写测试和性能造数。

~~~bash
mvn clean test
mvn package
node --test frontend/src/utils/*.test.js
python -B -m unittest discover -s scripts/market-data/tests -v
python scripts/phase21_contract.py
~~~

条件测试还依赖合法行情快照目录、help-smoke 开关及 Python。通过和跳过必须分别记录。浏览器使用 dist、同源代理及隔离身份。性能工具绑定专属实例，见 [复现说明](scripts/performance/README.md)。

v0.11.0 已在 MySQL 8.0.46/Java 17 完成 664 项 clean test，失败、错误、跳过均为 0。Node 54/54、行情 Python 15/15、空库工具 10/10，npm/Vite build 及当前与历史 OpenAPI 校验通过。MySQL 8.4.13 的 21 表初始化和带测试 Maven package 均完成，664 项通过，失败、错误、跳过均为 0。面向真实空生产库的注册、认证、资金、证券、委托和撤单接口及 1440/390 Chrome 隧道验收已完成。细节见 [本轮部署验收](docs/testing/v0.11.0-deployment-acceptance.md)与[资源基线](docs/testing/v0.11.0-resource-baseline.md)。

以下为 Phase 6.2 已接受的历史记录。

| 项目 | 历史证据 |
|---|---|
| Java 17 + MySQL 8.0.46 clean test | 658/658，0 失败、错误、跳过 |
| Maven package | 653 通过、5 条件跳过，构建成功 |
| Node / Python | 54/54 与 15/15 |
| 浏览器 | 11 项，含生命周期、快照、刷新和 390px |
| 非空账务 | R1–R23 适用检查零异常 |
| Decimal 独立重放 | 275,967 笔成交，数量、成本、分摊零差异 |

[Phase 6.2](docs/testing/v0.10.0-phase6.2-acceptance.md) · [开发库迁移](docs/testing/v0.10.0-development-migration-acceptance.md) · [安全审核](docs/testing/v0.10.0-security-review.md)

## 十、性能与已知限制

Phase 6.2 使用本机 MySQL 8.0.46、Java 17、640 MiB 堆、Hikari 上限 10 和十万笔历史账户，验证既有 account_id、id 组合索引的有界成本读取。P004 将卖出计数并入既有重放，保留完整账务校验。

特定 8192 行 SQL 批次从约 595 ms 降至 22.8–28.3 ms，属于单条数据库查询测量。默认批次仍为 1024。受控节奏混合流中，重请求实际占比为 12.1% 与 22.1%，普通 P95 为 12.3 ms 与 9.9 ms，窗口内普通及重请求零失败。有限本地样本不代表整体系统提速或 ECS 容量。[性能环境及证据](docs/testing/v0.10.0-phase6.2-performance.md)

- 十万笔成交完整重放仍有较高延迟。
- 大规模递归 R4 SQL 由独立 Decimal 流式重放替代，原 SQL 未执行。
- Vite 存在超过 500 kB 的分块警告。
- 缺可信离线依赖公告库，不能宣称漏洞检查通过。
- 行情、交易日历和未来年份覆盖依赖外部数据源。
- 历史口径未知、缺快照及周期缺失保留空值或降级。
- v0.11.0 仅在回环端口经 SSH 隧道受控云端运行，未开放公网。
- 日线覆盖区间有限，数据源交易日历不含 2027 年。非空历史估值、收益图、T+1 解禁和完整演示账本链尚未验收。
- MySQL 8.4 完整 Maven package、每日备份和独立恢复、MySQL/Docker 重启、应用更新与回退、并发资源测试须按验收文档记录。
- 开放公网前须核对域名及ICP备案、TLS、精确安全组、限流、演示账户管理、异地备份及行情数据权利。见 [公开访问准备](docs/deployment/v0.11.0-public-access-plan.md)。

## 十一、公开部署前的安全待办

落实 HTTPS、Secure Cookie、可信 Origin、登录入口速率限制、数据库最小权限、密钥管理、备份恢复、日志轮转及监控。后端与数据库限制在内网或回环，经反向代理公开入口。禁止将含真实用户、密码哈希或认证记录的开发库备份完整上传公开服务器。

建议从空白生产业务库开始，只导入合法可使用的证券、日历和行情。演示账户及交易通过正式模拟接口创建。变更阿里云计费资源或公开访问配置需另行完成授权与评估。

## 十二、版本演进与文档导航

| 版本 | 已交付重点 |
|---|---|
| v0.11.0 | Docker Compose、MySQL 8.4 LTS、受控 ECS 部署、备份恢复及运维脚本 |
| v0.1.0–v0.4.0 | 用户、前端、开户与资金一致性 |
| v0.5.0 | BaoStock 采集、同步及证券查询 |
| v0.6.0–v0.7.0 | JWT、撤销、密码版本和自选 |
| v0.8.0 | 买入委托与冻结 |
| v0.9.0 | 下一交易日买卖、T+1、持仓及成交 |
| v0.10.0 | 资产管理、估值、快照、收益率及性能优化 |

- [完整 CHANGELOG](CHANGELOG.md)
- [空库初始化](docs/database/v0.10.0-clean-install.md)
- [正式迁移与恢复](docs/database/v0.10.0-development-migration-runbook.md)
- [数据库设计](docs/database/v0.10.0-portfolio-design.md)
- [资产 API](docs/api/v0.10.0-portfolio-api.md)
- [交易操作指南](docs/product/v0.9.0-trading-guide.md)
- [资产前端](docs/product/v0.10.0-portfolio-frontend.md)
- [快照恢复](docs/operations/v0.10.0-portfolio-recovery.md)
- [Phase 6](docs/testing/v0.10.0-phase6-acceptance.md)
- [Phase 6.1](docs/testing/v0.10.0-phase6.1-acceptance.md)
- [Phase 6.2](docs/testing/v0.10.0-phase6.2-acceptance.md)
- [Docker 部署](docs/deployment/v0.11.0-docker-deployment.md)
- [ECS 运维](docs/deployment/v0.11.0-aliyun-ecs.md)
- [备份恢复](docs/deployment/v0.11.0-backup-and-restore.md)
- [升级回退](docs/deployment/v0.11.0-upgrade-and-rollback.md)
- [部署验收](docs/testing/v0.11.0-deployment-acceptance.md)
