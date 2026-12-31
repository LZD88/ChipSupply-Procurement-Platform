# ChipSupply Procurement Platform

> 面向芯片供应链的企业级采购协同平台，覆盖物料、供应商、库存预警、采购订单与履约跟踪全流程。

![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.1-6DB33F?logo=springboot&logoColor=white)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&logoColor=white)
![RabbitMQ](https://img.shields.io/badge/RabbitMQ-3.13-FF6600?logo=rabbitmq&logoColor=white)
![MyBatis Plus](https://img.shields.io/badge/MyBatis--Plus-3.5-EF2D5E)

## 项目定位

本项目将芯片采购业务抽象为一套完整的供应链业务平台，并配套原生 Web 运营工作台。平台既可独立承载采购协同流程，也可作为 `ChipChain-Procurement-Agent` 的业务数据底座，通过稳定的 REST API 支撑多智能体查询、分析和订单执行。

仓库内置一套脱敏的场景化业务数据，用于本地初始化、接口联调和流程验证，不对应真实企业或交易。

## 核心能力

新增 [问题处理与事件恢复](docs/procurement-recovery.md)：订单异常/对账差异可指派负责人、记录截止与进度，并以实际业务数据核验；Outbox 支持多实例租约、崩溃恢复、有限重试和管理员重投。旧分析接口超过兼容上限时明确引导 v2。GitHub Actions 自动运行原生测试、随机 MySQL 集成和构建，不使用真实模型或业务数据。

- **芯片物料中心**：覆盖 MCU、存储、电源管理、模拟、接口与传感器六类芯片，支持 MPN、封装、温度等级、MOQ 与交期管理。
- **供应网络管理**：维护供应商档案、信用等级和供货关系，支持多供应商比价与供应风险识别。
- **库存与预警**：提供入库、出库、安全库存校验和库存预警接口，联动物料补货决策。
- **采购订单闭环**：支持订单创建、明细查询、状态流转、金额重算和业务规则校验。
- **缺货预测与智能补货**：按预计耗用和在途到货日期逐日预测库存，显示首次缺货日及交期前缺口，并结合安全库存和最小起订量给出补货建议。采购申请提交后进入待审核流程。
- **供应商风险雷达**：以信用、准时履约、平均交期、合作状态和供应集中度进行五维动态评分，支持备选供应商与双源保障决策。
- **订单异常预警中心**：主动识别审批停滞、发运信息缺失、交付逾期和物流异常，提供面向业务人员的处理建议与订单钻取入口。
- **三单匹配与采购对账**：对采购订单、仓储收货单和供应商发票进行数量与金额核验，自动区分匹配通过、差异冻结和待补单据，并支持在线补录后实时重算。
- **可靠事件驱动与链路追踪**：以 MySQL Transactional Outbox、RabbitMQ Publisher Confirm、持久化 Topic Queue、幂等消费者与 DLQ 保证事件可恢复投递，并用统一 Trace ID 串联采购、流程、仓储、库存与财务模块。
- **Agent 最小权限接入**：服务账号使用独立 RBAC 角色，只能读取业务数据并创建/修改待审核订单；库存写入、状态流转和审计日志均不可访问。
- **字段级生产防护**：Agent 请求采用字段白名单，订单状态、金额、创建人、实际到货日期和数据库维护字段由服务端控制，防止通过请求体越权。
- **版本化业务数据**：首次启动自动建库建表并写入可追踪的数据版本，保证环境一致性和可重复部署。
- **可观测 API**：记录请求方法、路径、HTTP 状态和耗时，并支持按环境控制 SQL 与参数日志。

## 架构

[![芯片采购平台架构图，展示工作台和采购助手接入、订单审批与入库、MySQL 事务和 RabbitMQ 异步投递](docs/architecture/procurement-platform.png)](docs/architecture/procurement-platform.png)

[查看高清大图](docs/architecture/procurement-platform.png) · [可编辑 SVG 源图](docs/architecture/procurement-platform.svg)

## 技术栈

| 模块 | 技术 |
| --- | --- |
| 运行时 | Java 17 |
| Web 框架 | Spring Boot 3.1 |
| 数据访问 | MyBatis-Plus、Spring JDBC |
| 数据库 | MySQL 8 |
| API 文档 | SpringDoc OpenAPI / Swagger UI |
| 前端 | HTML、CSS、JavaScript |
| 测试 | Spring Boot Test |

## 使用手册

第一次使用 ERP，可以从「决策中心」打开「智能补货」，按物料名称或编码找到目标物料，再点「查看库存预测」。逐日表会显示预计到货、预计耗用和日末库存。需要采购时，可从物料行选择「生成采购申请」并核对建议数量。

仓储或管理员账号可打开 **采购订单 → 采购中的订单 → 登记分批收货**，逐项填写本次到货量、收货人和库位。比如订购 500 片，先登记 200 片，本批入库后库存增加 200 片，剩余 300 片继续按预计交货日计入在途。最后一批确认后，订单转为「已入库」，可在「三单匹配与采购对账」核对累计收货量和发票。

登录、库存出入库、订单流转、三单对账和异常处理的详细步骤见 [ERP 采购协同平台操作手册](https://github.com/LZD88/ChipChain-Procurement-Agent/blob/main/docs/user-guide/README.md#erp-%E9%87%87%E8%B4%AD%E5%8D%8F%E5%90%8C%E5%B9%B3%E5%8F%B0)。

![ERP 逐日库存预测示例，标注物料和预计缺货日期](https://raw.githubusercontent.com/LZD88/ChipChain-Procurement-Agent/main/docs/user-guide/images/erp-forecast.png)

## 快速开始

### 1. 环境要求

- Java 17+
- Maven 3.8+
- MySQL 8+

### 2. 配置

应用读取 `src/main/resources/application.yml`，推荐通过环境变量覆盖本地配置：

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SERVER_PORT` | `8082` | HTTP 服务端口 |
| `CHIP_DB_URL` | `jdbc:mysql://localhost:3306/chip_supply_db?...` | JDBC 连接地址 |
| `CHIP_DB_USER` | `root` | 数据库用户 |
| `CHIP_DB_PASSWORD` | `123456` | 本地开发默认值，部署时必须覆盖 |
| `CHIP_FLYWAY_ENABLED` | `true` | 启动时校验并执行 `db/migration`；生产环境不要关闭 |
| `CHIP_SEED_DATA` | `true` | 是否写入预置业务数据 |
| `CHIP_SQL_LOG_LEVEL` | `debug` | SQL 日志级别 |
| `CHIP_CORS_ALLOWED_ORIGINS` | 空 | 逗号分隔的可信浏览器来源；留空只允许同源，非空时必须包含平台自身 Origin，禁止通配符 |
| `CHIP_LOGIN_ACCOUNT_ATTEMPT_LIMIT` | `5` | 单个账号在窗口内允许的登录尝试次数 |
| `CHIP_LOGIN_IP_ATTEMPT_LIMIT` | `20` | 单个来源 IP 在窗口内允许的登录尝试次数；同一 NAT 出口共享额度 |
| `CHIP_LOGIN_ATTEMPT_WINDOW_SECONDS` | `900` | 登录尝试计数窗口 |
| `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` | Spring 默认私网/回环 | 受信反向代理正则；公网代理部署必须显式配置，且不要直接暴露应用端口 |

数据库由 Flyway 管理。空库执行 `V1` 至 `V6`，有迁移历史的库按顺序执行缺少的版本。升级前备份数据库，在隔离实例验证迁移，给大表变更留足时间和磁盘空间。

| 版本 | 变化与升级检查 |
| --- | --- |
| V3 | 事件领取与过期租约恢复各增加一个索引。 |
| [V4](src/main/resources/db/migration/V4__quote_revisions.sql) | 为物料和供应商增加报价版本及更新触发器。迁移账号需有 `TRIGGER` 权限，启动账号应能在 `information_schema.triggers` 中查到这两个触发器。 |
| [V5](src/main/resources/db/migration/V5__original_order_budget.sql) | 保存助手建单时的决策编号和预算。旧单不从备注推算预算，无法核实的订单不能由助手改明细。 |
| [V6](src/main/resources/db/migration/V6__order_revision.sql) | 增加订单版本和更新触发器。若审批后有人修改过原单，助手的旧请求会被拦截。 |

助手、MCP 与 ERP 使用配套的 [订单协议 4.0.0](contracts/platform.json)。升级期间暂停旧版本写单。确认迁移成功、三个版本触发器可见，再验证[下单和改单](docs/document-consistency.md)。旧决策缺少报价版本时需要重新比价。未执行且缺少订单版本的旧改单需要重新确认。人工录单流程不变。

非空且无迁移历史的旧库默认拒绝启动。旧库首次接入必须走变更单，由 DBA 核对结构后显式执行 Flyway `baseline`。应用不自动放行，不在业务启动时临时补列或补索引。迁移失败会阻止启动。

### 3. 构建并运行

```bash
mvn clean test package
java -jar target/ChipSupplyProcurementPlatform-0.1.0.jar
```

启动后访问：

- 采购工作台：`http://localhost:8082`
- Swagger UI：`http://localhost:8082/swagger-ui/index.html`
- REST API：`http://localhost:8082/api`

## API 概览

| 资源 | 基础路径 | 示例能力 |
| --- | --- | --- |
| 物料 | `/api/parts` | 分页、检索、供应商物料查询 |
| 供应商 | `/api/suppliers` | 分页、检索、维护 |
| 库存 | `/api/inventory` | 入库、出库、预警、可用量检查 |
| 采购订单 | `/api/orders` | 创建、修改、明细、统计、状态流转 |
| 物流 | `/api/logistics` | 物流记录查询与维护 |
| 统计 | `/api/statistics` | 采购与库存指标 |
| 决策中心 | `/api/intelligence` | 智能补货、供应商风险雷达、订单异常预警 |
| 采购控制塔 | `/api/control-tower` | 三单匹配、收货/发票补录、事件链路追踪 |

## 预置业务数据

| 内容 | 规模 / 规则 |
| --- | --- |
| 芯片分类 | 6 类 |
| 采购物料 | 24 条，12 个 MPN，每个 MPN 对应两家供应商 |
| 供应商 / 客户 / 员工 | 6 / 3 / 3 个业务主体 |
| 库存 | 24 条，覆盖安全库存预警场景 |
| 采购订单 | 72 笔，覆盖近六个月 |
| 报价快照 | 24 页版本化供应商报价 |

数据源位于 `docs/chip_catalog.json`，运行时建表和种子数据位于 `src/main/resources/db/`。如需完全重置预置数据，请创建空数据库后重新启动应用；初始化器通过数据集版本避免重复插入。

## 项目结构

```text
chip-portal/                       原生采购工作台
docs/                              数据字典与芯片目录
scripts/                           数据生成与界面校验脚本
src/main/java/com/chipsupply/
  controller/                      REST 接口
  service/                         业务规则
  mapper/                          数据访问
  entity/                          领域实体
  init/                            数据库初始化
src/main/resources/db/             Schema 与 Seed
src/test/                          自动化测试
```

## 与多智能体项目协作

`ChipChain-Procurement-Agent` 通过 MCP 将 Agent 工具映射到本项目的 REST API。两者采用独立数据库：本项目的 `chip_supply_db` 保存供应链业务数据，Agent 项目的数据库保存账号、会话、检查点和沙箱绑定，避免业务状态与推理状态耦合。

订单写入采用纵深防御：Agent 侧先进行确定性比价并等待人工批准，本平台再按认证身份执行接口级
RBAC 和字段级白名单检查。即使绕过对话提示，Agent 仍不能推进订单状态、修改库存、读取审计日志、
伪造创建人或把新订单直接写成已审核/采购中状态；所有新订单只能从“待审核”开始。

## 验证

```bash
mvn test
```

> 安全提示：仓库内数据库密码仅作为本地开发默认值。共享或生产部署应通过环境变量覆盖密码，并限制数据库与 Swagger 的网络访问范围。
