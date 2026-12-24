-- The cinetix.outbox.events{status=failed} gauge counts FAILED rows on every scrape; the table is never
-- pruned, so without this index each scrape would scan it whole.
CREATE INDEX IF NOT EXISTS idx_outbox_failed ON outbox_events (created_at)
    WHERE status = 'FAILED';
