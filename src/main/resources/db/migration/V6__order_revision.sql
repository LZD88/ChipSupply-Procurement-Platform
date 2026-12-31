-- A pending edit also writes the header when it only replaces equal-priced lines.
-- Advance on every update, including manual edits and changes later reversed.
ALTER TABLE purchase_order ADD COLUMN order_revision BIGINT NOT NULL DEFAULT 0;

CREATE TRIGGER purchase_order_revision BEFORE UPDATE ON purchase_order
FOR EACH ROW SET NEW.order_revision = OLD.order_revision + 1;
