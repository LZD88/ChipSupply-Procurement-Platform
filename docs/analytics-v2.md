# 采购分析 v2

新增只读接口：

- `/api/v2/intelligence/replenishment`
- `/api/v2/intelligence/supplier-risks`
- `/api/v2/intelligence/order-anomalies`
- `/api/v2/control-tower/reconciliation`

参数 `page=1&size=20&q=关键词&level=HIGH`；默认每页 20、最大 100。level 对补货/风险/异常是 HIGH/MEDIUM/LOW，对对账是 MATCHED/WAITING/DISCREPANCY。非法页码、过大页数或筛选返回 422。仍使用 ERP 登录和读取权限，不允许匿名查询。

响应包含 `items,total,page,size,summary,generatedAt,calculationVersion`，汇总是筛选后的完整集合，不是当前页合计。SQL 在数据库内完成事实聚合、全局评分排序，再分页；应用每次只读取汇总与当前页，不按条目循环查 SQL。金额和容差保持原业务语义，稳定排序以主键兜底。

补货使用近 180 天 `status=4` 且订单下单时间在窗口内的采购明细数量，属于需求代理，不是实际仓库出库消耗。无历史时沿用 `max(1,安全库存/30)` 默认需求，每行 `demandBasis` 和顶层 `sourceWindow` 说明来源，不宣称预测准确率。供应商及异常分析沿用既有五维权重和信号；多条物流使用最新 ID 的确定性记录。三单匹配金额容差仍为 1.00 元。

旧 `/api/intelligence/*` 和 `/api/control-tower/reconciliation` 在本轮继续保留，不静默截断，内部复用聚合结果；它们仍可能返回全部结果，不属于有界响应接口。portal 已迁移到 v2，Agent 旧只读工具保持兼容。后续移除旧接口需要另行安排兼容变更。

隔离基准：

```powershell
..\ChipChain-Procurement-Agent\.venv\Scripts\python.exe scripts/run_mysql_tests.py --benchmark -Dtest=AnalyticsBenchmarkMysqlTest
```

报告写入 `docs/analytics-benchmark.json`，对照既有索引和新增索引，记录 1 万/10 万订单、固定主数据、首次应用调用、5 个独立新 JVM 的首次查询 P50/P95、5 次同 JVM 热查询 P50/P95、查询次数、实际读取的结果行、峰值 JVM 堆和 EXPLAIN/EXPLAIN ANALYZE。`coldP50Ms/coldP95Ms` 专指新 JVM 内的第一次查询，不包含 JVM/服务启动时间；共享 MySQL 缓存没有被清空，所以不是物理冷库。5 个样本也不足以推断线上 P95。

本次结果证明应用侧返回行和查询次数有界，未证明扫描成本不随历史增长。执行计划显示仍需数据库聚合历史；新增 `purchase_order(deleted,status,order_time,id)` 支持完成状态和时间窗口过滤，既有主外键及明细索引保留。多个候选覆盖索引在本机对照中没有稳定收益，因此不纳入迁移；不宣称每类查询都加速。实际结果与性能限制以报告为准。

已有库由 `AnalyticsIndexMigration` 检查 information_schema 后增量建索引，可重复执行。大库建索引会消耗 I/O，应安排维护窗口；本地当前数据规模已验证。回滚代码时可保留索引，确需撤销只执行 `DROP INDEX ix_analytics_order_window ON purchase_order`，不删除业务数据。

单订单复核在订单和明细聚合两处都限定 orderId，录入发票后不会聚合其他订单明细。异常页 `activeOrderCount` 在无等级筛选时是符合关键词的全部执行中订单，含未触发异常者；有等级筛选时是该等级异常中执行中的订单。其余摘要均按筛选后的完整分析集合计算。
