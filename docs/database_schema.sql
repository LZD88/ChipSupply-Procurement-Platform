-- 芯链 · 芯片采购协同平台完整演示导入（结构 + 合成业务数据）。仅操作新的 chip_supply_db；生产环境只执行 db/migration。
CREATE DATABASE IF NOT EXISTS chip_supply_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE chip_supply_db;
-- 芯链采购协同平台：业务库结构。唯一运行时 schema，生成导入文件时复用。
-- 1. 用户/员工表 (user)
-- 注意：user是MySQL关键字，需要用反引号括起来
CREATE TABLE IF NOT EXISTS `user` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '用户ID',
  `username` varchar(50) NOT NULL COMMENT '用户名',
  `password` varchar(100) NOT NULL COMMENT '密码(加密)',
  `real_name` varchar(50) DEFAULT NULL COMMENT '真实姓名',
  `role` varchar(50) DEFAULT 'purchase' COMMENT '角色(admin-管理员, purchase-采购员, warehouse-仓管员, sales-销售员, auditor-审计员, agent-采购智能体)',
  `department` varchar(50) DEFAULT '采购部' COMMENT '部门(采购部/仓储部/销售部/财务部)',
  `phone` varchar(20) DEFAULT NULL COMMENT '电话',
  `email` varchar(100) DEFAULT NULL COMMENT '邮箱',
  `status` tinyint DEFAULT '1' COMMENT '状态(1-正常, 2-禁用)',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`),
  KEY `idx_role` (`role`),
  KEY `idx_department` (`department`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户/员工表';

-- 2. 供应商表 (supplier)
CREATE TABLE IF NOT EXISTS `supplier` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '供应商ID',
  `supplier_code` varchar(50) NOT NULL COMMENT '供应商编码',
  `name` varchar(100) NOT NULL COMMENT '供应商名称',
  `contact_person` varchar(50) DEFAULT NULL COMMENT '联系人',
  `phone` varchar(20) DEFAULT NULL COMMENT '联系电话',
  `email` varchar(100) DEFAULT NULL COMMENT '邮箱',
  `address` varchar(200) DEFAULT NULL COMMENT '地址',
  `credit_rating` char(1) DEFAULT 'B' COMMENT '信用评级(A-优秀, B-良好, C-一般, D-较差)',
  `status` tinyint DEFAULT '1' COMMENT '合作状态(1-合作中, 2-已终止, 3-审核中)',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_supplier_code` (`supplier_code`),
  KEY `idx_status` (`status`),
  KEY `idx_credit_rating` (`credit_rating`),
  KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='供应商表';

