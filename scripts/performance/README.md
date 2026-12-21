# TradeSim v0.10.0 本机性能实验

仅限 Windows 本机回环，所有命令从仓库根目录执行。需要 PowerShell 7、Python 3.13（PyMySQL、jsonschema、openapi-spec-validator）、Temurin 17、Maven 3.9.16、Node 22、Playwright 与本机 Chrome。压测工具为 Apache JMeter 5.6.3 二进制包，无插件。下载后先比对 Apache 同名 .sha512，解压到库外。使用独立空目录，禁止覆盖已有证据。**不要使用 python -O**。端口冲突或身份不符即停。

## 一次性实验目录

lab.py 将 P6_HOME 严格绑定 C:/Temp/tradesim_p6。当前目录内是本轮证据，复验时先将旧证据归档到独立受保护位置，使用新的空目录。仅本机账号应能读写。旧结构来源为 C:/Temp/tradesim_v010/trade_sim_test.pre-v010.sql，只提取 14 条 CREATE TABLE，按外键依赖创建，遇到非预期结构不要继续。任何备份、密码、原始夹具、截图和 JTL 都不得进入仓库。

```powershell
$env:P6_HOME='C:/Temp/tradesim_p6'
$e=$env:P6_HOME
$env:P6_BIN="$env:TEMP/TradeSimStage7/mysql8046/extract/mysql-8.0.46-winx64/bin"
$env:JAVA_HOME="$env:TEMP/TradeSimStage7/jdk17/extract/jdk-17.0.21.1+2"
$env:PATH="$env:JAVA_HOME/bin;$env:PATH"
$env:PYTHONUTF8='1'
$env:PYTHONPATH='C:/Temp/tradesim_v010/python-libs;scripts/market-data;scripts/performance'
$env:TRADESIM_PYTHON_EXECUTABLE=(Get-Command python).Source
$env:TS_PLAYWRIGHT="$env:TEMP/TradeSimStage7/playwright-runtime/node_modules/playwright"
$env:P5_DIR=$e
python scripts/performance/lab.py 11973
python scripts/performance/lab.py 11972
```

每一步检查退出码。脚本生成实例专用随机口令，使用 --no-defaults、独立数据目录和端口，仅绑定 127.0.0.1，禁用 X Plugin。11972 只服务 trade_sim_test，11973 为 trade_sim_perf 和演练库。每个 Python 连接核对实例 UUID、路径、端口、版本、数据库、外键、唯一键及跨库引用。Java 启动入口固定回环 JDBC 和 11974，物理连接进入池前核验同一组条件，每次借出再确认 URL 和 catalog。测试时钟仅在 PerformanceLab 中设为 2026-12-21 10:00 上海时间。请勿把这个辅助类移入应用扫描路径。

## 构建、采样与数据准备

```powershell
$env:TRADESIM_TEST_DB_PORT='11972'
$env:DB_PASSWORD=Get-Content "$e/pass11972" -Raw
$env:SPRING_DATASOURCE_HIKARI_MINIMUMIDLE='0'
$env:SPRING_DATASOURCE_HIKARI_IDLETIMEOUT='15000'
$env:JAVA_TOOL_OPTIONS='-Dspring.test.context.cache.maxSize=3 -Xmx640m -XX:ActiveProcessorCount=5'
$snap="$env:TEMP/TradeSimBaoStockStage2/20261208-185524225/data"
$opts=@('-o','-Dfile.encoding=UTF-8',"-Dtradesim.market-data.snapshot=$snap",'-Dtradesim.market-data.help-smoke=true','-Dsnapshot.audit=true')
Push-Location frontend
npm run build
Pop-Location
$env:P6_CAPTURE='1'
mvn @opts "-Dtest=PortfolioBrowserIT" test
$env:P6_CAPTURE='0'
python scripts/performance/seed.py start
python scripts/performance/seed.py clone 1 99
python scripts/performance/seed.py check
python scripts/performance/seed.py clone 100 1099
python scripts/performance/seed.py check
python scripts/performance/history.py
python scripts/performance/large.py
python scripts/performance/seed.py check
```

