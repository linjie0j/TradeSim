# ADR-008 · Docker Compose 受控部署

- 状态：实施中
- 日期：2026-12-22

## 背景

v0.10.0 是本地模块化单体。v0.11.0 需要在已有的低内存 Linux 主机上可重复部署 Java 17 后端、Python 行情采集环境、Vue 静态前端和 MySQL 8.4 LTS，同时保留其他项目数据库和宿主机服务。

## 决策

采用 Docker Compose 编排三个长运行服务。Nginx 是唯一 HTTP 入口，并限制为宿主机 IPv4 loopback。Frontend 与 Backend 使用单独网络，Backend 与 MySQL 使用独立 internal network。数据库以命名卷持久化，秘密通过受限文件挂载，不构建进镜像。将 Java 与 Python 放在同一后端容器，复用现有进程生命周期管理。

后端运行镜像以 Temurin 17 Noble 为基础。Collector 使用 `sys.exception()` 与 `BaseException.add_note()` 等 Python 3.11 语法，Ubuntu Noble 提供 Python 3.12。最终镜像同时提供预构建 JAR 和多阶段 Maven 两种路径。

## 资源及安全

容器 CPU、RAM、PIDs、日志和 JVM Heap 均显式有界。健康检查区分后端 readiness 与存活。首次安装将 DDL 初始化从重复部署流程中剥离。应用账号不使用 MySQL root。公网访问保持关闭，受控浏览器使用 SSH 本地隧道。

## 取舍

单主机 Compose 简化现有规模的发布、网络隔离和卷生命周期，不提供高可用编排。Noble 运行层较 Jammy 多下载约 94 MB，但避免兼容 Python 版本不足所需语法的主机端特殊处理。低内存主机不能同时承担多份完整负载，备份恢复与可选测试应错峰。

## 验证

实际镜像、容器、网络、MySQL 8.4 初始化、真实 HTTP 业务验收和隧道 Cookie 已验证。资源数据和待完成的持久化、备份/恢复、发布门槛记录在 v0.11.0 部署验收与资源基线文档。正式公网网站、高可用和公开行情权利不属于本决策。
