-- b173: a college's Institution Admin can discard messages that have not gone out (they are never sent and release the SMS they
-- held), and can switch automatic SMS off; verification codes always go out.
ALTER TABLE messages DROP CONSTRAINT IF EXISTS messages_status_check;
ALTER TABLE messages ADD CONSTRAINT messages_status_check CHECK (status IN ('QUEUED', 'SENT', 'DELIVERED', 'FAILED', 'DISCARDED'));

ALTER TABLE messaging_settings ADD COLUMN event_sms_enabled BOOLEAN NOT NULL DEFAULT TRUE;