启用捕获只在受保护的 11972 合成样本上生成 reference.json，含测试登录哈希，按私有材料处理。start 回读逐字段核验。克隆用 1000000 步长重映射实体与流水引用，先父记录后子记录。history 构建 1–500 证券组合、千至十万成交账户，买 100 股限价 0.10、成交 0.09、费用 5、差额 1，卖 0.11 扣 5 后净收 6，分摊 14。large 生成高频等额进出和独立的固定价格长期估值面板，其中 940 个工作日从 2026-12-23 起，500 只证券，面板只用于测量表规模。不得将这些批量记录用作正式历史服务生成证据。

## 压测执行

在全量编译完成、target/surefire-reports 存在时，另开继承上述本地路径的终端。运行应用或 JMeter 前清除本终端的 JAVA_TOOL_OPTIONS，以使用脚本指定堆大小。不要在当前实例受测时清除 target。应用终端执行 `python scripts/performance/launch.py 10 first`，核查 first.log 中 READY 和 app.pid。独立监控终端运行 `python scripts/performance/monitor.py`，可用 `jcmd <核对过的应用PID> JFR.start settings=profile duration=70s filename=<库外路径>`。另一个终端依次执行下列命令。

```powershell
python scripts/performance/probe.py
python scripts/performance/bench.py smoke
python scripts/performance/plans.py
python scripts/performance/suite.py
python scripts/performance/campaign.py
python scripts/performance/results.py
```

suite 使用 local.jmx 和 http.groovy，以独立 JVM 非 GUI 发出 HTTP，脚本固定目标与允许路由。login 为准备样本，Cookie 线程私有。时间窗从首条 JTL 起去掉 ramp 和预热，按开始时刻归窗。响应需 2xx 且 code=0，预估还要求 canSubmit。报告保留失败。写入 delta 是包括预热在内的数据库提交变化，与整段成功样本核对，不能把其中的预热事务计入正式窗口。mixed 周期为 20 步。soak 每请求前等待 600 ms。监测宿主机可用内存、连接等待和错误率，持续饱和暂停升压。不要在相同标识下覆盖 JTL。

campaign 只在 soak 已经成功且第一台实验应用仍运行时使用，触发文件 stop 仅由本次 PerformanceLab 读取。它重启受控进程，对比池大小、执行高并发同键和跨进程重放、长历史及分页矩阵。在新目录生成 Dashboard 可用 `java -jar "$e/apache-jmeter-5.6.3/bin/ApacheJMeter.jar" -g "$e/soak.jtl" -o "$e/dashboard" -j "$e/dashboard.log"`。Dashboard 含预热，正式统计以 results.csv 为准。chrome.mjs 的单独执行需保证 5173 空闲、应用在 11974 且 dist 可用。执行 `node scripts/performance/chrome.mjs 结果名`。

## 专项与清理

- 使用前述 Maven 参数分别执行 clean test、package、-Dtest=PortfolioLifecycleIT test、-Dtest=PortfolioBrowserIT test、-Dtest=SnapshotProcessIT test。PhaseSixHistoryTest 加 -Dsnapshot.window.benchmark=true 可重复比较 251 日逐日与分段查询。dietz.py 应与 src/test/resources/dietz-boundary.csv 一致。
- 迁移专项需将 v0.9.0 HEAD 的 pom.xml、src/main 导出至库外 old，并在 old 中离线构建旧 JAR，仓库 target 下准备新 JAR。只在空白的专属实例执行 migration.py init 和 migration.py rehearse。程序会新建演练库，并仅在每次从本轮备份成功新建的 ts6_rollback 上执行故障注入与定向重建。不能在共享实例运行。
- 结束后在无写入时重新运行 seed.py check，核查 11972 精确行数与历史水位。核验两个实例 PID、UUID、路径和监听，停止本轮服务，正常关闭专用 MySQL。仅清理经核验的本轮数据目录与临时凭据。保留受保护的证据和汇总，绝不操作系统 MySQL、开发库或旧备份。

### 长历史与修订

在 campaign 完成、11974 无监听后运行 python scripts/performance/rebuild.py。仅运行一次，要求 H 三个账户尚无发布指针。程序调用正式 SnapshotPublication，先构建、重复、补价、复核，再验证重放和复核窗口的行情修订与相同 UPSERT，最后用延伸日历验证修订。会补入 500000 号合成证券的缺价数据，只能在此脚本生成的 11973 性能库上运行。再次执行 seed.py check，将完整输出保存为库外 finalaudit，检查最后一个对账语句及全部命中。原回归库和性能库分别使用 shutdown.py 11972、shutdown.py 11973 进行身份核验与正常停机。旧非空演练库可在停机前执行 migration.py legacy 复核历史 SELL 路径。

