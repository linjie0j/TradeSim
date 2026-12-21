# ADR-006 资产估值、成本与收益发布

第四阶段已实现账户级发布。批次建模、触发、锁序和恢复以 [ADR-007](../decisions/ADR-007-snapshot-publication-and-lease.md) 为准。

## 行情与 API

[BaoStock 官方字段表](https://baostock.com/mainContent?file=DailyUpdates.md) 与本地 0.9.4 发行源码相符。1 后复权，2 前复权，3 不复权。CHAR(1) ASCII 区分字符，NULL 代表 UNKNOWN。先停止旧写入任务、排空在途事务并禁止旧版本重新接入，确认数据库增量已生效，再启用配套新写入端。回退前停新端，旧端只可通过改为同步写 NULL 的适配层恢复写入。未经改造的旧端不能与已标记行共存。旧 UPSERT 改价保留原标记的风险已实测，CHECK 无法辨认调用方。

Python 适配层显式传入 adjustflag='3'，SDK 接受该参数时透传。0.9.4 全市场端点仅接收日期，必须逐行校验返回值。缺失、异常和不符时整份临时文件不发布，沿用采集失败处理。历史归档须有真实标记，旧格式缺失由 Java 按拒绝行计数。禁止按请求参数代填。Java 严格解析单字符，核对请求、响应、证券和日期，价格和真实标记在同一 UPSERT 同时替换，日志记录接收、拒绝、过滤与落库数。只有成功同步、交易状态正常、合法 OHLC 且实际为 3 才可正常估值。连续停牌最多回溯 20 个交易日，逐日验证停牌证据，源收盘同样要求 3。缺线、同步失败和未知口径分别返回 BAR_MISSING、SYNC_INCOMPLETE、PRICE_BASIS_UNKNOWN；保留历史行，不将旧价改为新口径。证券更正需定位所有受影响账户及使用该价的停牌回溯日期。

接口采用 ../api/v0.10.0-portfolio-api.openapi.json。原 JWT、本人范围、分页及错误码不变。Position 增加 adjustmentFlag、priceBasis 和 valuationReason。仅 COMPLETE、ESTIMATED 可提供可信价格。UNAVAILABLE 的估值价、市值、浮盈与回报为 null。账户 PARTIAL 和 UNAVAILABLE 保留已知金额与缺价数，完整金额及回报 null。金额字符串按现金两位、成本和市值四位、回报至少十二位，零与 null 严格区分。实时持仓三项细分仍来自一致性读，历史曲线不输出未经证明的细分。

## 15 点串行化

所有交易、资金、冻结释放、解禁、销户和快照写路径先以主键 FOR UPDATE 锁交易账户。统一锁序为账户、资金、按证券排序的持仓、订单、流水和快照。入口必须开启全新事务，禁止在此之前建立 RR 普通读视图。锁返回后另发 SELECT UTC_TIMESTAMP(6) + INTERVAL 8 HOUR，取得上海本地记账时间，所有同事务成交和配套流水共用该值。禁止使用等待锁的语句开始时刻。该时刻不是提交时间。第四阶段封存时需防范数据库时钟回拨，未超过已封存截止点则回滚重试。现有表内以 id 排序，成交和流水由 execution_id 归组，不能跨表比较自增值。不额外建立持仓事件流水。历史时间缺失不得从价格日倒推微秒。

14:59:59 开始，59.900000 获锁记账，15:00 任务等到 15:00:01 提交，随后才建普通读视图，按事件时间包含此笔。提前建视图会漏读，必须丢弃并新开事务。快照先获锁时先确认时钟严格越过截止点，后续写者重新取时必落入下期。重试从账本重建而非累加旧值，按账户、日期、依赖输入版本去重。读取区间为 (前截止, 本截止]，截止瞬间权重零。资金和行情输入版本改变时触发修订，禁止静默保留旧快照。

## 历史证据与待批最小变更

有完整起点且所有新事件具备可靠时间时，可按资金链还原现金两部分、净投入，按成交 ID 回放总股数、余成本及已实现盈亏。市值还需冻结价格、日历和同步证据。旧秒级时间、迟到确认、可变日历或缺失历史来源均可能使精确回放失效，不回造上线前历史。不得以当前持仓行 ID 作为历史身份，清仓重买按账户和证券连续重放。

15:00 的 300 股中 100 冻结，18:30 到期释放，20:00 查询为 300 可卖。若只看成交和资金，两条历史（从未挂单或曾挂后撤）完全相同。订单 create_time、close_time 与 released_at、close_time（销户）只能辅助，未证明锁后时钟，尤其同秒跨界。T+1 使用实际解禁而非计划日期，卖单在冻结至撤销、到期或成交之间保留占用。记录历史日历版本及当时准入证据。

本版不建持仓事件流水。仅在可证时保留三项细分，其他历史行三项同时为空。总量、成本、市值按成交与可信价格回放。当前 P002 不降级。

## 跨日发布

第四阶段按账户增加不可变批次、按日期映射到快照的清单及单行发布指针。唯一输入由父批次、首个受影响日期、账务水位、行情/日历版本及算法版本决定。锁定账户分配批次和 fencing token，按日短事务生成 is_current=0 的候选及明细，关联同批前一日基础。未变化前缀复用旧映射。相同输入优先复用现有候选，按批次日期唯一。D1、D2 完成而 D3 失败时标记失败，读端仍按一次读取的旧指针查完整清单。重试核验依赖摘要后从首个失效日重算。缺周期断链，首个完整正资产重建基线，估算状态沿受影响区间传播。

发布前逐日校验明细与持仓集合和收益依赖，最终短事务确认清单数量和父版本未变，按旧指针和 token 条件更新一行，失败不发布。所有读取及 R15、R17 必须同步改为按发布清单解析版本，不能混读旧 is_current。独立增量已在隔离库执行，证据见第四阶段验收报告。

## 迁移及校验顺序

首次建库在 v0.9.0 之后依次执行 v0.10.0-portfolio.sql、v0.10.0-market-price-basis.sql、v0.10.0-portfolio-constraints.sql，三者均只执行一次。已有前两项的本轮隔离库只执行第三项。DDL 会隐式提交，先备份核对现状，若某步中断应逐表检查，不能盲目重跑。开发库尚未升级，禁止将当前构建指向它启动。

新增 chk_snapshot_complete_pnl 与原金额约束共同要求完整资产和损益非空且恒等式成立。首个回报基线无需收益率。历史持仓三项细分全空才可表示未知，总量仍大于零。停牌估算需显式原因。明细与汇总跨表关系继续由对账和将来的发布门槛验证。租约接管必须递增 token，分日候选和最终指针更新均校验当前 token、租约未过期与父版本，旧 worker 不能发布。旧 is_current 只用于切换前单日读取，迁移后以发布指针为唯一入口，不能合并新旧结果。

正式入口 sql/v0.10.0-portfolio-reconcile.sql，R10 至 R17 按活动清单检查，旧夹具无批次时兼容 is_current。执行时单独建立一致性快照连接，使用脚本设置的除法精度。R12 按 ID 和整数余数重放，R15 以截止点总股数查漏，不要求未知细分为零。配合 sql/v0.10.0-snapshot-reconcile.sql 执行 R18–R21。scripts/phase4_audit.py 另用 Decimal 从实际流水重算。

## 第二阶段设计沿革（历史参考，冲突处以上文为准）
# ADR-006：组合估值与投资收益

- 状态：第二阶段已批准的业务及数据设计，生产实现待后续阶段。
- 日期：2026-12-17。
- 背景基线：TradeSim v0.9.0，MySQL 8/兼容 InnoDB 架构。

## 决策

1. 每个交易日以 Asia/Shanghai 15:00:00.000000 作为账户资产估值截止时点。任务执行可晚于截止，但必须按截止时点之前的已记账事件重建资产，不能用实际运行时刻或未来行情替代。
2. 估值只接受有来源依据的不复权收盘价。BaoStock 0.9.4 原发行源码将 adjustflag='3' 说明为不复权，当前本机归档行也存 3；现有 Java 导入把该字段剥离，不能证明全库旧行。因此未知口径标记 UNKNOWN 并停止该持仓完整估值。本 ADR 和 v0.10 迁移不扩展 security_daily_bar。行情字段扩展需单独提交项目总控审核。
3. 单周期回报采用 Modified Dietz，资金流以正负有符号的 INIT/DEPOSIT/WITHDRAW 账本值入式，按真实事件时刻计算权重。返回比例值，内部至少十二位。严格子周期 TWR 与 XIRR 需要未保存的逐笔即时估值或迭代求根，暂不采用。
4. 净投入本金只按 INIT、外部入金和外部出金重建，允许为零及负数。资产恒等式对账，不存在调整字段。
5. 成本顺序保持 v0.9.0 已实际实现的 trade_execution.id 顺序，部分卖出四位 HALF_UP，清仓全额分配后归零。
6. 新增 allocated_sell_cost。历史 SELL NULL 按迁移时最大 execution.id 水位标识为历史，查询和 R12 按 id 独立重放。新增水位之后 NULL 属缺陷。暂不回填历史数据，不增加成本分配明细表，不提前要求历史写入非空。
7. 快照分账户、日期、revision 追加保存。旧 revision 不覆写；同日期用唯一 current 标记只有一个生效版本。修订和明细在单事务原子发布，失败后原版本继续有效。后续收益率依赖重建。
8. 历史行情停牌估值只接受逐交易日可信停牌证据，最多滞后 20 个交易日。缺行情、行情覆盖不明、日历缺失、价格来源不明和退市分别保留原因；完整总资产不得省略这些持仓后计算。
9. 增加 portfolio_snapshot_run 数据库租约与递增 fencing_token。唯一估值日期键提供多实例幂等，租约过期后旧实例不得发布。不开 Redis，不以 AtomicBoolean 作为分布式协调。

## 考虑过的选择

| 议题 | 选择 | 未选选项与原因 |
|---|---|---|
| 估值截止 | 交易日收盘 15:00 | 自然日结束会把盘后资金流放进无行情的同日末段，并与市场收盘报价语义分离。任务延迟只影响生成时间，不改变估值时点。 |
| 回报率 | Modified Dietz | 初始/净投入比例受充值提现影响且遇零/负净投入失真；严格 TWR 缺逐流量前后估值；XIRR 对资金现金流及回收根不稳定。 |
| 历史 SELL 成本 | 兼容 NULL 并按 execution.id 回放 | 全量回填只有经过历史账务完整性审计才安全；新增表成本过高。水位可区分兼容旧行和新漏值。 |
| 快照版本 | 追加 revision 和原子 current 切换 | 直接 UPDATE 会毁坏历史证据；双有效版本由唯一生成列限制。 |
| 调度协调 | MySQL 日期唯一键、短租约、fencing token | 进程内锁不覆盖多实例；不引入 Redis 等外部系统。 |
| 缺行情 | 有证据才估停牌，否则 unavailable | 将普通缺行推断为停牌会制造虚假价格；以 0 或跳过证券会夸大/低估资产。 |
| 复权字段 | 快照保留实际口径，未知即 UNKNOWN；行情表扩展另审 | 当下调整冻结行情表需要独立审批。全库历史未保留标志，不能以单个原始样本推断全部历史。 |

## 后果

完整资产计算可以复现每个价格时点和来源。行情口径证据缺失会令相关估值为 null，产品在行情追溯机制获准前不能显示声称完整的资产总值。盘后迟到成交不会回写旧日期曲线。Modified Dietz 是现金流加权的区间近似，不宣称逐笔 TWR。

## 代码与源证据

- v0.9.0 成本、订单锁顺序、确认时间和结算事务：src/main/java/com/tradesim/order/service/BuyMatchingWorker.java；src/main/java/com/tradesim/order/mapper/BuyMatchingMapper.java；src/main/java/com/tradesim/fund/service/FundLedgerService.java。
- 执行成本精确 HALF_UP 与清仓归零：src/main/java/com/tradesim/order/service/BuyMatchingWorker.java 的 SELL 分支。
- 价格采集 adjustflag 输出：scripts/market-data/baostock_collector.py。
- 价格解析保留源 adjustflag 但目标落库未带该列：src/main/java/com/tradesim/market/sync/jsonl/DailyBarRecord.java、JsonlRecordParser.java、DailyBarValidator.java、src/main/java/com/tradesim/market/service/MarketDataSyncService.java。
- BaoStock 0.9.4 原发行文件及 adjustflag 默认说明见本机原始 PyPI 发行源码 security/history.py 和 demo/demo_A_stock_k_data.py。本机具体历史包摘要保存在外部测试审计目录，不将包或个人机器路径复制进仓库。
- 现有只读一致性读与账户流水实现：src/main/java/com/tradesim/position/service/PositionQueryService.java、src/main/java/com/tradesim/fund/service/impl/FundServiceImpl.java。

## 实现状态

ADR 记录获准设计，SQL 执行和 OpenAPI 验证属于独立数据库验收结果。这里不意味着 Java 服务、Vue 页面、完整撮合或收益率服务已经通过。
