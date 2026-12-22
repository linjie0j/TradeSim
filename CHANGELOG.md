# TradeSim 变更记录

# v0.11.0 · 2026-12-22

- 使用 Docker Compose 部署 Vue/Nginx、Spring Boot/Python 和 MySQL 8.4.13。数据库及后端网络隔离，Nginx 只发布到宿主机回环端口。
- 新增 Java/Python Linux 运行镜像、多阶段后端构建、外置持久化秘密、服务健康检查、容器资源界限和受控 SSH 隧道 Profile。
- 新增首次部署、秘密及数据库用户准备、健康状态、脱敏日志、本机备份、隔离恢复、更新和应用回退脚本，以及 Windows 管理入口和每日备份 systemd timer。
- 云端使用独立空数据库按 13 份冻结 SQL 初始化 21 张业务表。官方 CLI 导入证券基础信息、接口实际提供的 2026 年第四季度交易日历和 2026-12-14 至 2026-12-21 日线。
- 更新 OpenAPI 文档、部署架构决策与部署、备份恢复、升级和验收材料。公网入口、公开行情再分发和非空历史演示组合仍需单独准备与审核。

## v0.10.0

### Added

- 新增 P001–P005 本人资产总览、持仓估值、历史资产、已实现盈亏和资产分布接口，沿用 /api/v1、JWT Cookie 与既有错误码。
- Vue 资产管理中心及首页摘要展示可用与冻结资金、市值、成本、已实现与未实现盈亏，提供历史资产及累计收益曲线、持仓估值分页、盈亏明细与分布图。
- 新增 Modified Dietz 日收益率与累计收益率，资金流按锁后数据库记账时间和上海时间 15:00 截止加权。首日基线、缺周期、缺价和非正分母保留空值，不填零。
- 每日资产和持仓快照采用不可变 revision、候选批次、清单与账户发布指针。数据库租约及递增 fencing token 支持幂等、失败恢复、多实例接管和跨日原子发布。

### Changed

- 行情价格与实际 adjustment_flag 一同导入。正常估值使用可信不复权收盘价，连续停牌在完整证据下最多回溯 20 个交易日，旧 NULL 口径保持 UNKNOWN。
- 历史 SELL 按迁移水位兼容成本重放，已持久化卖出分摊成本继续交叉验证，新增成交缺成本不能降级为历史记录。
- 金额、成本和收益率保持十进制字符串，前端精确舍入、空值断线，并在身份切换或路由离开时隔离旧请求。
- Maven、npm、前端显示及有效构建示例统一到 0.10.0，保留 Java 17 编译目标和全部历史版本记录。

### Fixed

- 收益率超出 DECIMAL(24,12) 范围时返回 RETURN_OUT_OF_RANGE，保留资产及盈亏。仅累计收益越界时保留合法日收益，异常累计链停止并允许后续可信正资产重新建基线。
- 补齐估值不足、历史快照缺失、清仓、零资产、现金账户、已销户只读、日历缺口和行情修订的契约及显示处理。
- 快照读取只解析活动发布清单，避免失败候选或部分修订被提前展示。

### Performance

- 利用已有 account_id、id 组合索引有界读取成交，P004 卖出计数合并进成本重放，保留账务核验。默认批次维持 1024。
- Phase 6.2 的本机 Java 17、MySQL 8.0.46 测量中，特定 8192 行 SQL 批次约 595 ms 降至 22.8–28.3 ms。该结果只描述单条 SQL。
- 十万笔历史及混合负载已实测，受控节奏的 12.1% 和 22.1% 重请求窗口均零失败。有限本地结果不构成线上容量承诺，详见[性能报告](docs/testing/v0.10.0-phase6.2-performance.md)。

### Database

- 从 v0.9.0 的 14 张业务表扩展至 21 张，新增快照、水位、租约、批次、清单和发布指针，并增加价格口径、记账时间、卖出分摊成本及收益异常原因字段。
- 正式升级依次使用 portfolio、market-price-basis、portfolio-constraints、snapshot-publication、phase62-return-reasons 五份 v0.10.0 增量。必须备份、验证恢复、核验目标及已完成步骤，不可重复迁移。
- Phase 6.1 收益率 SQL 为历史草案，禁止用于升级。已有历史行情不推定口径，不批量回填旧成交或虚构收益。
- 见[开发库迁移记录](docs/database/v0.10.0-development-migration-runbook.md)与[新环境初始化](docs/database/v0.10.0-clean-install.md)。

### Testing

