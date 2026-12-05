# TradeSim 前端

TradeSim v0.2.0 的 Vue 3 前端，用于证券模拟交易系统的用户登录、注册和工作台联调。

## 环境与运行

本地验收使用 Node.js 22.14.0、npm 10.9.2、Vue 3.5.47、Vite 8.4.1、Vue Router 4.6.5、Axios 1.22.0 和 Element Plus 2.14.9。

先按[项目 README](../README.md)初始化 MySQL、配置 `DB_PASSWORD` 并启动 Spring Boot 后端。保持后端在 http://localhost:8080 运行，在 `frontend/` 中运行以下命令。

```bash
npm ci
npm run dev
```

浏览器访问 http://localhost:5173。Vite 将同源的 `/api` 请求转发至本地后端，API 继续使用 `/api/v1`。执行 `npm run build` 可将静态文件构建至 `dist/`。

## 认证与页面

认证使用后端 Servlet HttpSession 和浏览器管理的 HttpOnly `JSESSIONID` Cookie。前端通过 `GET /api/v1/users/me` 获取或恢复身份，在访问受保护路由或回到标签页时重新验证。退出由后端销毁会话。普通网络故障会提示验证失败，并提供重试入口。

| 路径 | 页面 |
|---|---|
| `/login` | 登录 |
| `/register` | 注册 |
| `/home` | 首页与工作台 |
| `/profile` | 只读个人中心与退出入口 |
| `/unavailable` | 身份验证异常提示 |

证券账户、行情、资金、委托和持仓等业务目前尚未开放，下一阶段为 v0.3.0 模拟证券账户。

## 目录

- `src/router/` 负责路由和访问拦截。
- `src/api/` 和 `src/utils/request.js` 负责 API 调用、Axios 配置与错误转换。
- `src/composables/` 负责共享身份状态，`src/layouts/` 和 `src/views/` 对应布局和页面。
- `public/` 存放 Logo 和 Favicon，`vite.config.js` 配置开发代理。

## 公开部署

Vite Proxy 服务于本地开发。公开部署需提供前端路由回退和 API 转发，配置 HTTPS、Secure Cookie、明确的 CORS 凭证规则、登录限流和最小权限数据库账户。接入依赖 Session 的业务写操作前，须落实相应 CSRF 防护。详见[项目安全待办](../README.md#十一公开部署前的安全待办)。
