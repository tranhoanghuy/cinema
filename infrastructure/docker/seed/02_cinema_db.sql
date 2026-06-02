-- ============================================================
-- cinema_db seed data
-- Layout: 5 rows (A-E) × 10 cols (1-10) = 50 seats per screen
--   Row A (row 1): VIP
--   Row B (row 2): VIP
--   Row C (row 3): COUPLE
--   Row D (row 4): STANDARD
--   Row E (row 5): STANDARD
-- Seat UUID = md5(screen_id || '-' || row || '-' || col)::uuid
-- ============================================================

INSERT INTO cinemas (id, name, address, city, district, phone) VALUES
  ('10000001-0000-0000-0000-000000000000',
   'CineTix Vincom Metropolis Liễu Giai',
   '29 Liễu Giai, Ba Đình', 'Hà Nội', 'Ba Đình', '024-3974-3333'),
  ('10000002-0000-0000-0000-000000000000',
   'CineTix Landmark 81 Bình Thạnh',
   '720A Điện Biên Phủ, Vinhomes Central Park', 'TP.HCM', 'Bình Thạnh', '028-7109-1234'),
  ('10000003-0000-0000-0000-000000000000',
   'CineTix Aeon Mall Hà Đông',
   'Khu đô thị Dương Nội, Hà Đông', 'Hà Nội', 'Hà Đông', '024-3333-4444');

INSERT INTO screens (id, cinema_id, name, type, total_seats, rows, columns) VALUES
  ('20000001-0000-0000-0000-000000000000',
   '10000001-0000-0000-0000-000000000000', 'Phòng 1 - IMAX', 'IMAX', 50, 5, 10),
  ('20000002-0000-0000-0000-000000000000',
   '10000001-0000-0000-0000-000000000000', 'Phòng 2', 'STANDARD', 50, 5, 10),
  ('20000003-0000-0000-0000-000000000000',
   '10000002-0000-0000-0000-000000000000', 'Phòng 1', 'STANDARD', 50, 5, 10),
  ('20000004-0000-0000-0000-000000000000',
   '10000002-0000-0000-0000-000000000000', 'Phòng 2 - 4DX', 'FOUR_DX', 50, 5, 10),
  ('20000005-0000-0000-0000-000000000000',
   '10000003-0000-0000-0000-000000000000', 'Phòng 1', 'STANDARD', 50, 5, 10),
  ('20000006-0000-0000-0000-000000000000',
   '10000003-0000-0000-0000-000000000000', 'Phòng 2 - IMAX', 'IMAX', 50, 5, 10);

-- Generate seats: 5 rows × 10 cols for each screen
-- row 1-2 = VIP, row 3 = COUPLE, row 4-5 = STANDARD
INSERT INTO seats (id, screen_id, seat_code, row_num, col_num, category)
SELECT
  md5(s.screen_id::text || '-' || r || '-' || c)::uuid,
  s.screen_id,
  chr(64 + r) || c::text,
  r, c,
  CASE WHEN r <= 2 THEN 'VIP'
       WHEN r = 3  THEN 'COUPLE'
       ELSE             'STANDARD'
  END
FROM (VALUES
  ('20000001-0000-0000-0000-000000000000'::uuid),
  ('20000002-0000-0000-0000-000000000000'::uuid),
  ('20000003-0000-0000-0000-000000000000'::uuid),
  ('20000004-0000-0000-0000-000000000000'::uuid),
  ('20000005-0000-0000-0000-000000000000'::uuid),
  ('20000006-0000-0000-0000-000000000000'::uuid)
) AS s(screen_id)
CROSS JOIN generate_series(1, 5) AS r
CROSS JOIN generate_series(1, 10) AS c;