- Phase 6.2 历史验收为 clean test 658/658、package 653 通过及 5 条件跳过、Node 54/54、Python 15/15、浏览器 11 项和 OpenAPI 契约验证。最终发布 clean test 与 package 均为 658/658、零跳过，另通过空库工具 8 项、21 表初始化及生产构建隔离联调。见[本轮验收](docs/testing/v0.10.0-final-release-acceptance.md)。
- 非空账务 R1–R23 适用检查零异常，独立 Decimal 重放 275,967 笔成交，数量、成本及卖出分摊零差异。超大递归成本 SQL 未执行，明确由流式重放替代。
- 开发库正式迁移完成，并有迁移前后备份、独立 MySQL 8.0.46 恢复及原字段摘要一致证据。

### Known Limitations

- 极端长历史成本重放仍有较高延迟，本地压测不能外推 ECS 容量。
- 外部行情及未来日历可用性、公开行情展示许可均需按目标环境确认。日线模拟不等同于真实交易规则。
- 保留 Vite 大分块警告，可信离线依赖漏洞公告检查为 BLOCKED。
- 当前尚未正式云服务器部署，不提供真实资金或证券交易。

## v0.9.0

- 普通 A 股限价买卖以提交后的下一交易日为目标，可信日线同步后整单模拟撮合。买入从冻结资金结算，卖出冻结股份、净收入入账。
- 新增 T+1 解禁、持仓与成交查询、加权平均成本、零股清仓、买卖前端、异常后原 UUID 手动恢复、销户检查及 R1–R9 对账。
- 升级前停写、检查旧 PENDING 与冻结、备份并验证恢复。依次执行 sql/v0.9.0-trading.sql、sql/v0.9.0-sell-constraints.sql。原件限定测试库，见[迁移说明](docs/database/v0.9.0-trading-design.md#迁移与恢复)。
- 仅模拟普通 A 股，不支持实时、部分成交或真实交易。最低佣金可能阻止低价零股清仓。余额上限可能使卖出等待结算。待确认记录受 sessionStorage 生命周期限制。

## v0.8.0 · 2026-12-12

- 增加 O001–O005 当日限价买入预估、提交、本人委托分页、详情和撤单。暂不产生模拟成交或实际手续费。
- 新增共享 FundLedgerService。资金初始化、转入、转出、委托冻结和解冻统一在调用方事务内记录可用余额及冻结余额快照。
- 新增启动补偿和每分钟到期扫描，单笔 REQUIRES_NEW 处理，并以有界游标避免持续失败的前序委托饿死后续记录。
- 前端新增 /trade 与 /orders，资金流水显示委托链接和冻结快照，待确认提交支持原键人工恢复。
- O002 新增 X-Expected-Account-Id 断言头，防止身份切换竞态下以新身份提交旧请求，冲突返回 409/4012。
- 新增 fund_flow 收尾迁移 sql/v0.8.0-order-finalize.sql。须先执行订单资金增量迁移、更新显式快照写入端并核验严格模式。
- 本机开发库迁移、交易日历同步、Java 17 实际运行和 MySQL 8.0.46 兼容性验证均已 PASS；隔离测试和真实 Chrome 综合验收已完成。其他目标环境仍需按迁移手册执行。Git Commit、Push、Tag 和 GitHub Release 尚未执行。

## v0.7.0 · 2026-12-12

- 个人中心增加改密表单。新密码复用注册规则，改密同时递增持久化令牌版本，所有设备需要重新登录。缺少 `ver` 的旧 JWT 失效。单令牌退出撤销保持有效。
- 增加本人自选分页、状态、加入和移除接口。行情详情与自选列表联动，无需开户，已收藏证券的最新状态可见。
- [增量迁移](docs/database/v0.7.0-user-watchlist.md)已在开发库和测试库完成。MySQL 8.0.46 兼容性实测通过。[最终验收](docs/testing/v0.7.0-final-release-acceptance.md) · [接口](docs/api/v0.7.0-user-watchlist-api.md) · [验收](docs/testing/v0.7.0-acceptance.md)

## v0.6.0

- 登录通过 HttpOnly Cookie 签发固定 30 分钟的 HS256 JWT。账户、资金和证券行情统一使用请求级 JWT 认证，API 路径沿用 `/api/v1`。
- MySQL 按 `jti` 持久化撤销，支持幂等退出，并检查账户实时状态。认证写请求保留 Origin 校验。
- 前端统一处理身份失效，刷新页面通过本人查询恢复登录。资金写操作继续沿用原幂等与人工重试流程。
- 升级使用独立 JWT 撤销表迁移并配置签名密钥。[迁移说明](docs/database/v0.6.0-jwt-revocation-migration.md) · [验收报告](docs/testing/v0.6.0-acceptance.md)
- 发布前通过 Java 17、MySQL 8.0.46 兼容性和 64 项认证与资金回归。开发库完成单表迁移。[最终发布前验收](docs/testing/v0.6.0-final-release-acceptance.md)

## v0.5.0（版本收尾）

- 七个主要开发批次已完成。第五批同步日志、人工入口与调度为 PASS WITH MINOR ISSUES，第六批证券及行情查询 API 和第七批前端联调均为 PASS。[开发进度与验收证据](docs/product/v0.5.0-market-data-development.md)
- Maven 与前端包已统一为 0.5.0，API 继续使用 `/api/v1`。JDK 17 实际运行和 MySQL 8.0.x 实机兼容性仍待发布前验证。[版本收尾审计](docs/testing/v0.5.0-release-readiness-audit.md)

## v0.4.0（本地验收）

- 增加受保护的 `/funds`，支持资金初始化、转入转出、余额和分页流水。首页随真实账户状态提供入口，证券账户页面在销户前查询资金并检查待确认请求。
- 使用十进制字符串和整数分处理金额。按本人账户在 `sessionStorage` 保留待确认请求，主动重放复用原 UUID、金额及类型，确认后刷新最新余额和第一页流水。
- 资金写入由事务、行锁、条件更新和联合唯一键保护。PageHelper 在同一只读事务中查询总数和流水页。
- 前端生产构建、Maven 299 项、旧版 Python HTTP 112 项、资金 Python HTTP 15 项和 Chrome 27 个场景通过。详见 [综合验收](docs/testing/v0.4.0-acceptance.md)。
- Maven、npm 和工作台版本为 0.4.0，API 使用 `/api/v1`。JDK 17、MySQL 8.0 实机兼容性、HTTPS 与 Secure Cookie、登录限流、数据库最小权限及目标库二进制日志配置待验收。

## v0.3.0（本地收尾）

- 增加受保护的 `/account` 页面及首页、侧边栏账户入口。支持开户、查询、改名、销户和只读历史展示。
- 账户写操作完成后查询服务器。参数、身份、冲突及网络异常按实际响应处理，结果未确认时重新查询账户。
- `/api/v1/**` 写请求统一校验可信 Origin。校验失败复用 HTTP 403/1008，Session 认证与现有业务响应继续使用。
- Maven、npm 和工作台版本统一为 0.3.0。API 主版本仍为 `/api/v1`。
- 本地验证通过 `npm run build`、Maven 144/144、隔离 Python HTTP 112/112 和 Chrome 9 组检查。Python 写出报告并以 0 退出；`trade_sim_test` 用户和账户残留均为 0。
- JDK 17 和 MySQL 8.0 实际运行兼容性待验证。公开部署的 HTTPS、Secure Cookie、登录限流和数据库最小权限待落实。

## v0.2.0

### 前端基础与联调

- 在同一仓库新增 Vue 3 前端，提供登录、注册、首页与工作台、只读个人中心和退出确认。
- 新增公共侧边栏、顶部导航、Vue Router 路由管理、Axios 请求与错误处理，以及正式 Logo 和 Favicon。
- 使用 Vite Proxy 联调四条 `/api/v1` 用户接口。身份认证沿用 HttpSession 和 HttpOnly `JSESSIONID` Cookie。
- 支持未登录拦截、认证页跳转、刷新和标签页回访时的身份恢复，以及对网络故障、账户停用和会话失效的提示。
- 未开放的金融业务入口保留明确状态，下一版本为 v0.3.0 模拟证券账户。

### 本地验收

- Chrome 158 实测登录后刷新、直接访问个人中心、已登录访问登录和注册页、标签页回访、网络故障与重试、后端停机和重启、账户停用。独立测试账户已清理。
- 前端 `npm run build` 成功，生成 `frontend/dist/`。Vite 提示主 JavaScript 块超过 500 kB。
- 后端 `.\mvnw.cmd clean test` 成功，84 项通过，失败、异常及跳过均为 0。

公开部署的安全待办见 [README](README.md#十一公开部署前的安全待办)。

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

详见[综合验收报告](docs/testing/v0.8.0-acceptance.md)、[开发库迁移验收](docs/testing/v0.8.0-dev-migration-acceptance.md)、[浏览器最终验收](docs/testing/v0.8.0-browser-final-acceptance.md)和[最终发布前收尾验收](docs/testing/v0.8.0-final-release-acceptance.md)。