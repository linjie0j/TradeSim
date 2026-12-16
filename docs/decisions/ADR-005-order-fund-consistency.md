# ADR-005 · 模拟委托与资金一致性

## v0.9.0 当前决策

v0.8.0 的当日到期模型已由下一交易日模型取代。提交日后下一实际交易日为目标日，当日 15:00 截止撤单。收盘后仅在最新覆盖目标日的 DAILY_BAR 成功时成交或到期。行情不可信时保留 PENDING 和冻结，不因超时释放。旧终态保留 NULL 目标日，旧 PENDING 阻断升级。

以 trade_account 为串行入口，按需锁 fund_account → trade_position → trade_order。提交在账户锁内按账户和 UUID 先查重，复核方向、证券、价格及数量。买入冻结现金，卖出只冻结股份。撤单锁后重读状态及时间。撮合按笔 REQUIRES_NEW、RC，锁后重读，成交唯一键与条件更新共同防重。资金只走 FundLedgerService，买入先扣实际冻结支出再解冻余款，卖出按正净额入账。成交、持仓、解禁登记、资金流水和订单终态原子提交。失败回滚待重试。

解禁按账户 → 持仓 → 解禁记录锁定并复核交易日历和待解禁总量。销户在账户锁内检查余额、待处理订单、持仓、冻结及待解禁。按 execution.id 重放加权成本。对账使用 [R1–R5](../../sql/v0.9.0-position-reconcile.sql) 与 [R6–R9](../../sql/v0.9.0-trade-reconcile.sql)。

---

**历史档案** 以下各节保留 2026-12-12 v0.8.0 设计背景和当时的事务矩阵，仅适用于旧版。

## 决策与不变量

复用同一 MySQL/InnoDB 数据源与事务管理器。账户串行化入口是唯一的 trade_account 行。资金模块拥有记账能力，委托模块持有状态机。不存在独立冻结账户。可用 A、冻结 F 均非负，A+F ≤ 1000000000.00，F 等于本账户全部 PENDING 的初始 frozen_amount 之和，含已到期未处理。每单一条负冻结，终态再有一条等额正解冻。无成交、扣费或本金支出。跨表等式由同一提交、条件更新和[四组对账查询](../../sql/v0.8.0-order-reconcile.sql)验证。

## 锁与传播矩阵

写入口由 Spring 代理开启 REQUIRED、READ_COMMITTED、rollbackFor=Exception，销户明确改为 RC。不得加入隔离不符的外层事务，入口由非事务 Controller 调用，打开事务管理器既有事务校验或以集成测试断言实际隔离。内部资金记账 MANDATORY 同连接，禁止自调用绕过代理、独立提交、异步流水和吞掉异常。到期扫描无事务，逐笔调用另一 Bean 的 REQUIRES_NEW RC。以下 X 代表 FOR UPDATE 或写，S 代表 FOR SHARE，R 代表不加锁的独立语句读，横向按序。认证过滤链在入口前完成。

|操作|证券账户|查重|资金账户|准入|委托|资金写与流水|
|---|---|---|---|---|---|---|
|O002|X by user_id|R account_id+request_id，命中即返回|X by account_id|security S → CN_A 当天 S|INSERT X|已持有的资金行 UPDATE → INSERT 流水|
|O005|X by user_id|无|X，可缺失时先核归属|无|按账户和 id X，复核|终态无写，否则条件转态 → 资金 → 流水|
|到期|无锁扫描后 X by id|无|X|无|同上|同上|
|F001|X|无|X 查存在或插入|无|无|仅首次 INIT|
|F003/F004|X|在资金锁之后查|X 后 R 流水键|无|无|已锁行条件更新 → INSERT 流水|
|销户|X|已 CLOSED 成功|X，允许未初始化|无|PENDING LIMIT 1 FOR UPDATE|检查双零，更新已锁证券账户|
|O001、O003、O004、F005|只读 RR 快照|无|按需 R|按需 R|按需 R|无锁、无写|
|行情导入|无|无|无|独立批次写证券或日历|无|无|

