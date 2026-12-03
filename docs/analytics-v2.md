# 采购分析 v2

新增只读接口：

- `/api/v2/intelligence/replenishment`
- `/api/v2/intelligence/replenishment/{partId}`
- `/api/v2/intelligence/supplier-risks`
- `/api/v2/intelligence/order-anomalies`
- `/api/v2/control-tower/reconciliation`

参数 `page=1&size=20&q=关键词&level=HIGH`；默认每页 20、最大 100。level 对补货/风险/异常是 HIGH/MEDIUM/LOW，对对账是 MATCHED/WAITING/DISCREPANCY。非法页码、过大页数或筛选返回 422。仍使用 ERP 登录和读取权限，不允许匿名查询。

响应包含 `items,total,page,size,summary,generatedAt,calculationVersion`，汇总是筛选后的完整集合，不是当前页合计。SQL 在数据库内完成事实聚合、全局评分排序，再分页；应用每次只读取汇总与当前页，不按条目循环查 SQL。金额和容差保持原业务语义，稳定排序以主键兜底。

补货 v2 使用 `replenishment-net-v1`。ERP「智能补货」列表和助手的物料详情使用同一个计算。详情返回 404 表示没有该物料的可用库存记录。旧 `/api/intelligence/replenishment` 保留采购量估算口径。

- **耗用来源**。近 180 个完整自然日中，若有效出库分布在至少 3 天且最早记录距基准日至少 30 天，以首条有效出库至基准日前的出库量除以覆盖天数。此前没有留存的数据不作为零耗用。记录不足时回退近 180 天已入库订单采购量代理；无采购历史时使用 `max(1,安全库存/30)`。详情的 `demandSource`、`demandBasis` 和 `observedOutboundDays` 说明来源与样本。基准日尚未结束，当日出库已反映在当前库存。
- **在途来源**。只计算已审核或采购中订单的有效明细，并从订购数量中扣除截至基准时刻已经入库的各批实收数量。剩余数量在预计交货日计入预测余额。逾期、无预计日期单独标记为待核实，预测期后的数量单列。待审核、取消及已入库的订单不计入在途。每批收货在同一事务中增加实物库存并减少在途，收齐后转为已入库。历史整单收货仍按原有规则处理，仅补录旧式收货单据不变更库存。
- **日期和数量**。按标准交期加 30 天投影，最多 365 天，基准日只计可能当日到货的在途量，从次日开始扣预计耗用。逐日余额低于安全库存或零时记录首次日期。以标准交期起预测期内最大的安全库存净缺口向上按 MOQ 取整，常规交期前的缺口单列，方便核对在途或加急。超出 365 天的交期无法在预测期内形成常规采购到货。预测依赖预计交货日和平均耗用。
- **接口字段**。列表仍按全局风险评分、预计缺货时间、物料 ID 排序和分页，保留原补货字段。新增基准日、`horizonDays`、首次缺货和低于安全库存的日期、有效/逾期/无日期/预测期后在途数量。只有详情返回 `timeline`，每行记录日期、预计到货、预计耗用和日末余额。详情的日期和来源与列表使用同一规则。

供应商及异常分析沿用既有五维权重和信号。多条物流使用最新 ID 的确定性记录。三单匹配使用订单的累计实收量和金额，部分收货显示待收齐，收齐后按原有金额容差 1.00 元核验。

旧 `/api/intelligence/*` 和 `/api/control-tower/reconciliation` 保留小集合完整兼容，默认最多 1000 条（`CHIP_ANALYTICS_LEGACY_MAX_ITEMS` 限 1–10000），不静默截断；超限返回 409 `LEGACY_ANALYTICS_LIMIT` 和 v2 successor/Link/Deprecation。兼容响应附 migration 信息。摘要和结果各查询一次，不再按页反复重聚合。portal 已迁移到 v2。完整行为和迁移见 [问题处理与恢复](procurement-recovery.md)。

隔离基准：

```powershell
..\ChipChain-Procurement-Agent\.venv\Scripts\python.exe scripts/run_mysql_tests.py --benchmark -Dtest=AnalyticsBenchmarkMysqlTest
```

报告写入 `docs/analytics-benchmark.json`，对照既有索引和新增索引，记录 1 万/10 万订单、固定主数据、首次应用调用、5 个独立新 JVM 的首次查询 P50/P95、5 次同 JVM 热查询 P50/P95、查询次数、实际读取的结果行、峰值 JVM 堆和 EXPLAIN/EXPLAIN ANALYZE。`coldP50Ms/coldP95Ms` 专指新 JVM 内的第一次查询，不包含 JVM/服务启动时间；共享 MySQL 缓存没有被清空，所以不是物理冷库。5 个样本也不足以推断线上 P95。

本次结果证明应用侧返回行和查询次数有界，未证明扫描成本不随历史增长。执行计划显示仍需数据库聚合历史；新增 `purchase_order(deleted,status,order_time,id)` 支持完成状态和时间窗口过滤，既有主外键及明细索引保留。多个候选覆盖索引在本机对照中没有稳定收益，因此不纳入迁移；不宣称每类查询都加速。实际结果与性能限制以报告为准。

已有库由 `AnalyticsIndexMigration` 检查 information_schema 后增量建索引，可重复执行。补货新增索引 `business_event(event_type,aggregate_type,aggregate_id,status,occurred_at)`，按物料和时间窗口读取出库事件。回滚代码时可保留索引。前述基准报告记录旧分析口径，净补货的测试覆盖按时与晚到、入库切换、无效记录、旧接口及访问权限。

单订单对账复核在订单和明细聚合两处都限定 orderId；单订单异常核验在物流、明细聚合源和订单源均限定同一个 orderId，使用显式 SQL 标记，不依赖替换外层 WHERE 文本。批量接口保留完整集合语义。隔离对照命令为 `scripts/run_mysql_tests.py --benchmark -Dtest=RecoveryQueryBenchmarkMysqlTest`，报告 [recovery-query-benchmark.json](recovery-query-benchmark.json) 保留固定目标与 1 万/10 万无关历史的前后执行计划、扫描量及耗时；不以返回一行等同扫描有界，也不预设优化器未自动下推。本改动使用既有 order_id 索引，未新增索引迁移。

异常页 `activeOrderCount` 在无等级筛选时是符合关键词的全部执行中订单，含未触发异常者；有等级筛选时是该等级异常中执行中的订单。其余摘要均按筛选后的完整分析集合计算。

2026-12-01 本机隔离 MySQL 8.0.46 对照：固定目标 1 条明细、2 条物流，1 万/10 万无关订单各有 1 条明细和 2 条物流。旧外层过滤六次查询的 `Handler_read_next` 分别为 180042 / 1800042，源过滤均为 18；`Handler_read_rnd_next` 源过滤均为 24。热查询 P50 从约 48.27 / 604.31 ms 变为 0.66 / 0.62 ms。这些仅为该夹具和本机结果；EXPLAIN ANALYZE 显示源过滤使用既有 order_id 索引，固定目标的源读取不随本夹具无关历史增长，不代表宽查询、线上 P95 或物理冷库指标。
