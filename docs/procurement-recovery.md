# 采购问题处理与事件恢复

订单异常和三单匹配页面新增“处理与验证”。已有启用账号可作为负责人，维护人员填写截止日期、说明和待处理/处理中/待验证状态；管理员、采购员、仓管员可维护，审计员只读，AGENT 不可访问处理记录。每次保存带 revision，冲突返回 409，请刷新核对。说明拒绝明显凭据及当前运行环境中的已知秘密。

“核验业务数据”只在待验证后可操作：订单异常必须已没有任何当前规则信号，对账必须有实际 MATCHED 依据。验证只更新独立处理记录，原订单、库存、收货和发票不变；不是付款审批。已验证表示验证时刻，后续新增业务变化仍可能产生新异常，可重新跟进。处理列表展示最近 20 条，API 提供分页；详情保留最近 30 条同事务审计。

接口：GET `/api/control-tower/issues?kind=order-anomalies&page=1&size=20`，GET/PUT `/issues/{kind}/{orderId}`，POST `/issues/{kind}/{orderId}/verify`（均带前缀 `/api/control-tower`）。kind 仅 order-anomalies/reconciliation。保存字段为 revision、assignee、deadline（日期或 null）、state、note；不能直接保存 VERIFIED，系统验证接口要求当前 revision。

事件链路/审计页面的“事件投递处理”按事件 id 升序分页，支持状态筛选、每页数量、上一页/下一页与筛选总数，可发现首 100 条之后的 DEAD 事件。GET `/api/control-tower/outbox?page=1&size=20&status=DEAD` 仅管理员/审计员可读：默认 page=1、size=20，size 为 1–100，page 为 1–100000；status 允许 PENDING/PROCESSING/DEAD/PUBLISHED，省略时只读未完成事件，空值或非法值返回 422。保留 items/counts/maxAttempts 字段，新增 page/size/total/hasMore；旧无参数调用继续兼容字段，但默认只返回 20 条，完整读取应使用分页。counts 是全部状态汇总，total 是当前筛选总数。实时分页不提供跨页冻结快照，事件状态变化可能使条目移动；翻页和筛选仅查询，不重投事件。

仅管理员可对 DEAD 事件显式重新投递；POST `/api/control-tower/outbox/{id}/retry` 正文必须携带当前 revision，旧 revision 仍返回 409。原 eventId 不变，消费者继续使用原去重记录。单订单异常核验分别在物流、明细聚合源及订单源限定同一 orderId；批量分析仍基于完整集合，金额、角色、处理记录与审计语义保持兼容。没有实际对账依据时仍拒绝验证。

Outbox 每次发布前使用事务原子认领，MySQL 8 `FOR UPDATE SKIP LOCKED`，默认 60 秒租约（配置限制 10–600 秒）。每次领取消耗一次尝试，崩溃同样计数；默认最多 8 次（1–100），到上限进入 DEAD。过期 PROCESSING 自动恢复；旧 lease token 或过期持有者不能写成功/失败状态。Broker 明确 ACK 后才记 PUBLISHED。网络不确定仍可能重复投递，语义为至少一次，不能删除消费者幂等。错误持久化仅类型，不保存异常消息或消息正文。

环境变量：`CHIP_OUTBOX_LEASE_SECONDS`、`CHIP_OUTBOX_MAX_ATTEMPTS`、`CHIP_ANALYTICS_LEGACY_MAX_ITEMS`。旧全量分析默认最多 1000 条（1–10000），小结果完整返回且附 migration 提示，超限 HTTP 409 `LEGACY_ANALYTICS_LIMIT`，含 successor v2 路径及 Link/Deprecation 头；不返回静默截断列表。兼容查询只聚合一次摘要、一次结果（异常额外一次执行中订单计数），不再重复取每页。业务页面继续读 v2，摘要与分页语义不变。

迁移：结构初始化增加 procurement_issue、procurement_recovery_audit；旧 Outbox 检查并增量添加 lease_token、lease_until、delivery_revision。增量表不补造业务记录。先停止旧 dispatcher，再迁移并启动新版本，避免混跑旧无认领发布器。回滚前停止所有新 dispatcher，等待未过期租约结束，核对 PROCESSING 后在维护流程恢复为 PENDING；再恢复旧程序。保留表、列、处理与审计；旧 dispatcher 只认识 PENDING，混跑会绕过租约，不受支持。不要删除业务事件和消费者去重记录。

本地验收：用 Agent 虚拟环境运行 `scripts/run_mysql_tests.py`，自动创建随机独立 MySQL 库；只删除该库。CI 在 push main、PR 与手动触发时执行相同检查及原生 Maven 构建，使用 GitHub 托管临时 MySQL 服务，无真实模型、沙箱、ERP 业务凭据。本地不使用 Docker Desktop。耗时基准为显式 opt-in，不在普通 CI 重跑。

查询改进无需新增数据列或索引，部署只需替换 ERP 与 portal；回滚保留分页响应字段和既有重投校验。用 `scripts/run_mysql_tests.py --benchmark -Dtest=RecoveryQueryBenchmarkMysqlTest` 在随机库复现固定目标订单、1 万/10 万无关订单及其明细/物流，输出 [查询计划与扫描证据](recovery-query-benchmark.json)。对照是旧外层订单过滤与新源过滤，记录 EXPLAIN/ANALYZE、同一连接六次查询的 Handler 读取增量及耗时；共享 MySQL 缓存未清空，不能视为物理冷库或线上延迟保证。
