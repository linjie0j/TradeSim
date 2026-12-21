# ADR-007 账户级快照发布与日期租约

## 决策

扩展 ADR-005、006。先应用三个已冻结的 v0.10.0 增量，再单次执行 sql/v0.10.0-snapshot-publication.sql。DDL 隐式提交，遇错按 SHOW CREATE 和迁移记录逐项确认，不能盲目重跑。新表均为 InnoDB、utf8mb4，历史引用默认 RESTRICT。

| 对象 | 保证 |
|---|---|
| portfolio_snapshot_run | 复用唯一估值日期、owner、过期时间、token、游标与计数。增补微秒心跳和非终态时间检查 |
| portfolio_snapshot_batch | 主键 ID，父批次和账户复合外键，绑定任务。按账户、父键、摘要唯一。检查日期、计数、正 token 和状态时间 |
| portfolio_snapshot_batch_item | 批次、估值日主键。复合外键验证批次归属及快照账户和日期。每天保存链式输入摘要 |
| portfolio_snapshot_pointer | 账户主键，版本为正。复合外键和常量状态只准引用本人 PUBLISHED 批次 |
| account_asset_snapshot | 追加两个收益估算标记。保留原 revision、supersedes、basis 和约束。跨日任务由批次关联 run，单日 snapshot_run_id 可空 |

P001 和 P003 共用指针到平铺清单的查询，不遍历父链。历史 is_current 仅兼容无批次旧夹具对账，所有新候选均为 0。上线前如有旧快照须先按账本构建并验收首批指针。外键不能证明状态转换、不可变和清单无遗漏，业务写入只允许 BUILDING 到 PUBLISHED，按旧指针条件更新并检查行数。不得绕过服务手改发布数据。

## 边界与冲突

交易路径沿用 trade_account → fund_account → 按证券排序的 trade_position → trade_order → trade_execution 及配套流水。快照屏障单独提交。生成与发布事务只按需获取 trade_account → run → batch → pointer。领取、续约、进度独立完成，不持任务锁反向等待账户。重建入口禁止外层事务，内部使用 TransactionTemplate REQUIRES_NEW，无同类代理调用依赖。查询保持只读 RR。没有网络采集、Python 或外部行情请求参与写事务。

首遍按账户、日历、事件、成交、成本、价格来源与内容、历史状态、收益及算法版本生成 SHA-256 链，账户与父指针额外约束批次身份。排除执行时刻及临时任务号。相同有效输入直接结束。第二遍按日期短事务复用不变前缀，或追加通过前一个物理 revision 追溯的汇总和明细，同事务写清单并增加完成数。断点重试重新取得所有权，核对摘要后复用候选。第三遍重新读输入，按账本逐项核实明细、汇总、前日 ID 和收益。最后事务再次检查账户、父指针、租约、计数、映射数和条件更新，切换后再次续约，任一失败全事务回滚。

每遍按日期推进同一账本，日历分 90 天，证券每组最多 256 个。没有跨日长写事务或可失效的历史检查点。平铺清单的空间随发布次数及历史长度增长。首次或修订执行三遍，未变化的周期扫描仍需一遍。最后的输入复核与指针提交之间没有全市场锁，若外部直接并发改写已经复核过的行情，下一次扫描会识别新输入并修订。原子性适用于整户清单，不保证所有账户在同一市场版本上同时发布。

## 运行与停用

- tradesim.snapshot.enabled 默认 false，显式启用后监听 ApplicationReadyEvent，并按上海时间 cron 扫描。tradesim.snapshot.cron 默认 0 */15 * * * *。补偿先处理一个中断的旧日期，再处理最近已收盘交易日。内部 scan 与 rebuild 是修订入口，普通 HTTP 没有管理端点。
- tradesim.snapshot.page-size 默认 100，pages 默认 10。游标按账户主键持久化，失败或未就绪也推进，扫完回到 0。每轮新扫描重置本轮计数，崩溃重试可重复处理尚未写游标的页。单户异常不拖住后续账户。死锁或锁超时本次不原地重试，下一轮新事务再试。
- tradesim.snapshot.lease-seconds 默认 90。数据库 NOW 判定租约，领取递增 fencing_token。实例 UUID、任务号、token、RUNNING 和时效共同保护写入。进程消失后新实例等租约到期再接管。单次工作超过租期会失去发布资格。
- tradesim.snapshot.wait-hours 默认 36。目标交易日同步未成功或日历尾部缺证据时先 WAITING_DATA，超时记录 FAILED 和警告，监听日志及任务 error_summary。账务不一致需核对原始证据，不能填平缺口。成功但不可估值的证券可发布不完整结果。
- 停用时所有实例设置 enabled=false，安排滚动重启并确认旧进程已退出，检查 RUNNING 和 lease_expires_at。保留候选、任务和水位，不手动清空 token。重新启用后自动补偿。没有修改系统时钟、MySQL 全局配置或增加外部调度组件。