-- 3. 产品/芯片物料表 (part)
CREATE TABLE IF NOT EXISTS `part` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '芯片物料ID',
  `part_code` varchar(50) NOT NULL COMMENT '物料编码',
  `name` varchar(100) NOT NULL COMMENT '物料名称',
  `model` varchar(100) DEFAULT NULL COMMENT '型号',
  `manufacturer` varchar(100) DEFAULT NULL COMMENT '制造商',
  `manufacturer_part_number` varchar(100) DEFAULT NULL COMMENT '制造商料号 MPN',
  `package_type` varchar(50) DEFAULT NULL COMMENT '封装',
  `temperature_grade` varchar(50) DEFAULT NULL COMMENT '温度等级',
  `min_order_quantity` int NOT NULL DEFAULT 1 COMMENT '最小起订量（片）',
  `lead_time_days` int NOT NULL DEFAULT 7 COMMENT '标准交期（天）',
  `specification` varchar(200) DEFAULT NULL COMMENT '规格',
  `unit` varchar(20) DEFAULT '片' COMMENT '单位（片）',
  `purchase_price` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '采购单价',
  `suggested_retail_price` decimal(10,2) DEFAULT '0.00' COMMENT '建议零售价',
  `stock_warning_value` int DEFAULT '10' COMMENT '库存预警值',
  `supplier_id` bigint DEFAULT NULL COMMENT '供应商ID',
  `category` varchar(50) DEFAULT NULL COMMENT '分类(微控制器/存储芯片/电源管理/模拟芯片/接口芯片/传感芯片)',
  `description` text COMMENT '物料描述',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_part_code` (`part_code`),
  KEY `idx_supplier_id` (`supplier_id`),
  KEY `idx_category` (`category`),
  KEY `idx_create_time` (`create_time`),
  CONSTRAINT `fk_part_supplier` FOREIGN KEY (`supplier_id`) REFERENCES `supplier` (`id`) ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='产品/芯片物料表';

-- 4. 采购订单表 (purchase_order)
CREATE TABLE IF NOT EXISTS `purchase_order` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '订单ID',
  `order_number` varchar(50) NOT NULL COMMENT '订单编号',
  `total_amount` decimal(12,2) DEFAULT '0.00' COMMENT '订单总金额',
  `status` tinyint DEFAULT '1' COMMENT '订单状态(1-待审核, 2-已审核, 3-采购中, 4-已入库, 5-已取消)',
  `order_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
  `expected_delivery_date` date DEFAULT NULL COMMENT '预计交货日期',
  `actual_delivery_date` date DEFAULT NULL COMMENT '实际交货日期',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_number` (`order_number`),
  KEY `idx_status` (`status`),
  KEY `idx_order_time` (`order_time`),
  KEY `idx_created_by` (`created_by`),
  CONSTRAINT `fk_order_created_by` FOREIGN KEY (`created_by`) REFERENCES `user` (`id`) ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='采购订单表';

-- 5. 订单明细表 (order_detail)
CREATE TABLE IF NOT EXISTS `order_detail` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '明细ID',
  `order_id` bigint NOT NULL COMMENT '订单ID',
  `part_id` bigint NOT NULL COMMENT '芯片物料ID',
  `quantity` int NOT NULL DEFAULT '1' COMMENT '采购数量',
  `unit_price` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '采购单价',
  `subtotal` decimal(12,2) GENERATED ALWAYS AS (quantity * unit_price) STORED COMMENT '小计金额',
  `remark` varchar(200) DEFAULT NULL COMMENT '备注',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_detail_id_order` (`id`, `order_id`),
  KEY `idx_order_id` (`order_id`),
  KEY `idx_part_id` (`part_id`),
  UNIQUE KEY `uk_order_part` (`order_id`, `part_id`),
  CONSTRAINT `fk_detail_order` FOREIGN KEY (`order_id`) REFERENCES `purchase_order` (`id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `fk_detail_part` FOREIGN KEY (`part_id`) REFERENCES `part` (`id`) ON DELETE RESTRICT ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='订单明细表';

-- 6. 库存表 (inventory)
CREATE TABLE IF NOT EXISTS `inventory` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '库存ID',
  `part_id` bigint NOT NULL COMMENT '芯片物料ID',
  `current_quantity` int NOT NULL DEFAULT '0' COMMENT '当前库存数量',
  `safety_stock` int DEFAULT '10' COMMENT '安全库存量',
  `last_inbound_time` datetime DEFAULT NULL COMMENT '最近入库时间',
  `last_outbound_time` datetime DEFAULT NULL COMMENT '最近出库时间',
  `warehouse_location` varchar(100) DEFAULT 'ESD-A / 待分配库位' COMMENT '仓库位置',
  `version` int NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_part_id` (`part_id`),
  KEY `idx_current_quantity` (`current_quantity`),
  KEY `idx_warehouse_location` (`warehouse_location`),
  CONSTRAINT `fk_inventory_part` FOREIGN KEY (`part_id`) REFERENCES `part` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='库存表';

CREATE TABLE IF NOT EXISTS `inventory_location` (
  `part_id` bigint NOT NULL,
  `warehouse_location` varchar(100) NOT NULL,
  `current_quantity` int NOT NULL,
  PRIMARY KEY (`part_id`, `warehouse_location`),
  CONSTRAINT `fk_location_inventory` FOREIGN KEY (`part_id`) REFERENCES `inventory` (`part_id`) ON DELETE CASCADE,
  CONSTRAINT `chk_location_quantity` CHECK (`current_quantity` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='物料库位余额';

-- 7. 安全与业务审计日志（只允许追加和查询，不提供修改/删除接口）
CREATE TABLE IF NOT EXISTS `audit_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '审计ID',
  `actor_id` bigint DEFAULT NULL COMMENT '操作人ID',
  `actor_username` varchar(50) DEFAULT NULL COMMENT '操作账号',
  `actor_role` varchar(50) DEFAULT NULL COMMENT '操作角色',
  `action` varchar(80) NOT NULL COMMENT '操作动作',
  `resource_type` varchar(80) NOT NULL COMMENT '资源类型',
  `resource_id` varchar(100) DEFAULT NULL COMMENT '资源标识',
  `http_method` varchar(10) DEFAULT NULL COMMENT 'HTTP方法',
  `request_path` varchar(500) DEFAULT NULL COMMENT '请求路径',
  `request_id` varchar(64) DEFAULT NULL COMMENT '请求追踪ID',
  `result` varchar(20) NOT NULL COMMENT 'SUCCESS/FAILURE',
  `detail_json` text COMMENT '脱敏后的操作摘要',
  `ip_address` varchar(64) DEFAULT NULL COMMENT '客户端IP',
  `user_agent` varchar(500) DEFAULT NULL COMMENT '客户端标识',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
  PRIMARY KEY (`id`),
  KEY `idx_audit_actor` (`actor_username`),
  KEY `idx_audit_resource` (`resource_type`, `resource_id`),
  KEY `idx_audit_result` (`result`),
  KEY `idx_audit_created_at` (`created_at`),
  CONSTRAINT `fk_audit_actor` FOREIGN KEY (`actor_id`) REFERENCES `user` (`id`) ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='安全与业务审计日志';

-- 8. 客户表 (customer)
CREATE TABLE IF NOT EXISTS `customer` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '客户ID',
  `customer_code` varchar(50) NOT NULL COMMENT '客户编码',
  `name` varchar(100) NOT NULL COMMENT '客户名称',
  `contact_person` varchar(50) DEFAULT NULL COMMENT '联系人',
  `phone` varchar(20) DEFAULT NULL COMMENT '联系电话',
  `email` varchar(100) DEFAULT NULL COMMENT '邮箱',
  `address` varchar(200) DEFAULT NULL COMMENT '地址',
  `customer_type` tinyint DEFAULT '1' COMMENT '客户类型(1-方案商, 2-电子制造商, 3-研发机构)',
  `discount_level` tinyint DEFAULT '1' COMMENT '折扣等级(1-无折扣, 2-银牌, 3-金牌, 4-钻石)',
  `registered_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '注册时间',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_customer_code` (`customer_code`),
  KEY `idx_customer_type` (`customer_type`),
  KEY `idx_discount_level` (`discount_level`),
  KEY `idx_registered_time` (`registered_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='客户表';

-- 9. 物流信息表 (logistics)
CREATE TABLE IF NOT EXISTS `logistics` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物流ID',
  `order_id` bigint NOT NULL COMMENT '订单ID',
  `logistics_company` varchar(100) DEFAULT NULL COMMENT '物流公司',
  `tracking_number` varchar(100) DEFAULT NULL COMMENT '运单号',
  `ship_time` datetime DEFAULT NULL COMMENT '发货时间',
  `estimated_arrival_time` datetime DEFAULT NULL COMMENT '预计到达时间',
  `actual_arrival_time` datetime DEFAULT NULL COMMENT '实际到达时间',
  `status` tinyint DEFAULT '1' COMMENT '物流状态(1-待发货, 2-运输中, 3-已签收, 4-异常)',
  `receiver` varchar(100) DEFAULT NULL COMMENT '收货人',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_order_id` (`order_id`),
  KEY `idx_tracking_number` (`tracking_number`),
  KEY `idx_status` (`status`),
  KEY `idx_ship_time` (`ship_time`),
  CONSTRAINT `fk_logistics_order` FOREIGN KEY (`order_id`) REFERENCES `purchase_order` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='物流信息表';

-- 10. 收货单：三单匹配中的实收依据
CREATE TABLE IF NOT EXISTS `goods_receipt` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '收货单ID',
  `receipt_number` varchar(50) NOT NULL COMMENT '收货单编号',
  `order_id` bigint NOT NULL COMMENT '采购订单ID',
  `received_quantity` int NOT NULL COMMENT '实收数量',
  `received_amount` decimal(12,2) NOT NULL COMMENT '实收金额',
  `received_at` datetime NOT NULL COMMENT '收货时间',
  `warehouse_location` varchar(100) DEFAULT NULL COMMENT '收货库位',
  `receiver` varchar(100) DEFAULT NULL COMMENT '收货人',
  `status` varchar(20) NOT NULL DEFAULT 'CONFIRMED' COMMENT 'DRAFT/PARTIAL/CONFIRMED',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_receipt_number` (`receipt_number`),
  UNIQUE KEY `uk_receipt_order` (`order_id`),
  CONSTRAINT `fk_receipt_order` FOREIGN KEY (`order_id`) REFERENCES `purchase_order` (`id`) ON DELETE RESTRICT ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='采购收货单';

CREATE TABLE IF NOT EXISTS `goods_receipt_batch` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '收货批次ID',
  `order_id` bigint NOT NULL COMMENT '采购订单ID',
  `receipt_number` varchar(50) NOT NULL COMMENT '分批收货单编号',
  `received_at` datetime(6) NOT NULL COMMENT '本批入库时间',
  `warehouse_location` varchar(100) NOT NULL COMMENT '收货库位',
  `receiver` varchar(100) NOT NULL COMMENT '收货人',
  `request_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '幂等请求摘要',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_receipt_batch_number` (`receipt_number`),
  UNIQUE KEY `uk_receipt_batch_id_order` (`id`, `order_id`),
  KEY `idx_receipt_batch_order` (`order_id`, `id`),
  CONSTRAINT `fk_receipt_batch_order` FOREIGN KEY (`order_id`) REFERENCES `purchase_order` (`id`) ON DELETE RESTRICT ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='已入库采购收货批次';

CREATE TABLE IF NOT EXISTS `goods_receipt_batch_line` (
  `batch_id` bigint NOT NULL COMMENT '收货批次ID',
  `order_detail_id` bigint NOT NULL COMMENT '采购订单明细ID',
  `order_id` bigint NOT NULL COMMENT '采购订单ID，用于约束明细归属',
  `quantity` int NOT NULL COMMENT '本批实收数量',
  `amount` decimal(12,2) NOT NULL COMMENT '按订单单价计算的本批实收金额',
  PRIMARY KEY (`batch_id`, `order_detail_id`),
  KEY `idx_receipt_batch_line_detail` (`order_detail_id`, `batch_id`),
  CONSTRAINT `fk_receipt_batch_line_batch_order` FOREIGN KEY (`batch_id`, `order_id`) REFERENCES `goods_receipt_batch` (`id`, `order_id`) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT `fk_receipt_batch_line_detail_order` FOREIGN KEY (`order_detail_id`, `order_id`) REFERENCES `order_detail` (`id`, `order_id`) ON DELETE RESTRICT ON UPDATE CASCADE,
  CONSTRAINT `ck_receipt_batch_quantity` CHECK (`quantity` > 0),
  CONSTRAINT `ck_receipt_batch_amount` CHECK (`amount` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='采购收货批次明细';

-- 11. 供应商发票：三单匹配中的应付依据
CREATE TABLE IF NOT EXISTS `supplier_invoice` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '发票ID',
  `invoice_number` varchar(50) NOT NULL COMMENT '发票号码',
  `order_id` bigint NOT NULL COMMENT '采购订单ID',
  `supplier_id` bigint DEFAULT NULL COMMENT '供应商ID',
  `invoice_quantity` int NOT NULL COMMENT '开票数量',
  `invoice_amount` decimal(12,2) NOT NULL COMMENT '含税发票金额',
  `invoice_date` date NOT NULL COMMENT '开票日期',
  `tax_rate` decimal(5,2) NOT NULL DEFAULT 13.00 COMMENT '税率百分比',
  `status` varchar(20) NOT NULL DEFAULT 'RECEIVED' COMMENT 'RECEIVED/VERIFIED/REJECTED',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_invoice_number` (`invoice_number`),
  UNIQUE KEY `uk_invoice_order` (`order_id`),
  KEY `idx_invoice_supplier` (`supplier_id`),
  CONSTRAINT `fk_invoice_order` FOREIGN KEY (`order_id`) REFERENCES `purchase_order` (`id`) ON DELETE RESTRICT ON UPDATE CASCADE,
  CONSTRAINT `fk_invoice_supplier` FOREIGN KEY (`supplier_id`) REFERENCES `supplier` (`id`) ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='供应商发票';

-- 12. 业务事件流：同一 trace_id 串联请求、领域事件和资源变化
CREATE TABLE IF NOT EXISTS `business_event` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '事件ID',
  `event_id` varchar(64) NOT NULL COMMENT '全局事件ID',
  `trace_id` varchar(64) NOT NULL COMMENT '端到端追踪ID',
  `event_type` varchar(80) NOT NULL COMMENT '事件类型',
  `aggregate_type` varchar(50) NOT NULL COMMENT '聚合类型',
  `aggregate_id` varchar(100) NOT NULL COMMENT '聚合ID',
  `order_id` bigint DEFAULT NULL COMMENT '关联采购订单',
  `actor` varchar(100) DEFAULT NULL COMMENT '事件发起者',
  `source` varchar(100) NOT NULL COMMENT '事件来源',
  `status` varchar(20) NOT NULL DEFAULT 'COMPLETED' COMMENT 'PENDING/COMPLETED/FAILED',
  `summary` varchar(500) NOT NULL COMMENT '业务摘要',
  `payload_json` text COMMENT '脱敏事件负载',
  `occurred_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_business_event_id` (`event_id`),
  KEY `idx_event_trace` (`trace_id`, `occurred_at`),
  KEY `idx_event_order` (`order_id`, `occurred_at`),
  KEY `idx_event_type` (`event_type`),
  KEY `ix_analytics_outbound_history` (`event_type`, `aggregate_type`, `aggregate_id`, `status`, `occurred_at`),
  CONSTRAINT `fk_event_order` FOREIGN KEY (`order_id`) REFERENCES `purchase_order` (`id`) ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='领域业务事件流';

-- 13. API 幂等记录：同一业务意图只能生成一个资源
CREATE TABLE IF NOT EXISTS `api_idempotency` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `idempotency_key` varchar(128) NOT NULL,
  `request_hash` varchar(64) NOT NULL,
  `resource_type` varchar(50) NOT NULL,
  `resource_id` bigint DEFAULT NULL,
  `response_json` longtext,
  `status` varchar(20) NOT NULL DEFAULT 'PROCESSING',
  `expires_at` datetime NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_idempotency_key` (`idempotency_key`),
  KEY `idx_idempotency_expires` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='接口幂等记录';

-- 14. 事务消息表：和业务写入共享 MySQL 事务，RabbitMQ 暂停时消息仍不会丢
CREATE TABLE IF NOT EXISTS `outbox_event` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `event_id` varchar(64) NOT NULL,
  `aggregate_type` varchar(50) NOT NULL,
  `aggregate_id` varchar(100) NOT NULL,
  `event_type` varchar(80) NOT NULL,
  `trace_id` varchar(64) NOT NULL,
  `payload_json` longtext,
  `status` varchar(20) NOT NULL DEFAULT 'PENDING',
  `retry_count` int NOT NULL DEFAULT 0,
  `lease_token` char(32) DEFAULT NULL,
  `lease_until` datetime(6) DEFAULT NULL,
  `delivery_revision` bigint NOT NULL DEFAULT 0,
  `next_attempt_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `last_error` varchar(500) DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `published_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_outbox_event_id` (`event_id`),
  KEY `idx_outbox_pending` (`status`,`next_attempt_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='事务消息发件箱';

CREATE TABLE IF NOT EXISTS `event_consumption` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `consumer_name` varchar(100) NOT NULL,
  `event_id` varchar(64) NOT NULL,
  `consumed_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_event_consumer` (`consumer_name`,`event_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='消息消费去重日志';

CREATE TABLE IF NOT EXISTS `procurement_issue` (
  `kind` varchar(30) NOT NULL,
  `order_id` bigint NOT NULL,
  `assignee` varchar(50) DEFAULT NULL,
  `deadline` date DEFAULT NULL,
  `state` varchar(30) NOT NULL,
  `note` varchar(1000) NOT NULL,
  `revision` bigint NOT NULL,
  `updated_by` varchar(50) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `verified_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`kind`,`order_id`),
  KEY `idx_issue_state` (`state`,`deadline`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `procurement_recovery_audit` (
  `id` bigint NOT NULL AUTO_INCREMENT PRIMARY KEY,
  `actor` varchar(50) NOT NULL,
  `action` varchar(50) NOT NULL,
  `resource_key` varchar(120) NOT NULL,
  `revision` bigint NOT NULL,
  `detail_json` json NOT NULL,
  `created_at` datetime(6) NOT NULL,
  KEY `idx_recovery_resource` (`resource_key`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 演示单据和事件仅在 db/seed.sql 中初始化，结构迁移不得补录历史业务证据。

-- ==================== 视图定义 ====================

-- 库存预警视图
CREATE OR REPLACE VIEW `inventory_warning_view` AS
SELECT
    i.id,
    i.part_id,
    p.part_code,
    p.name AS part_name,
    i.current_quantity,
    i.safety_stock,
    p.stock_warning_value,
    i.warehouse_location,
    CASE
        WHEN i.current_quantity <= p.stock_warning_value THEN '严重不足'
        WHEN i.current_quantity <= i.safety_stock THEN '不足'
        ELSE '充足'
    END AS stock_status,
    i.last_inbound_time,
    i.last_outbound_time
FROM inventory i
JOIN part p ON i.part_id = p.id
WHERE i.deleted = 0 AND p.deleted = 0;

-- 订单统计视图
CREATE OR REPLACE VIEW `order_statistics_view` AS
SELECT
    DATE(o.order_time) AS order_date,
    COUNT(*) AS order_count,
    SUM(o.total_amount) AS total_amount,
    AVG(o.total_amount) AS avg_amount
FROM purchase_order o
WHERE o.deleted = 0
GROUP BY DATE(o.order_time);

-- 订单明细视图（含芯片物料和供应商信息）
CREATE OR REPLACE VIEW `order_detail_full_view` AS
SELECT
    od.id AS detail_id,
    od.order_id,
    o.order_number,
    od.part_id,
    p.part_code,
    p.name AS part_name,
    p.model,
    p.specification,
    od.quantity,
    od.unit_price,
    od.subtotal,
    p.supplier_id,
    s.name AS supplier_name,
    s.supplier_code,
    od.create_time AS detail_create_time
FROM order_detail od
JOIN purchase_order o ON od.order_id = o.id
JOIN part p ON od.part_id = p.id
LEFT JOIN supplier s ON p.supplier_id = s.id
WHERE od.deleted = 0 AND o.deleted = 0 AND p.deleted = 0;


CREATE TABLE IF NOT EXISTS chip_dataset (version varchar(50) PRIMARY KEY, seeded_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Upgrade only schemas that already satisfy the V1 receipt-line integrity contract.
-- Other non-empty databases must be reconciled by the offline DBA baseline procedure first.

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.columns
   WHERE table_schema=DATABASE() AND table_name='inventory' AND column_name='version')=0,
  'ALTER TABLE inventory ADD COLUMN version INT NOT NULL DEFAULT 0 COMMENT ''乐观锁版本号'' AFTER warehouse_location',
  'DO 0');
PREPARE statement FROM @ddl;
EXECUTE statement;
DEALLOCATE PREPARE statement;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.columns
   WHERE table_schema=DATABASE() AND table_name='outbox_event' AND column_name='lease_token')=0,
  'ALTER TABLE outbox_event ADD COLUMN lease_token CHAR(32) DEFAULT NULL',
  'DO 0');
PREPARE statement FROM @ddl;
EXECUTE statement;
DEALLOCATE PREPARE statement;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.columns
   WHERE table_schema=DATABASE() AND table_name='outbox_event' AND column_name='lease_until')=0,
  'ALTER TABLE outbox_event ADD COLUMN lease_until DATETIME(6) DEFAULT NULL',
  'DO 0');
PREPARE statement FROM @ddl;
EXECUTE statement;
DEALLOCATE PREPARE statement;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.columns
   WHERE table_schema=DATABASE() AND table_name='outbox_event' AND column_name='delivery_revision')=0,
  'ALTER TABLE outbox_event ADD COLUMN delivery_revision BIGINT NOT NULL DEFAULT 0',
  'DO 0');
PREPARE statement FROM @ddl;
EXECUTE statement;
DEALLOCATE PREPARE statement;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema=DATABASE() AND table_name='purchase_order' AND index_name='ix_analytics_order_window')=0,
  'CREATE INDEX ix_analytics_order_window ON purchase_order(deleted,status,order_time,id)',
  'DO 0');
