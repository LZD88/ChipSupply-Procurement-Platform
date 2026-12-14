# 采购单据一致性

编辑、审核、入库、收货补录和发票录入先锁定所属订单，再处理明细与单据。审批先提交时，旧编辑返回 HTTP 409 和 `data.reason=ORDER_STATE_CONFLICT`，请刷新后核对，不要重复提交旧表单。

发票号码只属于一张订单。同订单可修改发票；跨订单使用同一号码返回 `INVOICE_NUMBER_CONFLICT`，不会覆盖原记录，也不泄露原订单内容。

收货补录仅维护对账证据，不增加库存。订单流转到“已入库”时校验已有收货数量与金额（容差 1.00 元），再在一个事务中入库；差异返回 `RECEIPT_ORDER_MISMATCH`。已入库单据数量和金额不能普通修改（`RECEIPT_ALREADY_POSTED`）。分批收货、库存调整不在此入口处理。AGENT 角色只能创建/修改待审核订单，不能审批、入库或录入收货/发票。

上线前使用只读账号在选定数据库执行 `scripts/audit_document_consistency.sql` 检查历史差异，先备份、人工核对；该查询不更新数据，不自动修复库存。

结构初始化同样不能补造历史证据：Flyway `V1__baseline_schema.sql` 只维护表和视图，后续版本迁移只升级兼容列与索引；演示收货、发票与事件仍只在 `seed.sql` 的空库初始化中生成。`CHIP_SEED_DATA=false` 下反复启动不会给已存在订单自动补单；隔离测试验证缺单据的已入库订单会保持原状，等待人工核对。

原生集成验证：

```powershell
..\ChipChain-Procurement-Agent\.venv\Scripts\python.exe scripts/run_mysql_tests.py
```

脚本从本地 `.env` 读取连接信息，创建随机 `chip_reliability_test_*` 独立数据库，使用正式 schema 和 MySQL 事务执行并发/回滚测试，最后仅删除本次新建的测试库；不依赖 Docker。凭据不写入仓库或测试报告。
