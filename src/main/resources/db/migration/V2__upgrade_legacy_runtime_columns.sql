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