统一业务锁顺序为 trade_account → fund_account → trade_order → fund_flow。O002 在资金后、订单前额外锁定单一证券及当日日历。新单才需准入。由持有证券账户锁起至提交，所有本账户委托增删改都须经过同一入口。查重使用 RC **普通读**，每条语句获取新快照，等待前驱提交后可见其成功记录，不是 FOR UPDATE 当前读，也不提前持有订单锁。关闭 MyBatis 缓存复用（useCache=false、flushCache=TRUE，必要时 statement 级本地缓存）。若以后存在绕开入口的写路径，此证明失效，必须一起整改。不可在拿到资金锁前锁订单，禁止从扫描结果持锁反查账户。

## 提交语句序列

1. 过滤链确认 JWT、ACTIVE 用户、token_version、撤销状态，Controller 取 requireUserId 并严格解析头与请求。用户身份按本次请求认证点确定，遵循 ADR-004 的在途请求语义。不要把账户 ACTIVE 检查前移到重放之前。
2. `SELECT * FROM trade_account WHERE user_id=? FOR UPDATE`，缺失报 2002。`SELECT * FROM trade_order WHERE account_id=? AND request_id=?`。命中比较 security_id、价格 compareTo、数量，异内容报 4009，相同返回当前状态。无需再读取证券和资金。
3. 新键检查 ACTIVE，`SELECT * FROM fund_account WHERE account_id=? FOR UPDATE`，缺失报 2004。`SELECT * FROM security WHERE id=? FOR SHARE`，区分不存在、准入失败，按锁定板块计算。以注入时钟取上海日期 D，`SELECT is_trading_day FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=? FOR SHARE`。缺失或 0 拒绝。交易时段和可用额均须通过。
4. 所有可能等待的上述业务锁已取得后，在 INSERT 前重新取时 t，精确比较本地时间及日期。日期不再是 D 就拒绝本次请求（4002，允许重新提交），不得沿用旧日历。以最后判断为受理点，取整秒向下写 create_time=update_time，expire_time=D 15:00。末秒受理后即使插入或提交跨收盘也有效，提交后由下一轮补偿。锁等待跨午休、收盘或跨日的未受理请求不得插单。应用节点时钟须同步，测试替换 Clock。
5. INSERT trade_order 显式写全部快照、PENDING、close_time=NULL，核对 generated key。随后执行下式，F=冻结前余额，X=正冻结额，使用常量绑定且检查受影响一行。流水 INSERT 带真实前后值和 OF:订单ID。单次提交后才返回成功。

```sql
UPDATE fund_account
SET available_balance=available_balance-:x, frozen_balance=frozen_balance+:x
WHERE account_id=:a AND :x>0 AND available_balance>=:x;

-- 释放时执行下面两句，再插入 OU:订单ID 的正流水
UPDATE trade_order SET status=:terminal, close_time=:t, update_time=:t
WHERE account_id=:a AND id=:id AND status='PENDING'
  AND ((:terminal='CANCELED' AND expire_time>:t)
    OR (:terminal='EXPIRED' AND expire_time<=:t));
UPDATE fund_account
SET available_balance=available_balance+:x, frozen_balance=frozen_balance-:x
WHERE account_id=:a AND :x>0 AND frozen_balance>=:x;
```

常规 F003 继续在 SQL 检查 A+F+转入≤上限，F004 检查 A≥转出。不能把普通转出当冻结，也不能通过调用 deposit 解冻。普通流水记录 F→F。锁内按流水写前余额构造两个分量，禁止依赖 UPDATE 赋值次序推算另一列。任一 INSERT、UPDATE 行数或生成键异常、重复流水、状态和金额矛盾均抛错回滚，异常在代理外转换。唯一键冲突先完全回滚，新事务按同键重新核对，禁止把所有 1062 都当重放成功。

## 撤单、到期与销户

- 用户按 user_id 锁证券账户，任务按扫描账户 id 加锁。锁资金后 `SELECT * FROM trade_order WHERE account_id=? AND id=? FOR UPDATE`，重核归属。不对他人 ID 暴露资金缺失信息。无匹配报 4007 或任务跳过。终态直接返回，任务跳过。PENDING 缺资金账户属于账务异常，报警并回滚。
- 锁后取同一 t。用户在 t<expire_time 取 CANCELED，否则取 EXPIRED。任务仅处理 t≥expire_time。按前述 SQL 先条件转换再解冻初始快照，最后 INSERT 解冻流水。条件更新为 0 必须复读确认原终态才可按幂等成功，仍冲突报 4008。未完成解冻就不能提交状态。释放不依赖用户状态、证券、日历或采集。终态后不再触碰余额。
- 销户先锁本人账户及资金，再 `SELECT id FROM trade_order WHERE account_id=? AND status='PENDING' LIMIT 1 FOR UPDATE`，存在报 4010。其余按 v0.7 检查余额双零（从未初始化视为无资金），非零报 2007。`UPDATE trade_account SET status='CLOSED',close_time=CURRENT_TIMESTAMP WHERE user_id=? AND status='ACTIVE'`。竞争者只能看到先提交的一方，历史保留。

