CREATE TABLE combos (
    id          UUID         NOT NULL DEFAULT gen_random_uuid(),
    name        VARCHAR(200) NOT NULL,
    description VARCHAR(500),
    icon        VARCHAR(10)  NOT NULL DEFAULT '🍿',
    price       BIGINT       NOT NULL,
    sort_order  INT          NOT NULL DEFAULT 0,
    active      BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT combos_pkey PRIMARY KEY (id),
    CONSTRAINT combos_price_check CHECK (price > 0)
);

INSERT INTO combos (id, name, description, icon, price, sort_order) VALUES
  ('c0000001-0000-0000-0000-000000000000', 'Bắp rang bơ (S)', 'Bắp rang bơ vị ngọt size nhỏ',         '🍿', 40000, 1),
  ('c0000002-0000-0000-0000-000000000000', 'Bắp rang bơ (M)', 'Bắp rang bơ vị ngọt size vừa',         '🍿', 55000, 2),
  ('c0000003-0000-0000-0000-000000000000', 'Bắp rang bơ (L)', 'Bắp rang bơ vị ngọt size lớn',         '🍿', 70000, 3),
  ('c0000004-0000-0000-0000-000000000000', 'Nước ngọt (M)',   'Coca-Cola / Pepsi / 7UP size vừa lạnh', '🥤', 35000, 4),
  ('c0000005-0000-0000-0000-000000000000', 'Nước ngọt (L)',   'Coca-Cola / Pepsi / 7UP size lớn lạnh', '🥤', 45000, 5),
  ('c0000006-0000-0000-0000-000000000000', 'Combo 1',         'Bắp rang bơ (M) + Nước ngọt (M)',       '🎁', 80000, 6),
  ('c0000007-0000-0000-0000-000000000000', 'Combo 2',         'Bắp rang bơ (L) + Nước ngọt (L)',       '🎁', 105000, 7),
  ('c0000008-0000-0000-0000-000000000000', 'Combo Đôi',       '2 Bắp rang bơ (M) + 2 Nước ngọt (M)',  '🎁', 150000, 8);
