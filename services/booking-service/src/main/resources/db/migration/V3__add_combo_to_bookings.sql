ALTER TABLE bookings ADD COLUMN combo_total BIGINT NOT NULL DEFAULT 0;

-- Adjust check: final_amount = subtotal + combo_total - discount
ALTER TABLE bookings DROP CONSTRAINT IF EXISTS bookings_amount_check;
ALTER TABLE bookings ADD CONSTRAINT bookings_amount_check
    CHECK (final_amount >= 0 AND subtotal > 0 AND combo_total >= 0);
