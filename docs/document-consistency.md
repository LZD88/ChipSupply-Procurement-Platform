# 采购单据一致性

编辑、审核、入库、收货补录和发票录入先锁定所属订单，再处理明细与单据。审批先提交时，旧编辑返回 HTTP 409 和 `data.reason=ORDER_STATE_CONFLICT`，请刷新后核对，不要重复提交旧表单。

发票号码只属于一张订单。同订单可修改发票；跨订单使用同一号码返回 `INVOICE_NUMBER_CONFLICT`，不会覆盖原记录，也不泄露原订单内容。

收货补录仅维护对账证据，不增加库存。订单流转到“已入库”时校验已有收货数量与金额（容差 1.00 元），再在一个事务中入库；差异返回 `RECEIPT_ORDER_MISMATCH`。已入库单据数量和金额不能普通修改（`RECEIPT_ALREADY_POSTED`）。分批收货、库存调整不在此入口处理。AGENT 角色只能创建/修改待审核订单，不能审批、入库或录入收货/发票。

上线前使用只读账号在选定数据库执行 `scripts/audit_document_consistency.sql` 检查历史差异，先备份、人工核对；该查询不更新数据，不自动修复库存。

## 助手写入待审核订单

1. **首次建单**。助手提交本人批准的单项报价。ERP 在同一事务内锁定并核对物料、供应商和库存资料，检查单价、数量、条件、有效期和报价版本，保存原决策与原预算。已成功的同一请求直接返回原结果。
2. **修改明细**。助手为同一张待审核单重新比价、请求确认。ERP 按订单 ID 加锁，核对原建单决策和新报价，按原预算再次计算上限。新报价给出的预算不能提高原额度。金额恰好等于上限时允许修改。
3. **只改备注或预计交期**。助手保留人工确认，省略明细和报价。ERP 不删除原明细，不改订单号和金额。审核先完成时，修改返回 `ORDER_STATE_CONFLICT`。
4. **处理异常**。涨价、降价、停供或关键条件调整后再恢复，旧报价也返回 `QUOTE_CHANGED`。缺少原单依据返回 `ORIGINAL_ORDER_REQUIRED`，超出原预算返回 `ORIGINAL_BUDGET_EXCEEDED`。失败事务不提交订单变更。建单和修改明细发生超时时，使用各自的幂等键查询结果。

## 历史数据与迁移

[V6](../src/main/resources/db/migration/V6__order_revision.sql) 给已有订单设置初始版本 0。每次更新订单主表，`purchase_order_revision` 触发器递增版本，包括改号、改备注和替换明细。助手用 `GET /api/orders/get/{id}` 读取单号和 `orderRevision`，确认后原样提交该版本。缺少版本或版本已变时，ERP 返回 HTTP 409 和 `ORDER_REVISION_CONFLICT`，请重新核对并确认。已成功的同一幂等请求仍返回原结果。

Flyway [V4](../src/main/resources/db/migration/V4__quote_revisions.sql) 在物料和供应商表上安装 `part_quote_revision`、`supplier_quote_revision` 两个更新触发器。价格从 10 元改到 19 元再恢复为 10 元，版本会增加两次。修改物料描述、供应商联系人不改变版本。

[V5](../src/main/resources/db/migration/V5__original_order_budget.sql) 在 `purchase_order` 中增加 `agent_decision_id` 和 `agent_budget`。历史订单仍为空，不从备注或当前总额回填。人工创建的订单沿用 ERP 流程。迁移前检查权限和配套版本，见 [升级说明](../README.md#2-配置)。

演示收货、发票与事件仍只在 `seed.sql` 的空库初始化中生成。`CHIP_SEED_DATA=false` 下反复启动不会给已存在订单自动补单。缺单据的已入库订单保持原状，等待人工核对。

## 定向验证

在 ERP 根目录使用已安装 `pymysql` 和 `python-dotenv` 的助手 Python 环境。显式设置独立测试实例的连接信息，确认端口属于该测试实例。

```powershell
if ($env:MYSQL_HOST -ne '127.0.0.1' -or !$env:MYSQL_PORT -or !$env:MYSQL_USER -or !$env:MYSQL_PASSWORD) {
    throw '请设置独立 MySQL 测试实例的连接信息'
}
python scripts/run_mysql_tests.py '-Dtest=AgentOrderPolicyTest,OrderRecoveryMysqlTest,OrderIdempotencyServiceTest,DocumentConsistencyMysqlTest,FlywayMigrationMysqlTest,QuoteCandidateMysqlTest'
```

脚本使用终端变量覆盖本地配置，创建随机 `chip_reliability_test_*` 库。迁移用例还会建立独立临时库，验证空库初始化、旧版本升级和报价版本。测试结束只清理本次创建的库。
