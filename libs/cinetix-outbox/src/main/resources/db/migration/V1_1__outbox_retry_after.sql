-- Lib migrations use the V1_x range; services start at V2 (shared classpath:db/migration).
ALTER TABLE outbox_events ADD COLUMN retry_after TIMESTAMPTZ;

DROP INDEX IF EXISTS idx_outbox_status_created;
CREATE INDEX idx_outbox_relay ON outbox_events (created_at)
    WHERE status = 'PENDING';