PREPARE statement FROM @ddl;
EXECUTE statement;
DEALLOCATE PREPARE statement;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema=DATABASE() AND table_name='business_event' AND index_name='ix_analytics_outbound_history')=0,
  'CREATE INDEX ix_analytics_outbound_history ON business_event(event_type,aggregate_type,aggregate_id,status,occurred_at)',
  'DO 0');
PREPARE statement FROM @ddl;
EXECUTE statement;
DEALLOCATE PREPARE statement;

-- Keep the pending scan in event order and bound recovery to expired leases.
SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema=DATABASE() AND table_name='outbox_event' AND index_name='ix_outbox_claim')=0,
  'CREATE INDEX ix_outbox_claim ON outbox_event(status, id, next_attempt_at)',
  'DO 0');
PREPARE statement FROM @ddl;
EXECUTE statement;
DEALLOCATE PREPARE statement;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema=DATABASE() AND table_name='outbox_event' AND index_name='ix_outbox_expiry')=0,
  'CREATE INDEX ix_outbox_expiry ON outbox_event(status, lease_until)',
  'DO 0');
PREPARE statement FROM @ddl;
EXECUTE statement;
DEALLOCATE PREPARE statement;

START TRANSACTION;
-- 自动生成：python3 scripts/generate_chip_assets.py；重复导入不覆盖已有业务记录。
INSERT INTO `user` (`id`, `username`, `password`, `real_name`, `role`, `department`, `email`, `status`) VALUES (1, 'ops_user_1', 'DISABLED_SEED_ACCOUNT', '系统管理员', 'admin', '供应链运营中心', 'user1@chipsupply.example', 1) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `user` (`id`, `username`, `password`, `real_name`, `role`, `department`, `email`, `status`) VALUES (2, 'ops_user_2', 'DISABLED_SEED_ACCOUNT', '采购专员', 'purchase', '供应链运营中心', 'user2@chipsupply.example', 1) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `user` (`id`, `username`, `password`, `real_name`, `role`, `department`, `email`, `status`) VALUES (3, 'ops_user_3', 'DISABLED_SEED_ACCOUNT', '仓储专员', 'warehouse', '供应链运营中心', 'user3@chipsupply.example', 1) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `supplier` (`id`, `supplier_code`, `name`, `contact_person`, `phone`, `email`, `address`, `credit_rating`, `status`) VALUES (1, 'CS-SUP-001', '晶穹电子', '供应商联系人01', '000-00000000', 'supplier1@chipsupply.example', '区域供应中心 01', 'A', 1) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `supplier` (`id`, `supplier_code`, `name`, `contact_person`, `phone`, `email`, `address`, `credit_rating`, `status`) VALUES (2, 'CS-SUP-002', '硅原科技', '供应商联系人02', '000-00000000', 'supplier2@chipsupply.example', '区域供应中心 02', 'A', 1) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `supplier` (`id`, `supplier_code`, `name`, `contact_person`, `phone`, `email`, `address`, `credit_rating`, `status`) VALUES (3, 'CS-SUP-003', '栅格半导体', '供应商联系人03', '000-00000000', 'supplier3@chipsupply.example', '区域供应中心 03', 'B', 1) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `supplier` (`id`, `supplier_code`, `name`, `contact_person`, `phone`, `email`, `address`, `credit_rating`, `status`) VALUES (4, 'CS-SUP-004', '微域电子', '供应商联系人04', '000-00000000', 'supplier4@chipsupply.example', '区域供应中心 04', 'A', 1) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `supplier` (`id`, `supplier_code`, `name`, `contact_person`, `phone`, `email`, `address`, `credit_rating`, `status`) VALUES (5, 'CS-SUP-005', '光阱科技', '供应商联系人05', '000-00000000', 'supplier5@chipsupply.example', '区域供应中心 05', 'B', 1) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `supplier` (`id`, `supplier_code`, `name`, `contact_person`, `phone`, `email`, `address`, `credit_rating`, `status`) VALUES (6, 'CS-SUP-006', '云栈供应链', '供应商联系人06', '000-00000000', 'supplier6@chipsupply.example', '区域供应中心 06', 'A', 1) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (1, 'CS-MCU-01-01', '32位通用微控制器', 'CS-MCU-32A', '120 MHz / 256 KB Flash / 3.3 V', '片', 1, '微控制器', 18.6, 200, '芯元半导体', 'CS-MCU-32A', 'QFP-48', '工业级 -40~85°C', 100, 7, 18.6, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (1, 1, 800, 300, 'ESD-A / 干燥柜01', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (2, 'CS-MCU-01-02', '32位通用微控制器', 'CS-MCU-32A', '120 MHz / 256 KB Flash / 3.3 V', '片', 2, '微控制器', 20.09, 200, '芯元半导体', 'CS-MCU-32A', 'QFP-48', '工业级 -40~85°C', 200, 14, 20.09, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (2, 2, 1200, 300, 'ESD-A / 干燥柜01', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (3, 'CS-MCU-02-01', '低功耗微控制器', 'CS-MCU-8L', '24 MHz / 32 KB Flash / 1.8–3.6 V', '片', 2, '微控制器', 6.8, 400, '芯元半导体', 'CS-MCU-8L', 'QFN-32', '工业级 -40~85°C', 200, 14, 6.8, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (3, 3, 1600, 600, 'ESD-B / 密封料架02', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (4, 'CS-MCU-02-02', '低功耗微控制器', 'CS-MCU-8L', '24 MHz / 32 KB Flash / 1.8–3.6 V', '片', 3, '微控制器', 7.34, 400, '芯元半导体', 'CS-MCU-8L', 'QFN-32', '工业级 -40~85°C', 400, 21, 7.34, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (4, 4, 2400, 600, 'ESD-B / 密封料架02', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (5, 'CS-MEM-03-01', '串行 NOR 闪存', 'CS-NOR-128', '128 Mbit / SPI / 3.3 V', '片', 3, '存储芯片', 7.2, 200, '芯元半导体', 'CS-NOR-128', 'SOIC-8', '工业级 -40~85°C', 100, 21, 7.2, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (5, 5, 100, 300, 'ESD-C / 待上线区03', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (6, 'CS-MEM-03-02', '串行 NOR 闪存', 'CS-NOR-128', '128 Mbit / SPI / 3.3 V', '片', 4, '存储芯片', 7.78, 200, '芯元半导体', 'CS-NOR-128', 'SOIC-8', '工业级 -40~85°C', 200, 10, 7.78, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (6, 6, 1200, 300, 'ESD-C / 待上线区03', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (7, 'CS-MEM-04-01', '串行 EEPROM', 'CS-EEP-256', '256 Kbit / I²C / 1.8–5.5 V', '片', 4, '存储芯片', 2.4, 400, '芯元半导体', 'CS-EEP-256', 'TSSOP-8', '工业级 -40~85°C', 200, 10, 2.4, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (7, 7, 1600, 600, 'ESD-A / 干燥柜01', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (8, 'CS-MEM-04-02', '串行 EEPROM', 'CS-EEP-256', '256 Kbit / I²C / 1.8–5.5 V', '片', 5, '存储芯片', 2.59, 400, '芯元半导体', 'CS-EEP-256', 'TSSOP-8', '工业级 -40~85°C', 400, 28, 2.59, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (8, 8, 2400, 600, 'ESD-A / 干燥柜01', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (9, 'CS-PMIC-05-01', '同步降压转换器', 'CS-BUCK-3A', '4.5–24 V 输入 / 3 A / 500 kHz', '片', 5, '电源管理', 4.8, 200, '芯元半导体', 'CS-BUCK-3A', 'QFN-16', '工业级 -40~85°C', 100, 28, 4.8, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (9, 9, 800, 300, 'ESD-B / 密封料架02', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (10, 'CS-PMIC-05-02', '同步降压转换器', 'CS-BUCK-3A', '4.5–24 V 输入 / 3 A / 500 kHz', '片', 6, '电源管理', 5.18, 200, '芯元半导体', 'CS-BUCK-3A', 'QFN-16', '工业级 -40~85°C', 200, 12, 5.18, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (10, 10, 100, 300, 'ESD-B / 密封料架02', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (11, 'CS-PMIC-06-01', '低噪声线性稳压器', 'CS-LDO-500', '3.3 V 输出 / 500 mA / 低噪声', '片', 6, '电源管理', 1.25, 1000, '芯元半导体', 'CS-LDO-500', 'SOT-23-5', '工业级 -40~85°C', 500, 12, 1.25, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (11, 11, 4000, 1500, 'ESD-C / 待上线区03', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (12, 'CS-PMIC-06-02', '低噪声线性稳压器', 'CS-LDO-500', '3.3 V 输出 / 500 mA / 低噪声', '片', 1, '电源管理', 1.35, 1000, '芯元半导体', 'CS-LDO-500', 'SOT-23-5', '工业级 -40~85°C', 1000, 7, 1.35, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (12, 12, 6000, 1500, 'ESD-C / 待上线区03', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (13, 'CS-ANA-07-01', '精密模数转换器', 'CS-ADC-16', '16 bit / 250 kSPS / SPI', '片', 1, '模拟芯片', 22.5, 100, '芯元半导体', 'CS-ADC-16', 'TSSOP-16', '工业级 -40~85°C', 50, 7, 22.5, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (13, 13, 400, 150, 'ESD-A / 干燥柜01', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (14, 'CS-ANA-07-02', '精密模数转换器', 'CS-ADC-16', '16 bit / 250 kSPS / SPI', '片', 2, '模拟芯片', 24.3, 100, '芯元半导体', 'CS-ADC-16', 'TSSOP-16', '工业级 -40~85°C', 100, 14, 24.3, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (14, 14, 600, 150, 'ESD-A / 干燥柜01', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (15, 'CS-ANA-08-01', '双路运算放大器', 'CS-OPA-02', '10 MHz / 低失调 / 轨到轨', '片', 2, '模拟芯片', 3.8, 200, '芯元半导体', 'CS-OPA-02', 'SOIC-8', '工业级 -40~85°C', 100, 14, 3.8, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (15, 15, 100, 300, 'ESD-B / 密封料架02', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (16, 'CS-ANA-08-02', '双路运算放大器', 'CS-OPA-02', '10 MHz / 低失调 / 轨到轨', '片', 3, '模拟芯片', 4.1, 200, '芯元半导体', 'CS-OPA-02', 'SOIC-8', '工业级 -40~85°C', 200, 21, 4.1, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (16, 16, 1200, 300, 'ESD-B / 密封料架02', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (17, 'CS-IF-09-01', 'CAN 总线收发器', 'CS-CAN-01', '1 Mbit/s / 3.3 V / 待机模式', '片', 3, '接口芯片', 5.6, 200, '芯元半导体', 'CS-CAN-01', 'SOIC-8', '工业级 -40~85°C', 100, 21, 5.6, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (17, 17, 800, 300, 'ESD-C / 待上线区03', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (18, 'CS-IF-09-02', 'CAN 总线收发器', 'CS-CAN-01', '1 Mbit/s / 3.3 V / 待机模式', '片', 4, '接口芯片', 6.05, 200, '芯元半导体', 'CS-CAN-01', 'SOIC-8', '工业级 -40~85°C', 200, 10, 6.05, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (18, 18, 1200, 300, 'ESD-C / 待上线区03', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (19, 'CS-IF-10-01', 'RS485 收发器', 'CS-RS485-01', '半双工 / 10 Mbit/s / 3.3 V', '片', 4, '接口芯片', 2.95, 400, '芯元半导体', 'CS-RS485-01', 'SOIC-8', '工业级 -40~85°C', 200, 10, 2.95, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (19, 19, 1600, 600, 'ESD-A / 干燥柜01', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (20, 'CS-IF-10-02', 'RS485 收发器', 'CS-RS485-01', '半双工 / 10 Mbit/s / 3.3 V', '片', 5, '接口芯片', 3.19, 400, '芯元半导体', 'CS-RS485-01', 'SOIC-8', '工业级 -40~85°C', 400, 28, 3.19, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (20, 20, 200, 600, 'ESD-A / 干燥柜01', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (21, 'CS-SNS-11-01', '数字温度传感器', 'CS-TEMP-01', '±0.5 °C（标称参数）/ I²C', '片', 5, '传感芯片', 4.1, 200, '芯元半导体', 'CS-TEMP-01', 'DFN-6', '工业级 -40~85°C', 100, 28, 4.1, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (21, 21, 800, 300, 'ESD-B / 密封料架02', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (22, 'CS-SNS-11-02', '数字温度传感器', 'CS-TEMP-01', '±0.5 °C（标称参数）/ I²C', '片', 6, '传感芯片', 4.43, 200, '芯元半导体', 'CS-TEMP-01', 'DFN-6', '工业级 -40~85°C', 200, 12, 4.43, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (22, 22, 1200, 300, 'ESD-B / 密封料架02', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (23, 'CS-SNS-12-01', '六轴惯性传感器', 'CS-IMU-06', '三轴加速度 / 三轴陀螺仪 / SPI', '片', 6, '传感芯片', 15.8, 200, '芯元半导体', 'CS-IMU-06', 'LGA-14', '工业级 -40~85°C', 100, 12, 15.8, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (23, 23, 800, 300, 'ESD-C / 待上线区03', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `part` (`id`, `part_code`, `name`, `model`, `specification`, `unit`, `supplier_id`, `category`, `purchase_price`, `stock_warning_value`, `manufacturer`, `manufacturer_part_number`, `package_type`, `temperature_grade`, `min_order_quantity`, `lead_time_days`, `suggested_retail_price`, `description`) VALUES (24, 'CS-SNS-12-02', '六轴惯性传感器', 'CS-IMU-06', '三轴加速度 / 三轴陀螺仪 / SPI', '片', 1, '传感芯片', 17.06, 200, '芯元半导体', 'CS-IMU-06', 'LGA-14', '工业级 -40~85°C', 200, 7, 17.06, '预置业务数据已脱敏，仅用于本地初始化、接口联调与流程验证，不对应真实企业或交易。') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `inventory` (`id`, `part_id`, `current_quantity`, `safety_stock`, `warehouse_location`, `last_inbound_time`) VALUES (24, 24, 1200, 300, 'ESD-C / 待上线区03', DATE_SUB(NOW(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `customer` (`id`, `customer_code`, `name`, `customer_type`, `contact_person`, `email`, `address`) VALUES (1, 'CS-CUS-001', '嵌入式方案事业部', 1, '业务联系人', 'customer1@chipsupply.example', '区域运营中心') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `customer` (`id`, `customer_code`, `name`, `customer_type`, `contact_person`, `email`, `address`) VALUES (2, 'CS-CUS-002', '电子制造事业部', 2, '业务联系人', 'customer2@chipsupply.example', '区域运营中心') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `customer` (`id`, `customer_code`, `name`, `customer_type`, `contact_person`, `email`, `address`) VALUES (3, 'CS-CUS-003', '智能传感研发中心', 3, '业务联系人', 'customer3@chipsupply.example', '区域运营中心') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (1, 'CS-PO-0001', 5580.00, 1, DATE_SUB(CURDATE(), INTERVAL 0 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 0 DAY), INTERVAL 7 DAY), NULL, 2, '芯片采购 / CS-MCU-32A / 第1批', DATE_SUB(CURDATE(), INTERVAL 0 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (1, 1, 1, 300, 18.60, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 0 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (2, 'CS-PO-0002', 16072.00, 2, DATE_SUB(CURDATE(), INTERVAL 1 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 1 DAY), INTERVAL 14 DAY), NULL, 2, '芯片采购 / CS-MCU-32A / 第1批', DATE_SUB(CURDATE(), INTERVAL 1 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (2, 2, 2, 800, 20.09, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 1 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (3, 'CS-PO-0003', 6800.00, 3, DATE_SUB(CURDATE(), INTERVAL 2 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 2 DAY), INTERVAL 14 DAY), NULL, 2, '芯片采购 / CS-MCU-8L / 第1批', DATE_SUB(CURDATE(), INTERVAL 2 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (3, 3, 3, 1000, 6.80, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 2 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (3, 3, '芯达供应链物流', 'CS-ESD-00003', 2, DATE_SUB(CURDATE(), INTERVAL 2 DAY), NULL, '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (4, 'CS-PO-0004', 5872.00, 4, DATE_SUB(CURDATE(), INTERVAL 3 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 3 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 0 DAY), 2, '芯片采购 / CS-MCU-8L / 第1批', DATE_SUB(CURDATE(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (4, 4, 4, 800, 7.34, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 3 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (4, 4, '芯达供应链物流', 'CS-ESD-00004', 3, DATE_SUB(CURDATE(), INTERVAL 3 DAY), DATE_SUB(CURDATE(), INTERVAL 0 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (5, 'CS-PO-0005', 2160.00, 4, DATE_SUB(CURDATE(), INTERVAL 4 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 4 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 0 DAY), 2, '芯片采购 / CS-NOR-128 / 第1批', DATE_SUB(CURDATE(), INTERVAL 4 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (5, 5, 5, 300, 7.20, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 4 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (5, 5, '芯达供应链物流', 'CS-ESD-00005', 3, DATE_SUB(CURDATE(), INTERVAL 4 DAY), DATE_SUB(CURDATE(), INTERVAL 0 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (6, 'CS-PO-0006', 6224.00, 5, DATE_SUB(CURDATE(), INTERVAL 5 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 5 DAY), INTERVAL 10 DAY), NULL, 2, '芯片采购 / CS-NOR-128 / 第1批', DATE_SUB(CURDATE(), INTERVAL 5 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (6, 6, 6, 800, 7.78, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 5 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (7, 'CS-PO-0007', 2400.00, 1, DATE_SUB(CURDATE(), INTERVAL 6 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 6 DAY), INTERVAL 10 DAY), NULL, 2, '芯片采购 / CS-EEP-256 / 第1批', DATE_SUB(CURDATE(), INTERVAL 6 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (7, 7, 7, 1000, 2.40, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 6 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (8, 'CS-PO-0008', 2072.00, 2, DATE_SUB(CURDATE(), INTERVAL 7 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 7 DAY), INTERVAL 28 DAY), NULL, 2, '芯片采购 / CS-EEP-256 / 第1批', DATE_SUB(CURDATE(), INTERVAL 7 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (8, 8, 8, 800, 2.59, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 7 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (9, 'CS-PO-0009', 1440.00, 3, DATE_SUB(CURDATE(), INTERVAL 8 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 8 DAY), INTERVAL 28 DAY), NULL, 2, '芯片采购 / CS-BUCK-3A / 第1批', DATE_SUB(CURDATE(), INTERVAL 8 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (9, 9, 9, 300, 4.80, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 8 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (9, 9, '芯达供应链物流', 'CS-ESD-00009', 2, DATE_SUB(CURDATE(), INTERVAL 8 DAY), NULL, '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (10, 'CS-PO-0010', 4144.00, 4, DATE_SUB(CURDATE(), INTERVAL 9 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 9 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 2 DAY), 2, '芯片采购 / CS-BUCK-3A / 第1批', DATE_SUB(CURDATE(), INTERVAL 9 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (10, 10, 10, 800, 5.18, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 9 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (10, 10, '芯达供应链物流', 'CS-ESD-00010', 3, DATE_SUB(CURDATE(), INTERVAL 9 DAY), DATE_SUB(CURDATE(), INTERVAL 2 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (11, 'CS-PO-0011', 3125.00, 4, DATE_SUB(CURDATE(), INTERVAL 10 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 10 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 3 DAY), 2, '芯片采购 / CS-LDO-500 / 第1批', DATE_SUB(CURDATE(), INTERVAL 10 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (11, 11, 11, 2500, 1.25, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 10 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (11, 11, '芯达供应链物流', 'CS-ESD-00011', 3, DATE_SUB(CURDATE(), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 3 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (12, 'CS-PO-0012', 2700.00, 5, DATE_SUB(CURDATE(), INTERVAL 11 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 11 DAY), INTERVAL 7 DAY), NULL, 2, '芯片采购 / CS-LDO-500 / 第1批', DATE_SUB(CURDATE(), INTERVAL 11 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (12, 12, 12, 2000, 1.35, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 11 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (13, 'CS-PO-0013', 3408.00, 4, DATE_SUB(CURDATE(), INTERVAL 30 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 30 DAY), INTERVAL 7 DAY), DATE_SUB(CURDATE(), INTERVAL 23 DAY), 2, '芯片采购 / CS-ADC-16 / 第2批', DATE_SUB(CURDATE(), INTERVAL 30 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (13, 13, 13, 150, 22.72, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 30 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (13, 13, '芯达供应链物流', 'CS-ESD-00013', 3, DATE_SUB(CURDATE(), INTERVAL 30 DAY), DATE_SUB(CURDATE(), INTERVAL 23 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (14, 'CS-PO-0014', 9816.00, 4, DATE_SUB(CURDATE(), INTERVAL 31 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 31 DAY), INTERVAL 14 DAY), DATE_SUB(CURDATE(), INTERVAL 24 DAY), 2, '芯片采购 / CS-ADC-16 / 第2批', DATE_SUB(CURDATE(), INTERVAL 31 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (14, 14, 14, 400, 24.54, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 31 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (14, 14, '芯达供应链物流', 'CS-ESD-00014', 3, DATE_SUB(CURDATE(), INTERVAL 31 DAY), DATE_SUB(CURDATE(), INTERVAL 24 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (15, 'CS-PO-0015', 1920.00, 4, DATE_SUB(CURDATE(), INTERVAL 32 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 32 DAY), INTERVAL 14 DAY), DATE_SUB(CURDATE(), INTERVAL 25 DAY), 2, '芯片采购 / CS-OPA-02 / 第2批', DATE_SUB(CURDATE(), INTERVAL 32 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (15, 15, 15, 500, 3.84, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 32 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (15, 15, '芯达供应链物流', 'CS-ESD-00015', 3, DATE_SUB(CURDATE(), INTERVAL 32 DAY), DATE_SUB(CURDATE(), INTERVAL 25 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (16, 'CS-PO-0016', 1656.00, 4, DATE_SUB(CURDATE(), INTERVAL 33 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 33 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 26 DAY), 2, '芯片采购 / CS-OPA-02 / 第2批', DATE_SUB(CURDATE(), INTERVAL 33 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (16, 16, 16, 400, 4.14, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 33 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (16, 16, '芯达供应链物流', 'CS-ESD-00016', 3, DATE_SUB(CURDATE(), INTERVAL 33 DAY), DATE_SUB(CURDATE(), INTERVAL 26 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (17, 'CS-PO-0017', 1698.00, 4, DATE_SUB(CURDATE(), INTERVAL 34 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 34 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 27 DAY), 2, '芯片采购 / CS-CAN-01 / 第2批', DATE_SUB(CURDATE(), INTERVAL 34 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (17, 17, 17, 300, 5.66, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 34 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (17, 17, '芯达供应链物流', 'CS-ESD-00017', 3, DATE_SUB(CURDATE(), INTERVAL 34 DAY), DATE_SUB(CURDATE(), INTERVAL 27 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (18, 'CS-PO-0018', 4888.00, 4, DATE_SUB(CURDATE(), INTERVAL 35 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 35 DAY), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 28 DAY), 2, '芯片采购 / CS-CAN-01 / 第2批', DATE_SUB(CURDATE(), INTERVAL 35 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (18, 18, 18, 800, 6.11, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 35 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (18, 18, '芯达供应链物流', 'CS-ESD-00018', 3, DATE_SUB(CURDATE(), INTERVAL 35 DAY), DATE_SUB(CURDATE(), INTERVAL 28 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (19, 'CS-PO-0019', 2980.00, 4, DATE_SUB(CURDATE(), INTERVAL 36 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 36 DAY), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 29 DAY), 2, '芯片采购 / CS-RS485-01 / 第2批', DATE_SUB(CURDATE(), INTERVAL 36 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (19, 19, 19, 1000, 2.98, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 36 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (19, 19, '芯达供应链物流', 'CS-ESD-00019', 3, DATE_SUB(CURDATE(), INTERVAL 36 DAY), DATE_SUB(CURDATE(), INTERVAL 29 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (20, 'CS-PO-0020', 2576.00, 4, DATE_SUB(CURDATE(), INTERVAL 37 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 37 DAY), INTERVAL 28 DAY), DATE_SUB(CURDATE(), INTERVAL 30 DAY), 2, '芯片采购 / CS-RS485-01 / 第2批', DATE_SUB(CURDATE(), INTERVAL 37 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (20, 20, 20, 800, 3.22, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 37 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (20, 20, '芯达供应链物流', 'CS-ESD-00020', 3, DATE_SUB(CURDATE(), INTERVAL 37 DAY), DATE_SUB(CURDATE(), INTERVAL 30 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (21, 'CS-PO-0021', 1242.00, 4, DATE_SUB(CURDATE(), INTERVAL 38 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 38 DAY), INTERVAL 28 DAY), DATE_SUB(CURDATE(), INTERVAL 31 DAY), 2, '芯片采购 / CS-TEMP-01 / 第2批', DATE_SUB(CURDATE(), INTERVAL 38 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (21, 21, 21, 300, 4.14, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 38 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (21, 21, '芯达供应链物流', 'CS-ESD-00021', 3, DATE_SUB(CURDATE(), INTERVAL 38 DAY), DATE_SUB(CURDATE(), INTERVAL 31 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (22, 'CS-PO-0022', 3576.00, 4, DATE_SUB(CURDATE(), INTERVAL 39 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 39 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 32 DAY), 2, '芯片采购 / CS-TEMP-01 / 第2批', DATE_SUB(CURDATE(), INTERVAL 39 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (22, 22, 22, 800, 4.47, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 39 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (22, 22, '芯达供应链物流', 'CS-ESD-00022', 3, DATE_SUB(CURDATE(), INTERVAL 39 DAY), DATE_SUB(CURDATE(), INTERVAL 32 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (23, 'CS-PO-0023', 7980.00, 4, DATE_SUB(CURDATE(), INTERVAL 40 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 40 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 33 DAY), 2, '芯片采购 / CS-IMU-06 / 第2批', DATE_SUB(CURDATE(), INTERVAL 40 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (23, 23, 23, 500, 15.96, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 40 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (23, 23, '芯达供应链物流', 'CS-ESD-00023', 3, DATE_SUB(CURDATE(), INTERVAL 40 DAY), DATE_SUB(CURDATE(), INTERVAL 33 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (24, 'CS-PO-0024', 6892.00, 4, DATE_SUB(CURDATE(), INTERVAL 41 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 41 DAY), INTERVAL 7 DAY), DATE_SUB(CURDATE(), INTERVAL 34 DAY), 2, '芯片采购 / CS-IMU-06 / 第2批', DATE_SUB(CURDATE(), INTERVAL 41 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (24, 24, 24, 400, 17.23, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 41 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (24, 24, '芯达供应链物流', 'CS-ESD-00024', 3, DATE_SUB(CURDATE(), INTERVAL 41 DAY), DATE_SUB(CURDATE(), INTERVAL 34 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (25, 'CS-PO-0025', 5691.00, 4, DATE_SUB(CURDATE(), INTERVAL 60 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 60 DAY), INTERVAL 7 DAY), DATE_SUB(CURDATE(), INTERVAL 53 DAY), 2, '芯片采购 / CS-MCU-32A / 第3批', DATE_SUB(CURDATE(), INTERVAL 60 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (25, 25, 1, 300, 18.97, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 60 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (25, 25, '芯达供应链物流', 'CS-ESD-00025', 3, DATE_SUB(CURDATE(), INTERVAL 60 DAY), DATE_SUB(CURDATE(), INTERVAL 53 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (26, 'CS-PO-0026', 16392.00, 4, DATE_SUB(CURDATE(), INTERVAL 61 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 61 DAY), INTERVAL 14 DAY), DATE_SUB(CURDATE(), INTERVAL 54 DAY), 2, '芯片采购 / CS-MCU-32A / 第3批', DATE_SUB(CURDATE(), INTERVAL 61 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (26, 26, 2, 800, 20.49, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 61 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (26, 26, '芯达供应链物流', 'CS-ESD-00026', 3, DATE_SUB(CURDATE(), INTERVAL 61 DAY), DATE_SUB(CURDATE(), INTERVAL 54 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (27, 'CS-PO-0027', 6940.00, 4, DATE_SUB(CURDATE(), INTERVAL 62 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 62 DAY), INTERVAL 14 DAY), DATE_SUB(CURDATE(), INTERVAL 55 DAY), 2, '芯片采购 / CS-MCU-8L / 第3批', DATE_SUB(CURDATE(), INTERVAL 62 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (27, 27, 3, 1000, 6.94, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 62 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (27, 27, '芯达供应链物流', 'CS-ESD-00027', 3, DATE_SUB(CURDATE(), INTERVAL 62 DAY), DATE_SUB(CURDATE(), INTERVAL 55 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (28, 'CS-PO-0028', 5992.00, 4, DATE_SUB(CURDATE(), INTERVAL 63 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 63 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 56 DAY), 2, '芯片采购 / CS-MCU-8L / 第3批', DATE_SUB(CURDATE(), INTERVAL 63 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (28, 28, 4, 800, 7.49, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 63 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (28, 28, '芯达供应链物流', 'CS-ESD-00028', 3, DATE_SUB(CURDATE(), INTERVAL 63 DAY), DATE_SUB(CURDATE(), INTERVAL 56 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (29, 'CS-PO-0029', 2202.00, 4, DATE_SUB(CURDATE(), INTERVAL 64 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 64 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 57 DAY), 2, '芯片采购 / CS-NOR-128 / 第3批', DATE_SUB(CURDATE(), INTERVAL 64 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (29, 29, 5, 300, 7.34, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 64 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (29, 29, '芯达供应链物流', 'CS-ESD-00029', 3, DATE_SUB(CURDATE(), INTERVAL 64 DAY), DATE_SUB(CURDATE(), INTERVAL 57 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (30, 'CS-PO-0030', 6352.00, 4, DATE_SUB(CURDATE(), INTERVAL 65 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 65 DAY), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 58 DAY), 2, '芯片采购 / CS-NOR-128 / 第3批', DATE_SUB(CURDATE(), INTERVAL 65 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (30, 30, 6, 800, 7.94, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 65 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (30, 30, '芯达供应链物流', 'CS-ESD-00030', 3, DATE_SUB(CURDATE(), INTERVAL 65 DAY), DATE_SUB(CURDATE(), INTERVAL 58 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (31, 'CS-PO-0031', 2450.00, 4, DATE_SUB(CURDATE(), INTERVAL 66 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 66 DAY), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 59 DAY), 2, '芯片采购 / CS-EEP-256 / 第3批', DATE_SUB(CURDATE(), INTERVAL 66 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (31, 31, 7, 1000, 2.45, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 66 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (31, 31, '芯达供应链物流', 'CS-ESD-00031', 3, DATE_SUB(CURDATE(), INTERVAL 66 DAY), DATE_SUB(CURDATE(), INTERVAL 59 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (32, 'CS-PO-0032', 2112.00, 4, DATE_SUB(CURDATE(), INTERVAL 67 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 67 DAY), INTERVAL 28 DAY), DATE_SUB(CURDATE(), INTERVAL 60 DAY), 2, '芯片采购 / CS-EEP-256 / 第3批', DATE_SUB(CURDATE(), INTERVAL 67 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (32, 32, 8, 800, 2.64, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 67 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (32, 32, '芯达供应链物流', 'CS-ESD-00032', 3, DATE_SUB(CURDATE(), INTERVAL 67 DAY), DATE_SUB(CURDATE(), INTERVAL 60 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (33, 'CS-PO-0033', 1470.00, 4, DATE_SUB(CURDATE(), INTERVAL 68 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 68 DAY), INTERVAL 28 DAY), DATE_SUB(CURDATE(), INTERVAL 61 DAY), 2, '芯片采购 / CS-BUCK-3A / 第3批', DATE_SUB(CURDATE(), INTERVAL 68 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (33, 33, 9, 300, 4.90, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 68 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (33, 33, '芯达供应链物流', 'CS-ESD-00033', 3, DATE_SUB(CURDATE(), INTERVAL 68 DAY), DATE_SUB(CURDATE(), INTERVAL 61 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (34, 'CS-PO-0034', 4224.00, 4, DATE_SUB(CURDATE(), INTERVAL 69 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 69 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 62 DAY), 2, '芯片采购 / CS-BUCK-3A / 第3批', DATE_SUB(CURDATE(), INTERVAL 69 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (34, 34, 10, 800, 5.28, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 69 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (34, 34, '芯达供应链物流', 'CS-ESD-00034', 3, DATE_SUB(CURDATE(), INTERVAL 69 DAY), DATE_SUB(CURDATE(), INTERVAL 62 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (35, 'CS-PO-0035', 3200.00, 4, DATE_SUB(CURDATE(), INTERVAL 70 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 70 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 63 DAY), 2, '芯片采购 / CS-LDO-500 / 第3批', DATE_SUB(CURDATE(), INTERVAL 70 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (35, 35, 11, 2500, 1.28, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 70 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (35, 35, '芯达供应链物流', 'CS-ESD-00035', 3, DATE_SUB(CURDATE(), INTERVAL 70 DAY), DATE_SUB(CURDATE(), INTERVAL 63 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (36, 'CS-PO-0036', 2760.00, 4, DATE_SUB(CURDATE(), INTERVAL 71 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 71 DAY), INTERVAL 7 DAY), DATE_SUB(CURDATE(), INTERVAL 64 DAY), 2, '芯片采购 / CS-LDO-500 / 第3批', DATE_SUB(CURDATE(), INTERVAL 71 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (36, 36, 12, 2000, 1.38, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 71 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (36, 36, '芯达供应链物流', 'CS-ESD-00036', 3, DATE_SUB(CURDATE(), INTERVAL 71 DAY), DATE_SUB(CURDATE(), INTERVAL 64 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (37, 'CS-PO-0037', 3477.00, 4, DATE_SUB(CURDATE(), INTERVAL 90 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 90 DAY), INTERVAL 7 DAY), DATE_SUB(CURDATE(), INTERVAL 83 DAY), 2, '芯片采购 / CS-ADC-16 / 第4批', DATE_SUB(CURDATE(), INTERVAL 90 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (37, 37, 13, 150, 23.18, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 90 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (37, 37, '芯达供应链物流', 'CS-ESD-00037', 3, DATE_SUB(CURDATE(), INTERVAL 90 DAY), DATE_SUB(CURDATE(), INTERVAL 83 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (38, 'CS-PO-0038', 10012.00, 4, DATE_SUB(CURDATE(), INTERVAL 91 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 91 DAY), INTERVAL 14 DAY), DATE_SUB(CURDATE(), INTERVAL 84 DAY), 2, '芯片采购 / CS-ADC-16 / 第4批', DATE_SUB(CURDATE(), INTERVAL 91 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (38, 38, 14, 400, 25.03, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 91 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (38, 38, '芯达供应链物流', 'CS-ESD-00038', 3, DATE_SUB(CURDATE(), INTERVAL 91 DAY), DATE_SUB(CURDATE(), INTERVAL 84 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (39, 'CS-PO-0039', 1955.00, 4, DATE_SUB(CURDATE(), INTERVAL 92 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 92 DAY), INTERVAL 14 DAY), DATE_SUB(CURDATE(), INTERVAL 85 DAY), 2, '芯片采购 / CS-OPA-02 / 第4批', DATE_SUB(CURDATE(), INTERVAL 92 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (39, 39, 15, 500, 3.91, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 92 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (39, 39, '芯达供应链物流', 'CS-ESD-00039', 3, DATE_SUB(CURDATE(), INTERVAL 92 DAY), DATE_SUB(CURDATE(), INTERVAL 85 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (40, 'CS-PO-0040', 1688.00, 4, DATE_SUB(CURDATE(), INTERVAL 93 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 93 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 86 DAY), 2, '芯片采购 / CS-OPA-02 / 第4批', DATE_SUB(CURDATE(), INTERVAL 93 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (40, 40, 16, 400, 4.22, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 93 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (40, 40, '芯达供应链物流', 'CS-ESD-00040', 3, DATE_SUB(CURDATE(), INTERVAL 93 DAY), DATE_SUB(CURDATE(), INTERVAL 86 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (41, 'CS-PO-0041', 1731.00, 4, DATE_SUB(CURDATE(), INTERVAL 94 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 94 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 87 DAY), 2, '芯片采购 / CS-CAN-01 / 第4批', DATE_SUB(CURDATE(), INTERVAL 94 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (41, 41, 17, 300, 5.77, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 94 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (41, 41, '芯达供应链物流', 'CS-ESD-00041', 3, DATE_SUB(CURDATE(), INTERVAL 94 DAY), DATE_SUB(CURDATE(), INTERVAL 87 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (42, 'CS-PO-0042', 4984.00, 4, DATE_SUB(CURDATE(), INTERVAL 95 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 95 DAY), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 88 DAY), 2, '芯片采购 / CS-CAN-01 / 第4批', DATE_SUB(CURDATE(), INTERVAL 95 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (42, 42, 18, 800, 6.23, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 95 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (42, 42, '芯达供应链物流', 'CS-ESD-00042', 3, DATE_SUB(CURDATE(), INTERVAL 95 DAY), DATE_SUB(CURDATE(), INTERVAL 88 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (43, 'CS-PO-0043', 3040.00, 4, DATE_SUB(CURDATE(), INTERVAL 96 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 96 DAY), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 89 DAY), 2, '芯片采购 / CS-RS485-01 / 第4批', DATE_SUB(CURDATE(), INTERVAL 96 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (43, 43, 19, 1000, 3.04, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 96 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (43, 43, '芯达供应链物流', 'CS-ESD-00043', 3, DATE_SUB(CURDATE(), INTERVAL 96 DAY), DATE_SUB(CURDATE(), INTERVAL 89 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (44, 'CS-PO-0044', 2632.00, 4, DATE_SUB(CURDATE(), INTERVAL 97 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 97 DAY), INTERVAL 28 DAY), DATE_SUB(CURDATE(), INTERVAL 90 DAY), 2, '芯片采购 / CS-RS485-01 / 第4批', DATE_SUB(CURDATE(), INTERVAL 97 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (44, 44, 20, 800, 3.29, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 97 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (44, 44, '芯达供应链物流', 'CS-ESD-00044', 3, DATE_SUB(CURDATE(), INTERVAL 97 DAY), DATE_SUB(CURDATE(), INTERVAL 90 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (45, 'CS-PO-0045', 1266.00, 4, DATE_SUB(CURDATE(), INTERVAL 98 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 98 DAY), INTERVAL 28 DAY), DATE_SUB(CURDATE(), INTERVAL 91 DAY), 2, '芯片采购 / CS-TEMP-01 / 第4批', DATE_SUB(CURDATE(), INTERVAL 98 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (45, 45, 21, 300, 4.22, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 98 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (45, 45, '芯达供应链物流', 'CS-ESD-00045', 3, DATE_SUB(CURDATE(), INTERVAL 98 DAY), DATE_SUB(CURDATE(), INTERVAL 91 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (46, 'CS-PO-0046', 3648.00, 4, DATE_SUB(CURDATE(), INTERVAL 99 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 99 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 92 DAY), 2, '芯片采购 / CS-TEMP-01 / 第4批', DATE_SUB(CURDATE(), INTERVAL 99 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (46, 46, 22, 800, 4.56, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 99 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (46, 46, '芯达供应链物流', 'CS-ESD-00046', 3, DATE_SUB(CURDATE(), INTERVAL 99 DAY), DATE_SUB(CURDATE(), INTERVAL 92 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (47, 'CS-PO-0047', 8135.00, 4, DATE_SUB(CURDATE(), INTERVAL 100 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 100 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 93 DAY), 2, '芯片采购 / CS-IMU-06 / 第4批', DATE_SUB(CURDATE(), INTERVAL 100 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (47, 47, 23, 500, 16.27, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 100 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (47, 47, '芯达供应链物流', 'CS-ESD-00047', 3, DATE_SUB(CURDATE(), INTERVAL 100 DAY), DATE_SUB(CURDATE(), INTERVAL 93 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (48, 'CS-PO-0048', 7028.00, 4, DATE_SUB(CURDATE(), INTERVAL 101 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 101 DAY), INTERVAL 7 DAY), DATE_SUB(CURDATE(), INTERVAL 94 DAY), 2, '芯片采购 / CS-IMU-06 / 第4批', DATE_SUB(CURDATE(), INTERVAL 101 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (48, 48, 24, 400, 17.57, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 101 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (48, 48, '芯达供应链物流', 'CS-ESD-00048', 3, DATE_SUB(CURDATE(), INTERVAL 101 DAY), DATE_SUB(CURDATE(), INTERVAL 94 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (49, 'CS-PO-0049', 5802.00, 4, DATE_SUB(CURDATE(), INTERVAL 120 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 120 DAY), INTERVAL 7 DAY), DATE_SUB(CURDATE(), INTERVAL 113 DAY), 2, '芯片采购 / CS-MCU-32A / 第5批', DATE_SUB(CURDATE(), INTERVAL 120 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (49, 49, 1, 300, 19.34, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 120 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (49, 49, '芯达供应链物流', 'CS-ESD-00049', 3, DATE_SUB(CURDATE(), INTERVAL 120 DAY), DATE_SUB(CURDATE(), INTERVAL 113 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (50, 'CS-PO-0050', 16712.00, 4, DATE_SUB(CURDATE(), INTERVAL 121 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 121 DAY), INTERVAL 14 DAY), DATE_SUB(CURDATE(), INTERVAL 114 DAY), 2, '芯片采购 / CS-MCU-32A / 第5批', DATE_SUB(CURDATE(), INTERVAL 121 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (50, 50, 2, 800, 20.89, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 121 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (50, 50, '芯达供应链物流', 'CS-ESD-00050', 3, DATE_SUB(CURDATE(), INTERVAL 121 DAY), DATE_SUB(CURDATE(), INTERVAL 114 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (51, 'CS-PO-0051', 7070.00, 4, DATE_SUB(CURDATE(), INTERVAL 122 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 122 DAY), INTERVAL 14 DAY), DATE_SUB(CURDATE(), INTERVAL 115 DAY), 2, '芯片采购 / CS-MCU-8L / 第5批', DATE_SUB(CURDATE(), INTERVAL 122 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (51, 51, 3, 1000, 7.07, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 122 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (51, 51, '芯达供应链物流', 'CS-ESD-00051', 3, DATE_SUB(CURDATE(), INTERVAL 122 DAY), DATE_SUB(CURDATE(), INTERVAL 115 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (52, 'CS-PO-0052', 6104.00, 4, DATE_SUB(CURDATE(), INTERVAL 123 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 123 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 116 DAY), 2, '芯片采购 / CS-MCU-8L / 第5批', DATE_SUB(CURDATE(), INTERVAL 123 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (52, 52, 4, 800, 7.63, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 123 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (52, 52, '芯达供应链物流', 'CS-ESD-00052', 3, DATE_SUB(CURDATE(), INTERVAL 123 DAY), DATE_SUB(CURDATE(), INTERVAL 116 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (53, 'CS-PO-0053', 2247.00, 4, DATE_SUB(CURDATE(), INTERVAL 124 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 124 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 117 DAY), 2, '芯片采购 / CS-NOR-128 / 第5批', DATE_SUB(CURDATE(), INTERVAL 124 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (53, 53, 5, 300, 7.49, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 124 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (53, 53, '芯达供应链物流', 'CS-ESD-00053', 3, DATE_SUB(CURDATE(), INTERVAL 124 DAY), DATE_SUB(CURDATE(), INTERVAL 117 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (54, 'CS-PO-0054', 6472.00, 4, DATE_SUB(CURDATE(), INTERVAL 125 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 125 DAY), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 118 DAY), 2, '芯片采购 / CS-NOR-128 / 第5批', DATE_SUB(CURDATE(), INTERVAL 125 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (54, 54, 6, 800, 8.09, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 125 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (54, 54, '芯达供应链物流', 'CS-ESD-00054', 3, DATE_SUB(CURDATE(), INTERVAL 125 DAY), DATE_SUB(CURDATE(), INTERVAL 118 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (55, 'CS-PO-0055', 2500.00, 4, DATE_SUB(CURDATE(), INTERVAL 126 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 126 DAY), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 119 DAY), 2, '芯片采购 / CS-EEP-256 / 第5批', DATE_SUB(CURDATE(), INTERVAL 126 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (55, 55, 7, 1000, 2.50, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 126 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (55, 55, '芯达供应链物流', 'CS-ESD-00055', 3, DATE_SUB(CURDATE(), INTERVAL 126 DAY), DATE_SUB(CURDATE(), INTERVAL 119 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (56, 'CS-PO-0056', 2152.00, 4, DATE_SUB(CURDATE(), INTERVAL 127 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 127 DAY), INTERVAL 28 DAY), DATE_SUB(CURDATE(), INTERVAL 120 DAY), 2, '芯片采购 / CS-EEP-256 / 第5批', DATE_SUB(CURDATE(), INTERVAL 127 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (56, 56, 8, 800, 2.69, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 127 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (56, 56, '芯达供应链物流', 'CS-ESD-00056', 3, DATE_SUB(CURDATE(), INTERVAL 127 DAY), DATE_SUB(CURDATE(), INTERVAL 120 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (57, 'CS-PO-0057', 1497.00, 4, DATE_SUB(CURDATE(), INTERVAL 128 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 128 DAY), INTERVAL 28 DAY), DATE_SUB(CURDATE(), INTERVAL 121 DAY), 2, '芯片采购 / CS-BUCK-3A / 第5批', DATE_SUB(CURDATE(), INTERVAL 128 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (57, 57, 9, 300, 4.99, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 128 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (57, 57, '芯达供应链物流', 'CS-ESD-00057', 3, DATE_SUB(CURDATE(), INTERVAL 128 DAY), DATE_SUB(CURDATE(), INTERVAL 121 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (58, 'CS-PO-0058', 4312.00, 4, DATE_SUB(CURDATE(), INTERVAL 129 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 129 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 122 DAY), 2, '芯片采购 / CS-BUCK-3A / 第5批', DATE_SUB(CURDATE(), INTERVAL 129 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (58, 58, 10, 800, 5.39, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 129 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (58, 58, '芯达供应链物流', 'CS-ESD-00058', 3, DATE_SUB(CURDATE(), INTERVAL 129 DAY), DATE_SUB(CURDATE(), INTERVAL 122 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (59, 'CS-PO-0059', 3250.00, 4, DATE_SUB(CURDATE(), INTERVAL 130 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 130 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 123 DAY), 2, '芯片采购 / CS-LDO-500 / 第5批', DATE_SUB(CURDATE(), INTERVAL 130 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (59, 59, 11, 2500, 1.30, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 130 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (59, 59, '芯达供应链物流', 'CS-ESD-00059', 3, DATE_SUB(CURDATE(), INTERVAL 130 DAY), DATE_SUB(CURDATE(), INTERVAL 123 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (60, 'CS-PO-0060', 2800.00, 4, DATE_SUB(CURDATE(), INTERVAL 131 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 131 DAY), INTERVAL 7 DAY), DATE_SUB(CURDATE(), INTERVAL 124 DAY), 2, '芯片采购 / CS-LDO-500 / 第5批', DATE_SUB(CURDATE(), INTERVAL 131 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (60, 60, 12, 2000, 1.40, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 131 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (60, 60, '芯达供应链物流', 'CS-ESD-00060', 3, DATE_SUB(CURDATE(), INTERVAL 131 DAY), DATE_SUB(CURDATE(), INTERVAL 124 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (61, 'CS-PO-0061', 3543.00, 4, DATE_SUB(CURDATE(), INTERVAL 150 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 150 DAY), INTERVAL 7 DAY), DATE_SUB(CURDATE(), INTERVAL 143 DAY), 2, '芯片采购 / CS-ADC-16 / 第6批', DATE_SUB(CURDATE(), INTERVAL 150 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (61, 61, 13, 150, 23.62, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 150 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (61, 61, '芯达供应链物流', 'CS-ESD-00061', 3, DATE_SUB(CURDATE(), INTERVAL 150 DAY), DATE_SUB(CURDATE(), INTERVAL 143 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (62, 'CS-PO-0062', 10208.00, 4, DATE_SUB(CURDATE(), INTERVAL 151 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 151 DAY), INTERVAL 14 DAY), DATE_SUB(CURDATE(), INTERVAL 144 DAY), 2, '芯片采购 / CS-ADC-16 / 第6批', DATE_SUB(CURDATE(), INTERVAL 151 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (62, 62, 14, 400, 25.52, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 151 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (62, 62, '芯达供应链物流', 'CS-ESD-00062', 3, DATE_SUB(CURDATE(), INTERVAL 151 DAY), DATE_SUB(CURDATE(), INTERVAL 144 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (63, 'CS-PO-0063', 1995.00, 4, DATE_SUB(CURDATE(), INTERVAL 152 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 152 DAY), INTERVAL 14 DAY), DATE_SUB(CURDATE(), INTERVAL 145 DAY), 2, '芯片采购 / CS-OPA-02 / 第6批', DATE_SUB(CURDATE(), INTERVAL 152 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (63, 63, 15, 500, 3.99, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 152 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (63, 63, '芯达供应链物流', 'CS-ESD-00063', 3, DATE_SUB(CURDATE(), INTERVAL 152 DAY), DATE_SUB(CURDATE(), INTERVAL 145 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (64, 'CS-PO-0064', 1720.00, 4, DATE_SUB(CURDATE(), INTERVAL 153 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 153 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 146 DAY), 2, '芯片采购 / CS-OPA-02 / 第6批', DATE_SUB(CURDATE(), INTERVAL 153 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (64, 64, 16, 400, 4.30, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 153 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (64, 64, '芯达供应链物流', 'CS-ESD-00064', 3, DATE_SUB(CURDATE(), INTERVAL 153 DAY), DATE_SUB(CURDATE(), INTERVAL 146 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (65, 'CS-PO-0065', 1764.00, 4, DATE_SUB(CURDATE(), INTERVAL 154 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 154 DAY), INTERVAL 21 DAY), DATE_SUB(CURDATE(), INTERVAL 147 DAY), 2, '芯片采购 / CS-CAN-01 / 第6批', DATE_SUB(CURDATE(), INTERVAL 154 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (65, 65, 17, 300, 5.88, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 154 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (65, 65, '芯达供应链物流', 'CS-ESD-00065', 3, DATE_SUB(CURDATE(), INTERVAL 154 DAY), DATE_SUB(CURDATE(), INTERVAL 147 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (66, 'CS-PO-0066', 5080.00, 4, DATE_SUB(CURDATE(), INTERVAL 155 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 155 DAY), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 148 DAY), 2, '芯片采购 / CS-CAN-01 / 第6批', DATE_SUB(CURDATE(), INTERVAL 155 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (66, 66, 18, 800, 6.35, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 155 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (66, 66, '芯达供应链物流', 'CS-ESD-00066', 3, DATE_SUB(CURDATE(), INTERVAL 155 DAY), DATE_SUB(CURDATE(), INTERVAL 148 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (67, 'CS-PO-0067', 3100.00, 4, DATE_SUB(CURDATE(), INTERVAL 156 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 156 DAY), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 149 DAY), 2, '芯片采购 / CS-RS485-01 / 第6批', DATE_SUB(CURDATE(), INTERVAL 156 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (67, 67, 19, 1000, 3.10, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 156 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (67, 67, '芯达供应链物流', 'CS-ESD-00067', 3, DATE_SUB(CURDATE(), INTERVAL 156 DAY), DATE_SUB(CURDATE(), INTERVAL 149 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (68, 'CS-PO-0068', 2680.00, 4, DATE_SUB(CURDATE(), INTERVAL 157 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 157 DAY), INTERVAL 28 DAY), DATE_SUB(CURDATE(), INTERVAL 150 DAY), 2, '芯片采购 / CS-RS485-01 / 第6批', DATE_SUB(CURDATE(), INTERVAL 157 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (68, 68, 20, 800, 3.35, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 157 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (68, 68, '芯达供应链物流', 'CS-ESD-00068', 3, DATE_SUB(CURDATE(), INTERVAL 157 DAY), DATE_SUB(CURDATE(), INTERVAL 150 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (69, 'CS-PO-0069', 1290.00, 4, DATE_SUB(CURDATE(), INTERVAL 158 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 158 DAY), INTERVAL 28 DAY), DATE_SUB(CURDATE(), INTERVAL 151 DAY), 2, '芯片采购 / CS-TEMP-01 / 第6批', DATE_SUB(CURDATE(), INTERVAL 158 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (69, 69, 21, 300, 4.30, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 158 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (69, 69, '芯达供应链物流', 'CS-ESD-00069', 3, DATE_SUB(CURDATE(), INTERVAL 158 DAY), DATE_SUB(CURDATE(), INTERVAL 151 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (70, 'CS-PO-0070', 3720.00, 4, DATE_SUB(CURDATE(), INTERVAL 159 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 159 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 152 DAY), 2, '芯片采购 / CS-TEMP-01 / 第6批', DATE_SUB(CURDATE(), INTERVAL 159 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (70, 70, 22, 800, 4.65, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 159 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (70, 70, '芯达供应链物流', 'CS-ESD-00070', 3, DATE_SUB(CURDATE(), INTERVAL 159 DAY), DATE_SUB(CURDATE(), INTERVAL 152 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (71, 'CS-PO-0071', 8295.00, 4, DATE_SUB(CURDATE(), INTERVAL 160 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 160 DAY), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 153 DAY), 2, '芯片采购 / CS-IMU-06 / 第6批', DATE_SUB(CURDATE(), INTERVAL 160 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (71, 71, 23, 500, 16.59, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 160 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (71, 71, '芯达供应链物流', 'CS-ESD-00071', 3, DATE_SUB(CURDATE(), INTERVAL 160 DAY), DATE_SUB(CURDATE(), INTERVAL 153 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `purchase_order` (`id`, `order_number`, `total_amount`, `status`, `order_time`, `expected_delivery_date`, `actual_delivery_date`, `created_by`, `remark`, `create_time`) VALUES (72, 'CS-PO-0072', 7164.00, 4, DATE_SUB(CURDATE(), INTERVAL 161 DAY), DATE_ADD(DATE_SUB(CURDATE(), INTERVAL 161 DAY), INTERVAL 7 DAY), DATE_SUB(CURDATE(), INTERVAL 154 DAY), 2, '芯片采购 / CS-IMU-06 / 第6批', DATE_SUB(CURDATE(), INTERVAL 161 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `order_detail` (`id`, `order_id`, `part_id`, `quantity`, `unit_price`, `remark`, `create_time`) VALUES (72, 72, 24, 400, 17.91, '芯片采购业务数据', DATE_SUB(CURDATE(), INTERVAL 161 DAY)) ON DUPLICATE KEY UPDATE id=id;
INSERT INTO `logistics` (`id`, `order_id`, `logistics_company`, `tracking_number`, `status`, `ship_time`, `actual_arrival_time`, `receiver`, `remark`) VALUES (72, 72, '芯达供应链物流', 'CS-ESD-00072', 3, DATE_SUB(CURDATE(), INTERVAL 161 DAY), DATE_SUB(CURDATE(), INTERVAL 154 DAY), '仓储专员', '防静电袋 / 干燥剂 / 密封交接') ON DUPLICATE KEY UPDATE id=id;
INSERT IGNORE INTO `goods_receipt`
(`receipt_number`,`order_id`,`received_quantity`,`received_amount`,`received_at`,`warehouse_location`,`receiver`,`status`,`remark`)
SELECT CONCAT('GR-', LPAD(o.id, 6, '0')), o.id,
       SUM(od.quantity) - IF(MOD(o.id, 11)=0, GREATEST(1,FLOOR(SUM(od.quantity)*0.03)), 0),
       ROUND(o.total_amount - IF(MOD(o.id,11)=0,o.total_amount*0.03,0),2),
       COALESCE(CONCAT(o.actual_delivery_date,' 10:00:00'), DATE_ADD(o.order_time, INTERVAL 7 DAY)),
       'ESD-A / 验收区', '仓储专员', 'CONFIRMED', IF(MOD(o.id,11)=0,'到货短装，等待供应商补发','数量与外观验收完成')
FROM purchase_order o JOIN order_detail od ON od.order_id=o.id WHERE o.status=4 AND o.deleted=0 AND od.deleted=0 GROUP BY o.id;

INSERT IGNORE INTO `supplier_invoice`
(`invoice_number`,`order_id`,`supplier_id`,`invoice_quantity`,`invoice_amount`,`invoice_date`,`tax_rate`,`status`,`remark`)
SELECT CONCAT('INV-', LPAD(o.id, 8, '0')), o.id, MIN(p.supplier_id), SUM(od.quantity),
       ROUND(o.total_amount + IF(MOD(o.id,13)=0,88.00,0),2), COALESCE(o.actual_delivery_date, DATE(o.order_time)),
       13.00, 'RECEIVED', IF(MOD(o.id,13)=0,'发票金额包含额外费用，待采购复核','电子专票已接收')
FROM purchase_order o JOIN order_detail od ON od.order_id=o.id JOIN part p ON p.id=od.part_id
WHERE o.status=4 AND o.deleted=0 AND od.deleted=0 GROUP BY o.id;

INSERT IGNORE INTO `business_event`
(`event_id`,`trace_id`,`event_type`,`aggregate_type`,`aggregate_id`,`order_id`,`actor`,`source`,`status`,`summary`,`payload_json`,`occurred_at`)
SELECT CONCAT('EVT-SEED-CREATE-',o.id),CONCAT('TRACE-PO-',LPAD(o.id,6,'0')),'PURCHASE_ORDER_CREATED','PURCHASE_ORDER',CAST(o.id AS CHAR),o.id,'procurement_agent','procurement-service','COMPLETED',CONCAT('采购订单 ',o.order_number,' 已创建'),'{}',o.order_time FROM purchase_order o WHERE o.deleted=0;
INSERT IGNORE INTO `business_event`
(`event_id`,`trace_id`,`event_type`,`aggregate_type`,`aggregate_id`,`order_id`,`actor`,`source`,`status`,`summary`,`payload_json`,`occurred_at`)
SELECT CONCAT('EVT-SEED-RECEIPT-',o.id),CONCAT('TRACE-PO-',LPAD(o.id,6,'0')),'GOODS_RECEIPT_CONFIRMED','PURCHASE_ORDER',CAST(o.id AS CHAR),o.id,'ops_user_3','warehouse-service','COMPLETED',CONCAT('订单 ',o.order_number,' 完成到货验收'),'{}',gr.received_at FROM purchase_order o JOIN goods_receipt gr ON gr.order_id=o.id WHERE o.status=4 AND o.deleted=0;
INSERT IGNORE INTO `business_event`
(`event_id`,`trace_id`,`event_type`,`aggregate_type`,`aggregate_id`,`order_id`,`actor`,`source`,`status`,`summary`,`payload_json`,`occurred_at`)
SELECT CONCAT('EVT-SEED-INVOICE-',o.id),CONCAT('TRACE-PO-',LPAD(o.id,6,'0')),'SUPPLIER_INVOICE_RECEIVED','PURCHASE_ORDER',CAST(o.id AS CHAR),o.id,'ops_user_1','finance-service','COMPLETED',CONCAT('订单 ',o.order_number,' 已接收供应商发票'),'{}',CONCAT(si.invoice_date,' 14:00:00') FROM purchase_order o JOIN supplier_invoice si ON si.order_id=o.id WHERE o.status=4 AND o.deleted=0;
INSERT IGNORE INTO `business_event`
(`event_id`,`trace_id`,`event_type`,`aggregate_type`,`aggregate_id`,`order_id`,`actor`,`source`,`status`,`summary`,`payload_json`,`occurred_at`)
SELECT CONCAT('EVT-SEED-WORKFLOW-',o.id),CONCAT('TRACE-PO-',LPAD(o.id,6,'0')),'ORDER_STATUS_CHANGED','PURCHASE_ORDER',CAST(o.id AS CHAR),o.id,'ops_user_2','workflow-service','COMPLETED',CONCAT('订单 ',o.order_number,' 已完成审批并进入采购执行'),'{}',DATE_ADD(o.order_time,INTERVAL 1 DAY) FROM purchase_order o WHERE o.status=4 AND o.deleted=0;
INSERT IGNORE INTO `business_event`
(`event_id`,`trace_id`,`event_type`,`aggregate_type`,`aggregate_id`,`order_id`,`actor`,`source`,`status`,`summary`,`payload_json`,`occurred_at`)
SELECT CONCAT('EVT-SEED-INVENTORY-',o.id),CONCAT('TRACE-PO-',LPAD(o.id,6,'0')),'INVENTORY_INBOUND','PURCHASE_ORDER',CAST(o.id AS CHAR),o.id,'ops_user_3','inventory-service','COMPLETED',CONCAT('订单 ',o.order_number,' 对应物料已更新可用库存'),'{}',DATE_ADD(gr.received_at,INTERVAL 5 MINUTE) FROM purchase_order o JOIN goods_receipt gr ON gr.order_id=o.id WHERE o.status=4 AND o.deleted=0;

INSERT IGNORE INTO chip_dataset(version) VALUES ('chip-supply-v3');
COMMIT;
