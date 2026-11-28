-- BL-50 (COULD), vault note 34 §8 «Отзыв партии»: POST /inventory/batches/{id}/recall {reason} → the batch (and the
-- batches its stock moved into by MM) is RECALLED: excluded from reservations for good, its free stock blocked, and
-- BatchRecalled names the orders and buyers on its forward trace. RECALLED is terminal (no un-recall).
ALTER TABLE batches DROP CONSTRAINT ck_batches_status;
ALTER TABLE batches ADD CONSTRAINT ck_batches_status CHECK (status IN ('ACTIVE','BLOCKED','CONSUMED','RECALLED'));

ALTER TABLE batches ADD COLUMN recalled_at   TIMESTAMPTZ;
ALTER TABLE batches ADD COLUMN recall_reason VARCHAR(255);
ALTER TABLE batches ADD COLUMN recalled_by   VARCHAR(255);
