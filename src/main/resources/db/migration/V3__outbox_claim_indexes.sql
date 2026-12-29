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
