-- Only the approved creation path sets these fields. Do not infer budgets from old remarks.
ALTER TABLE purchase_order
    ADD COLUMN agent_decision_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN agent_budget DECIMAL(20,2) NULL,
    ADD UNIQUE INDEX uk_order_agent_decision (agent_decision_id);
