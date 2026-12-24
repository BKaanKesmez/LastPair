ALTER TABLE reservations ADD COLUMN cancelled_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE reservations DROP CONSTRAINT valid_reservation_status;
ALTER TABLE reservations ADD CONSTRAINT valid_reservation_status CHECK (
    (status IN ('HELD', 'EXPIRED') AND cancelled_at IS NULL)
    OR (status = 'CANCELLED' AND cancelled_at IS NOT NULL
        AND cancelled_at >= reserved_at AND cancelled_at < expires_at)
);