## 扫描与恢复

启动 ApplicationReadyEvent 后及每分钟运行，同实例使用同一串行执行器防重叠。首批取固定 cutoff，不加 FOR UPDATE，不开启跨批事务。

```sql
SELECT account_id,id,expire_time FROM trade_order
WHERE status='PENDING' AND expire_time<=:cutoff
  AND (expire_time>:lastTime OR (expire_time=:lastTime AND id>:lastId))
ORDER BY expire_time,id LIMIT 100;
```

首批省略游标条件。每次最多 10 批，遍历一行就推进到该行的 (expire_time,id)，包括失败记录。时间预算到达时保留本实例游标与截止点，下次续扫，扫尽再回卷并更新 cutoff。不要以最后一条成功记录或 OFFSET 前进。单笔有锁等待与事务超时，错误在事务外记录订单 ID、失败次数、耗时并告警，下一轮回卷重试。实例重启从头扫描，多个实例重复候选由行锁、条件转换、唯一流水裁决。过载看最老未处理时长、失败数与吞吐，勿因首批坏单饿死后续记录。

## 竞争与失败策略

外键检查可能对 trade_account、security、fund_account 和复合父键取共享锁，父行已按顺序持有或由本事务插入。行情导入 REQUIRES_NEW 批写，先提交的状态由锁定读看到，后到的证券或日历更新等委托提交。行情不反查账户。避免一个订单持有多只证券，不在事务里请求外部服务。不同账户仍可能因二级索引、唯一键和外键等待或死锁。1213/1205 先回滚整个事务，代理外有限退避，最多重试两次且每次重取锁、时间和状态，始终同键。提交结果未知按原键恢复，释放按状态恢复。死锁耗尽走现有异常映射，不吞错或补写“成功”流水。


## 实现记录与差异

账户与资金串行化经真实 InnoDB 集成测试验证。O002 由 `OrderService.submit` 使用 REQUIRED / READ_COMMITTED，先按认证用户锁唯一证券账户，普通读当前幂等键，再锁资金账户与证券、交易日历。服务在所有等待锁之后重新取上海时钟，订单、冻结余额和流水在同一事务中提交。查询使用只读 REPEATABLE_READ。`FundLedgerService` 的 MANDATORY 传播验证调用方确实持有业务事务。撤单使用 READ_COMMITTED，自动到期经代理调用 `OrderReleaseService.expire` 的 REQUIRES_NEW。

O002 增加必填 `X-Expected-Account-Id` 与冻结设计相比属于兼容性调整。服务端先锁 JWT 本人的证券账户，然后比较该请求头，永不据此指定或读取另一账户。4012/409 表示提交期间本人证券账户断言不一致。前端将账户 ID 随 UUID 一起持久化并在人工恢复时重用原值。全链路由 `OrderIntegrationTest.httpContractAndLostResponseIdentityChange` 与真实 Chrome 响应丢失场景覆盖。

数据库收尾从候选的一次增量操作中拆出 `sql/v0.8.0-order-finalize.sql`。资金列适配与移除默认值分阶段进行，以避免旧写入在收尾后静默补零。服务端新委托准备检查同时要求两个冻结列无默认值且严格 SQL mode 生效。该检查不影响历史幂等重放。具体部署和受限回退步骤见数据库设计。

到期任务使用 Servlet 应用独立扫描任务和 `AtomicBoolean` 防重叠，每轮最多 10 批、每批最多 100 笔。候选游标对失败行同样前进，避免首屏坏数据饿死后续订单。启动补偿在 `ApplicationReadyEvent` 调用，由 Spring 代理分别开启单笔事务。浏览器验收使用隔离测试 profile 启动服务，真实重启后确认一笔待到期委托已转换并解冻。

当前实现未扩展到卖出、成交、持仓、清算、Redis、消息队列或分布式调度。这些功能仍按业务范围后续单独设计。
