-- Digest cap: rows held back by the cap end as SUPPRESSED (reason in last_error,
-- suppression time in delivered_at so retention prunes them like delivered rows),
-- never silently delivered or failed.
ALTER TABLE outbox DROP CONSTRAINT outbox_status_check;
ALTER TABLE outbox ADD CONSTRAINT outbox_status_check
    CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED', 'SUPPRESSED'));
