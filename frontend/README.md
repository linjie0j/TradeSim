# TradeSim 前端

Vue 3 前端 v0.7.0 支持用户注册、登录、个人中心改密、模拟证券账户、资金管理、证券行情和自选。改密后清除内存身份并返回登录页。确认密码只用于本地校验，密码不会写入浏览器存储。

## 环境与运行

本地验收使用 Node.js 22.14.0、npm 10.9.2、Vue 3.5.47、Vite 8.4.1、Vue Router 4.6.5、Axios 1.22.0 和 Element Plus 2.14.9。

先按[项目 README](../README.md)初始化 MySQL、完成目标库迁移，配置 `DB_PASSWORD` 与 `TRADESIM_JWT_SECRET` 并启动 Spring Boot 后端。开发库尚未获批迁移时仅使用隔离测试服务。保持后端在 http://localhost:8080 运行，在 `frontend/` 中运行以下命令。

```bash
npm ci
npm run dev
```

浏览器访问 http://localhost:5173。Vite 将同源的 `/api` 请求转发至本地后端，API 继续使用 `/api/v1`。证券行情前端通过 S001–S004 GET 接口获取真实开发库数据，列表由后端分页。执行 `npm run build` 可将静态文件构建至 `dist/`。Vite 转发浏览器原始 Origin。浏览器写操作验收时，将 `TRADESIM_VITE_API_TARGET` 指向已确认连接 `trade_sim_test` 的专用回环后端。

## 认证与页面

浏览器通过 HttpOnly `TRADESIM_ACCESS_TOKEN` Cookie 发送 JWT。前端调用 `GET /api/v1/users/me` 恢复或验证身份。Axios 统一处理保护接口的 401，失效后返回登录页。确认退出时由后端先持久化撤销，随后清除 Cookie。验证遇到网络故障时提供重试入口。

| 路径 | 页面 |
|---|---|
| `/login` | 登录 |
| `/register` | 注册 |
| `/home` | 首页与工作台 |
| `/account` | 模拟证券账户，支持开户、查询、改名、销户和历史查看 |
| `/funds` | 资金初始化、模拟转入转出、余额、分页流水及待确认请求恢复 |
| `/profile` | 基本资料、修改密码与退出入口 |
| `/watchlist` | 自选分页、详情和移除 |
| `/market` | 服务端分页证券列表、代码/名称搜索、交易所与板块筛选 |
| `/market/:securityId` | 证券详情、自选状态与增删、最新行情、日期范围内日 K 线与历史行情表格 |
| `/unavailable` | 身份验证异常提示 |

首页根据本人账户及资金状态提供开户、初始化、资金管理和历史查询入口。证券行情列表已开放，委托和持仓入口仍处于禁用状态。

资金页按真实用户 ID 和证券账户 ID 将待确认业务存入本标签页的 `sessionStorage`。结果未知时可回到原账户用原 UUID、金额和操作类型主动重试。确认成功后通过 F002 和 F005 获取实际余额及流水。同一浏览器的标签页共享认证 Cookie，身份查询和资金写入分别使用独立 HTTP 请求。

销户前核对资金状态和待确认记录。账户可在未初始化或可用与冻结资金均为零时申请销户，最终由 A004 判定。

## 本地测试

在 frontend 目录执行 `node --test src/utils/*.test.js` 和 `npm run build`。浏览器写入验收仅使用隔离测试用户，避免在开发库创建或变更业务记录。见[本轮验收记录](../docs/testing/v0.7.0-acceptance.md)。

## 目录

- `src/router/` 负责路由和访问拦截。
- `src/api/` 和 `src/utils/request.js` 负责 API 调用、Axios 配置与错误转换。
- `src/composables/` 管理身份、账户与资金查询状态，`src/layouts/` 和 `src/views/` 对应布局和页面。
- `public/` 存放 Logo 和 Favicon，`vite.config.js` 配置开发代理。

## 公开部署

Vite Proxy 服务于本地开发。公开部署需提供前端路由回退和 API 转发，配置 HTTPS、Secure Cookie、明确的 CORS 凭证规则、登录限流和最小权限数据库账户。按正式前端地址配置后端 Origin 白名单。详见[项目安全待办](../README.md#十一公开部署前的安全待办)。
