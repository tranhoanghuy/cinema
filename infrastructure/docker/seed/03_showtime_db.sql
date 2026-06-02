-- ============================================================
-- showtime_db seed data
-- Insert showtimes then generate seat_status from them in one CTE
-- All timestamps use +07 (Vietnam time)
-- Seat UUID formula must match cinema_db: md5(screen_id || '-' || row || '-' || col)::uuid
-- ============================================================

WITH new_shows AS (
  INSERT INTO showtimes (
    id, movie_id, cinema_id, screen_id,
    movie_title, cinema_name, screen_name,
    format, audio_type,
    start_time, end_time,
    status, base_price, vip_price, couple_price,
    total_seats, available_seats
  ) VALUES

    -- ── Avengers: Endgame (181 min) ─────────────────────────────

    -- HN Vincom – Phòng 1 IMAX
    (gen_random_uuid(), '00000001-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Avengers: Endgame', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'DUBBED',
     TIMESTAMPTZ '2026-05-24 10:00:00+07', TIMESTAMPTZ '2026-05-24 13:01:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),
    (gen_random_uuid(), '00000001-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Avengers: Endgame', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'DUBBED',
     TIMESTAMPTZ '2026-05-24 14:30:00+07', TIMESTAMPTZ '2026-05-24 17:31:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),
    (gen_random_uuid(), '00000001-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Avengers: Endgame', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'DUBBED',
     TIMESTAMPTZ '2026-05-24 20:00:00+07', TIMESTAMPTZ '2026-05-24 23:01:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),
    (gen_random_uuid(), '00000001-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Avengers: Endgame', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'DUBBED',
     TIMESTAMPTZ '2026-05-25 14:30:00+07', TIMESTAMPTZ '2026-05-25 17:31:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),
    (gen_random_uuid(), '00000001-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Avengers: Endgame', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'DUBBED',
     TIMESTAMPTZ '2026-05-25 20:00:00+07', TIMESTAMPTZ '2026-05-25 23:01:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),
    (gen_random_uuid(), '00000001-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Avengers: Endgame', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'DUBBED',
     TIMESTAMPTZ '2026-05-26 10:00:00+07', TIMESTAMPTZ '2026-05-26 13:01:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),

    -- HCM Landmark 81 – Phòng 1
    (gen_random_uuid(), '00000001-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000003-0000-0000-0000-000000000000',
     'Avengers: Endgame', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 1', '2D', 'DUBBED',
     TIMESTAMPTZ '2026-05-24 10:30:00+07', TIMESTAMPTZ '2026-05-24 13:31:00+07',
     'ON_SALE', 120000, 180000, 240000, 50, 50),
    (gen_random_uuid(), '00000001-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000003-0000-0000-0000-000000000000',
     'Avengers: Endgame', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 1', '2D', 'DUBBED',
     TIMESTAMPTZ '2026-05-24 19:30:00+07', TIMESTAMPTZ '2026-05-24 22:31:00+07',
     'ON_SALE', 120000, 180000, 240000, 50, 50),
    (gen_random_uuid(), '00000001-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000003-0000-0000-0000-000000000000',
     'Avengers: Endgame', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 1', '2D', 'DUBBED',
     TIMESTAMPTZ '2026-05-25 14:00:00+07', TIMESTAMPTZ '2026-05-25 17:01:00+07',
     'ON_SALE', 120000, 180000, 240000, 50, 50),
    (gen_random_uuid(), '00000001-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000003-0000-0000-0000-000000000000',
     'Avengers: Endgame', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 1', '2D', 'DUBBED',
     TIMESTAMPTZ '2026-05-25 20:00:00+07', TIMESTAMPTZ '2026-05-25 23:01:00+07',
     'ON_SALE', 120000, 180000, 240000, 50, 50),

    -- ── Inception (148 min) ──────────────────────────────────────

    -- HN – Phòng 2
    (gen_random_uuid(), '00000002-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000002-0000-0000-0000-000000000000',
     'Inception', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 2', '2D', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-24 10:00:00+07', TIMESTAMPTZ '2026-05-24 12:28:00+07',
     'ON_SALE', 100000, 150000, 200000, 50, 50),
    (gen_random_uuid(), '00000002-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000002-0000-0000-0000-000000000000',
     'Inception', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 2', '2D', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-24 15:30:00+07', TIMESTAMPTZ '2026-05-24 17:58:00+07',
     'ON_SALE', 100000, 150000, 200000, 50, 50),
    (gen_random_uuid(), '00000002-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000002-0000-0000-0000-000000000000',
     'Inception', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 2', '2D', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-24 20:30:00+07', TIMESTAMPTZ '2026-05-24 22:58:00+07',
     'ON_SALE', 100000, 150000, 200000, 50, 50),
    (gen_random_uuid(), '00000002-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000002-0000-0000-0000-000000000000',
     'Inception', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 2', '2D', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-25 10:00:00+07', TIMESTAMPTZ '2026-05-25 12:28:00+07',
     'ON_SALE', 100000, 150000, 200000, 50, 50),
    (gen_random_uuid(), '00000002-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000002-0000-0000-0000-000000000000',
     'Inception', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 2', '2D', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-26 15:00:00+07', TIMESTAMPTZ '2026-05-26 17:28:00+07',
     'ON_SALE', 100000, 150000, 200000, 50, 50),

    -- HCM – Phòng 2 4DX
    (gen_random_uuid(), '00000002-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000004-0000-0000-0000-000000000000',
     'Inception', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 2 - 4DX', '4DX', 'DUBBED',
     TIMESTAMPTZ '2026-05-24 11:00:00+07', TIMESTAMPTZ '2026-05-24 13:28:00+07',
     'ON_SALE', 160000, 220000, 280000, 50, 50),
    (gen_random_uuid(), '00000002-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000004-0000-0000-0000-000000000000',
     'Inception', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 2 - 4DX', '4DX', 'DUBBED',
     TIMESTAMPTZ '2026-05-24 16:00:00+07', TIMESTAMPTZ '2026-05-24 18:28:00+07',
     'ON_SALE', 160000, 220000, 280000, 50, 50),
    (gen_random_uuid(), '00000002-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000004-0000-0000-0000-000000000000',
     'Inception', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 2 - 4DX', '4DX', 'DUBBED',
     TIMESTAMPTZ '2026-05-25 20:30:00+07', TIMESTAMPTZ '2026-05-25 22:58:00+07',
     'ON_SALE', 160000, 220000, 280000, 50, 50),

    -- ── Interstellar (169 min) ───────────────────────────────────

    -- HN – Phòng 1 IMAX
    (gen_random_uuid(), '00000003-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Interstellar', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-26 14:00:00+07', TIMESTAMPTZ '2026-05-26 16:49:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),
    (gen_random_uuid(), '00000003-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Interstellar', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-27 10:00:00+07', TIMESTAMPTZ '2026-05-27 12:49:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),
    (gen_random_uuid(), '00000003-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Interstellar', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-27 20:00:00+07', TIMESTAMPTZ '2026-05-27 22:49:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),

    -- HCM – Phòng 1
    (gen_random_uuid(), '00000003-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000003-0000-0000-0000-000000000000',
     'Interstellar', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 1', '2D', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-26 19:00:00+07', TIMESTAMPTZ '2026-05-26 21:49:00+07',
     'ON_SALE', 120000, 180000, 240000, 50, 50),
    (gen_random_uuid(), '00000003-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000003-0000-0000-0000-000000000000',
     'Interstellar', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 1', '2D', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-27 14:00:00+07', TIMESTAMPTZ '2026-05-27 16:49:00+07',
     'ON_SALE', 120000, 180000, 240000, 50, 50),

    -- Aeon Mall Hà Đông
    (gen_random_uuid(), '00000003-0000-0000-0000-000000000000', '10000003-0000-0000-0000-000000000000', '20000006-0000-0000-0000-000000000000',
     'Interstellar', 'CineTix Aeon Mall Hà Đông', 'Phòng 2 - IMAX', 'IMAX', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-25 20:00:00+07', TIMESTAMPTZ '2026-05-25 22:49:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),

    -- ── Dune: Phần Hai (166 min) ────────────────────────────────

    -- HN – Phòng 1 IMAX
    (gen_random_uuid(), '00000004-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Dune: Phần Hai', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-27 14:00:00+07', TIMESTAMPTZ '2026-05-27 16:46:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),
    (gen_random_uuid(), '00000004-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Dune: Phần Hai', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-28 10:00:00+07', TIMESTAMPTZ '2026-05-28 12:46:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),
    (gen_random_uuid(), '00000004-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000001-0000-0000-0000-000000000000',
     'Dune: Phần Hai', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 1 - IMAX', 'IMAX', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-28 20:00:00+07', TIMESTAMPTZ '2026-05-28 22:46:00+07',
     'ON_SALE', 140000, 200000, 260000, 50, 50),

    -- HCM – Phòng 1
    (gen_random_uuid(), '00000004-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000003-0000-0000-0000-000000000000',
     'Dune: Phần Hai', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 1', '2D', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-27 19:30:00+07', TIMESTAMPTZ '2026-05-27 22:16:00+07',
     'ON_SALE', 120000, 180000, 240000, 50, 50),
    (gen_random_uuid(), '00000004-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000003-0000-0000-0000-000000000000',
     'Dune: Phần Hai', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 1', '2D', 'SUBTITLED',
     TIMESTAMPTZ '2026-05-28 14:00:00+07', TIMESTAMPTZ '2026-05-28 16:46:00+07',
     'ON_SALE', 120000, 180000, 240000, 50, 50),

    -- ── Lật Mặt 7 (127 min) ─────────────────────────────────────

    -- HN – Phòng 2
    (gen_random_uuid(), '00000005-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000002-0000-0000-0000-000000000000',
     'Lật Mặt 7: Một Điều Ước', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 2', '2D', 'ORIGINAL',
     TIMESTAMPTZ '2026-05-24 13:00:00+07', TIMESTAMPTZ '2026-05-24 15:07:00+07',
     'ON_SALE', 90000, 130000, 170000, 50, 50),
    (gen_random_uuid(), '00000005-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000002-0000-0000-0000-000000000000',
     'Lật Mặt 7: Một Điều Ước', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 2', '2D', 'ORIGINAL',
     TIMESTAMPTZ '2026-05-24 18:00:00+07', TIMESTAMPTZ '2026-05-24 20:07:00+07',
     'ON_SALE', 90000, 130000, 170000, 50, 50),
    (gen_random_uuid(), '00000005-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000002-0000-0000-0000-000000000000',
     'Lật Mặt 7: Một Điều Ước', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 2', '2D', 'ORIGINAL',
     TIMESTAMPTZ '2026-05-25 13:00:00+07', TIMESTAMPTZ '2026-05-25 15:07:00+07',
     'ON_SALE', 90000, 130000, 170000, 50, 50),
    (gen_random_uuid(), '00000005-0000-0000-0000-000000000000', '10000001-0000-0000-0000-000000000000', '20000002-0000-0000-0000-000000000000',
     'Lật Mặt 7: Một Điều Ước', 'CineTix Vincom Metropolis Liễu Giai', 'Phòng 2', '2D', 'ORIGINAL',
     TIMESTAMPTZ '2026-05-26 10:00:00+07', TIMESTAMPTZ '2026-05-26 12:07:00+07',
     'ON_SALE', 90000, 130000, 170000, 50, 50),

    -- HCM – Phòng 2 4DX
    (gen_random_uuid(), '00000005-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000004-0000-0000-0000-000000000000',
     'Lật Mặt 7: Một Điều Ước', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 2 - 4DX', '4DX', 'ORIGINAL',
     TIMESTAMPTZ '2026-05-24 14:30:00+07', TIMESTAMPTZ '2026-05-24 16:37:00+07',
     'ON_SALE', 150000, 210000, 270000, 50, 50),
    (gen_random_uuid(), '00000005-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000004-0000-0000-0000-000000000000',
     'Lật Mặt 7: Một Điều Ước', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 2 - 4DX', '4DX', 'ORIGINAL',
     TIMESTAMPTZ '2026-05-25 17:00:00+07', TIMESTAMPTZ '2026-05-25 19:07:00+07',
     'ON_SALE', 150000, 210000, 270000, 50, 50),
    (gen_random_uuid(), '00000005-0000-0000-0000-000000000000', '10000002-0000-0000-0000-000000000000', '20000004-0000-0000-0000-000000000000',
     'Lật Mặt 7: Một Điều Ước', 'CineTix Landmark 81 Bình Thạnh', 'Phòng 2 - 4DX', '4DX', 'ORIGINAL',
     TIMESTAMPTZ '2026-05-26 14:00:00+07', TIMESTAMPTZ '2026-05-26 16:07:00+07',
     'ON_SALE', 150000, 210000, 270000, 50, 50),

    -- Aeon Mall Hà Đông
    (gen_random_uuid(), '00000005-0000-0000-0000-000000000000', '10000003-0000-0000-0000-000000000000', '20000005-0000-0000-0000-000000000000',
     'Lật Mặt 7: Một Điều Ước', 'CineTix Aeon Mall Hà Đông', 'Phòng 1', '2D', 'ORIGINAL',
     TIMESTAMPTZ '2026-05-24 19:00:00+07', TIMESTAMPTZ '2026-05-24 21:07:00+07',
     'ON_SALE', 90000, 130000, 170000, 50, 50),
    (gen_random_uuid(), '00000005-0000-0000-0000-000000000000', '10000003-0000-0000-0000-000000000000', '20000005-0000-0000-0000-000000000000',
     'Lật Mặt 7: Một Điều Ước', 'CineTix Aeon Mall Hà Đông', 'Phòng 1', '2D', 'ORIGINAL',
     TIMESTAMPTZ '2026-05-25 10:00:00+07', TIMESTAMPTZ '2026-05-25 12:07:00+07',
     'ON_SALE', 90000, 130000, 170000, 50, 50)

  RETURNING id, screen_id, base_price, vip_price, couple_price
)
-- Generate seat_status for every showtime × every seat
INSERT INTO seat_status (id, showtime_id, seat_id, seat_code, category, status, unit_price)
SELECT
  gen_random_uuid(),
  ns.id,
  md5(ns.screen_id::text || '-' || r || '-' || c)::uuid,
  chr(64 + r) || c::text,
  CASE WHEN r <= 2 THEN 'VIP'
       WHEN r = 3  THEN 'COUPLE'
       ELSE             'STANDARD'
  END,
  'AVAILABLE',
  CASE WHEN r <= 2 THEN ns.vip_price
       WHEN r = 3  THEN ns.couple_price
       ELSE             ns.base_price
  END
FROM new_shows ns
CROSS JOIN generate_series(1, 5) AS r
CROSS JOIN generate_series(1, 10) AS c;
