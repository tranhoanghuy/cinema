-- Showtime details copied at booking time (B-17, F-16). Nullable: older bookings have no snapshot.
ALTER TABLE bookings ADD COLUMN movie_title    VARCHAR(500);
ALTER TABLE bookings ADD COLUMN cinema_name    VARCHAR(300);
ALTER TABLE bookings ADD COLUMN screen_name    VARCHAR(100);
ALTER TABLE bookings ADD COLUMN showtime_start TIMESTAMPTZ;