### 复验边界

使用本轮固定日历时，数据库时钟必须真实超过 2026-12-20 上海时间 15:00。禁止改系统时钟。双时钟中任一未到截止，HistoryReplay 即返回等待。日历窗口专项只在历史初建、补价和三轮冲突验证成功后运行。若此前已经完成这些步骤、尚未进入日历写入，可使用 rebuild.py calendar 单独复验日历。
当 v0.9.0-position 的 R4 递归查询出现明显磁盘临时表开销，可以改用 python scripts/performance/seed.py check --stream。只有明确匹配 final_cost 的第四段改由 stream.py 的 Decimal 单次有序扫描复验，其余查询照常执行。确保运行期间数据静止。不要以脚本打印了若干行作为成功，须检查退出状态、末段结果和每条异常数。随后运行 charts.py 从 results.csv 绘制阶梯与每分钟趋势。
# Phase 6.1 普通账户和长历史混合访问

本轮证据使用独立目录 `C:/Temp/tradesim_p61`。沿用上文 JDBC 守卫，先确认 11972–11974 无监听。`lab.py` 的白名单明确允许两个阶段的根目录，每个连接仍核对实例 UUID、实际数据目录、端口、版本和库名。沿用上文 Java、MySQL、Python、本机归档路径，将 `P6_HOME`、`P5_DIR` 指向新目录。原 Phase 6 合成 `reference.json` 只在库外复制，内含测试身份哈希。

运行 `python scripts/performance/lab.py 11973` 创建隔离性能库。从仓库根目录使用 Python 标准输入执行下列脚本体。

```python
from seed import *
from history import make, row

start()
clone(20, 69)
insert('security', [row('security', id=500000, code='605000')])
for day, price in [('2026-12-11', '0.09'), ('2026-12-15', '0.11'), ('2026-12-18', '0.10')]:
    insert('security_daily_bar', [row('security_daily_bar', security_id=500000, trade_date=day,
           open_price=price, high_price=price, low_price=price, close_price=price)])
make(100000, 1207, 1, True)
stats()
```

用上文的 Hikari 10 连接与 640 MiB JVM 堆配置启动应用，核对 READY。用独立终端启动监控与压测。

```powershell
python scripts/performance/launch.py 10 phase61
python scripts/performance/monitor.py
python scripts/performance/mixed61.py
```

`mixed61.py` 使用旧目录已验证的 JMeter 5.6.3，仅发回环只读业务请求。每线程分别登录所用类别，普通用户按线程分配，历史访问共用十万笔成交账户。混合比例按线程内访问序列定义，正式窗口的实测比例以 JTL 为准。每次 8 秒热身、20 秒记分，请求间隔 30 毫秒。每档结束后使用普通身份依次验证资金余额、持仓、委托和资产摘要恢复。发现采样或恢复错误时停止该场景升压并保留证据。结束后再独立执行账本和快照对账。


汇总与收尾时先停止发压，退出 JMeter 后执行下列命令。单独核对 finalaudit 各段均为零差异，长历史原 R4 应明确标为未执行，Decimal 重放必须成功。若有异常，保留实例排查。对账成功且 11972 全部回归结束后再执行停机命令。

~~~powershell
python scripts/performance/seed.py check --stream > "$env:P6_HOME/finalaudit"
# 确认退出码与对账内容后，通知专用应用和监控退出
New-Item -ItemType File -Path "$env:P6_HOME/stop"
# 等待监控及应用关闭后
python scripts/performance/summarize61.py $env:P6_HOME
python scripts/performance/shutdown.py 11973
python scripts/performance/shutdown.py 11972
~~~

汇总保留原 JTL，mixed-summary.json 包含正式窗口及全段，unmatched-jtl.json 单列缺少结果 JSON 的完整 JTL。复验应使用新目录中的独立证据，避免覆盖旧结果。连接池样本约 1 秒一次，MySQL 约 4 秒一次。脚本仅在 Phase 6.1 专属目录预期 11973 恰有 trade_sim_perf 一个业务库，原 Phase 6 演练库集合不变。
