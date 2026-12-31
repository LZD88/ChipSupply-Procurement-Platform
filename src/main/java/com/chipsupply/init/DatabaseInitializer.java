package com.chipsupply.init;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.core.annotation.Order;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** 初始化独立的芯片供应链业务库。结构和导出 SQL 共用同一来源，不覆盖已有业务数据。 */
@Component
@RequiredArgsConstructor
@Order(10)
public class DatabaseInitializer implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactionManager;
    @Value("${chipsupply.init.enabled:true}")
    private boolean enabled;
    @Value("${chipsupply.init.insert-seed-data:true}")
    private boolean seedData;

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) return;
        Integer historyReady = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema=DATABASE() AND table_name='flyway_schema_history'
                """, Integer.class);
        Integer migrationVersions = historyReady == null || historyReady == 0 ? 0 : jdbc.queryForObject("""
                SELECT COUNT(DISTINCT version) FROM flyway_schema_history
                WHERE (success=1 OR type='BASELINE') AND version IN ('1','2','3','4','5','6')
                """, Integer.class);
        Integer baselineTables = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT table_name) FROM information_schema.tables
                WHERE table_schema=DATABASE() AND table_type='BASE TABLE' AND table_name IN
                    ('user','supplier','part','purchase_order','order_detail','inventory','inventory_location',
                     'audit_log','customer','logistics','goods_receipt','goods_receipt_batch',
                     'goods_receipt_batch_line','supplier_invoice','business_event','api_idempotency',
                     'outbox_event','event_consumption','procurement_issue','procurement_recovery_audit','chip_dataset')
                """, Integer.class);
        Integer baselineViews = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT table_name) FROM information_schema.views
                WHERE table_schema=DATABASE() AND table_name IN
                    ('inventory_warning_view','order_statistics_view','order_detail_full_view')
                """, Integer.class);
        Integer runtimeColumns = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema=DATABASE()
                  AND ((table_name='inventory' AND column_name='version')
                    OR (table_name IN ('part','supplier') AND column_name='quote_revision')
                    OR (table_name='purchase_order' AND column_name IN ('agent_decision_id','agent_budget','order_revision'))
                    OR (table_name='outbox_event' AND column_name IN
                        ('lease_token','lease_until','delivery_revision'))
                    OR (table_name='goods_receipt_batch_line' AND column_name='order_id'))
                """, Integer.class);
        Integer runtimeIndexes = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics
                WHERE table_schema=DATABASE() AND (
                    (table_name='purchase_order' AND index_name='ix_analytics_order_window')
                    OR (table_name='business_event' AND index_name='ix_analytics_outbound_history')
                    OR (table_name='outbox_event' AND index_name IN ('ix_outbox_claim','ix_outbox_expiry')))
                """, Integer.class);
        Integer receiptLineConstraints = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT constraint_name) FROM information_schema.table_constraints
                WHERE constraint_schema=DATABASE() AND table_name='goods_receipt_batch_line'
                  AND constraint_name IN ('fk_receipt_batch_line_batch_order','fk_receipt_batch_line_detail_order')
                """, Integer.class);
        Integer revisionTriggers = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.triggers
                WHERE trigger_schema=DATABASE() AND action_timing='BEFORE' AND event_manipulation='UPDATE'
                  AND ((event_object_table='part' AND trigger_name='part_quote_revision')
                    OR (event_object_table='supplier' AND trigger_name='supplier_quote_revision')
                    OR (event_object_table='purchase_order' AND trigger_name='purchase_order_revision'))
                """, Integer.class);
        boolean schemaComplete = baselineTables != null && baselineTables == 21
                && baselineViews != null && baselineViews == 3
                && runtimeColumns != null && runtimeColumns == 10
                && revisionTriggers != null && revisionTriggers == 3
                && runtimeIndexes != null && runtimeIndexes == 4
                && receiptLineConstraints != null && receiptLineConstraints == 2;
        boolean historyComplete = historyReady != 0 && migrationVersions != null && migrationVersions == 6;
        if (!schemaComplete || !historyComplete) {
            throw new IllegalStateException("数据库迁移不完整：请启用 CHIP_FLYWAY_ENABLED=true 并完成 V1 至 V6 迁移，检查报价和订单版本触发器。");
        }
        if (!seedData) return;
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            if (jdbc.queryForObject("SELECT COUNT(*) FROM chip_dataset WHERE version='chip-supply-v3'", Integer.class) > 0) return;
            for (String table : new String[]{"part", "supplier", "purchase_order", "inventory", "user", "customer"}) {
                if (jdbc.queryForObject("SELECT COUNT(*) FROM `" + table + "`", Integer.class) > 0) {
                    throw new IllegalStateException("目标数据库已含其他数据。请使用空的业务库，或设置 CHIP_SEED_DATA=false。");
                }
            }
            org.springframework.jdbc.datasource.init.ResourceDatabasePopulator seed =
                    new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                            new org.springframework.core.io.ClassPathResource("db/seed.sql"));
            seed.setSqlScriptEncoding("UTF-8");
            seed.execute(jdbc.getDataSource());
        });
    }
}
