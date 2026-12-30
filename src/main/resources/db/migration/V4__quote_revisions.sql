-- A timestamp or a comparison of the final values misses a change followed by a reversal.
-- Keep the revision on the row so every write path and transaction observes the same history.
ALTER TABLE part ADD COLUMN quote_revision BIGINT NOT NULL DEFAULT 0;
ALTER TABLE supplier ADD COLUMN quote_revision BIGINT NOT NULL DEFAULT 0;

CREATE TRIGGER part_quote_revision BEFORE UPDATE ON part
FOR EACH ROW SET NEW.quote_revision = OLD.quote_revision + IF(
    OLD.purchase_price <=> NEW.purchase_price
    AND OLD.min_order_quantity <=> NEW.min_order_quantity
    AND OLD.lead_time_days <=> NEW.lead_time_days
    AND OLD.supplier_id <=> NEW.supplier_id
    AND OLD.deleted <=> NEW.deleted
    AND CAST(OLD.part_code AS BINARY) <=> CAST(NEW.part_code AS BINARY)
    AND CAST(OLD.name AS BINARY) <=> CAST(NEW.name AS BINARY)
    AND CAST(OLD.model AS BINARY) <=> CAST(NEW.model AS BINARY)
    AND CAST(OLD.manufacturer AS BINARY) <=> CAST(NEW.manufacturer AS BINARY)
    AND CAST(OLD.manufacturer_part_number AS BINARY) <=> CAST(NEW.manufacturer_part_number AS BINARY)
    AND CAST(OLD.package_type AS BINARY) <=> CAST(NEW.package_type AS BINARY)
    AND CAST(OLD.temperature_grade AS BINARY) <=> CAST(NEW.temperature_grade AS BINARY)
    AND CAST(OLD.specification AS BINARY) <=> CAST(NEW.specification AS BINARY)
    AND CAST(OLD.unit AS BINARY) <=> CAST(NEW.unit AS BINARY), 0, 1);

CREATE TRIGGER supplier_quote_revision BEFORE UPDATE ON supplier
FOR EACH ROW SET NEW.quote_revision = OLD.quote_revision + IF(
    OLD.status <=> NEW.status
    AND OLD.deleted <=> NEW.deleted
    AND CAST(OLD.name AS BINARY) <=> CAST(NEW.name AS BINARY)
    AND CAST(OLD.credit_rating AS BINARY) <=> CAST(NEW.credit_rating AS BINARY), 0, 1);
