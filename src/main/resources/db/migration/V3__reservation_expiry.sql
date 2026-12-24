ALTER TABLE reservations ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'HELD';
ALTER TABLE reservations ADD COLUMN expires_at TIMESTAMP WITH TIME ZONE;

-- Existing reservations keep their original start time, even across restarts.
UPDATE reservations SET expires_at = reserved_at + INTERVAL '5' MINUTE;

ALTER TABLE reservations ALTER COLUMN expires_at SET NOT NULL;
ALTER TABLE reservations ADD CONSTRAINT valid_reservation_status CHECK (status IN ('HELD', 'EXPIRED'));
ALTER TABLE reservations ADD CONSTRAINT valid_reservation_deadline CHECK (expires_at > reserved_at);
CREATE INDEX reservations_due ON reservations (status, expires_at, drop_id);
