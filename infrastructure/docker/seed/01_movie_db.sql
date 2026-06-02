-- ============================================================
-- movie_db seed data
-- ============================================================

INSERT INTO movies (id, title, original_title, description, duration_minutes, rating, language,
                    release_date, end_date, poster_url, backdrop_url, status,
                    director, cast_list, age_rating, imdb_score)
VALUES
  ('00000001-0000-0000-0000-000000000000',
   'Avengers: Endgame', 'Avengers: Endgame',
   'Sau sự kiện Infinity War, vũ trụ rơi vào hỗn loạn dưới tay Thanos. Các Avengers tập hợp lần cuối để đảo ngược thảm họa và giành lại những gì đã mất.',
   181, 'PG-13', 'Tiếng Anh', '2019-04-26', '2026-08-01',
   'https://image.tmdb.org/t/p/w500/or06FN3Dka5tukK1e9sl16pB3iy.jpg',
   'https://image.tmdb.org/t/p/original/7RyHsO4yDXtBv1zUU3mTpHeQ0d5.jpg',
   'NOW_SHOWING', 'Anthony Russo, Joe Russo',
   'Robert Downey Jr., Chris Evans, Mark Ruffalo, Chris Hemsworth, Scarlett Johansson, Jeremy Renner',
   'T13', 8.4),

  ('00000002-0000-0000-0000-000000000000',
   'Inception', 'Inception',
   'Một tên trộm chuyên đánh cắp bí mật từ giấc mơ nhận nhiệm vụ tưởng chừng bất khả thi: cài một ý tưởng vào đầu một CEO quyền lực.',
   148, 'PG-13', 'Tiếng Anh', '2010-07-16', '2026-09-01',
   'https://image.tmdb.org/t/p/w500/edv5CZvWj09upOsy2Y6IwDhK8bt.jpg',
   'https://image.tmdb.org/t/p/original/s2bT29y0ngXxxu2IA8AOzzXTRhd.jpg',
   'NOW_SHOWING', 'Christopher Nolan',
   'Leonardo DiCaprio, Joseph Gordon-Levitt, Elliot Page, Ken Watanabe, Tom Hardy',
   'T16', 8.8),

  ('00000003-0000-0000-0000-000000000000',
   'Interstellar', 'Interstellar',
   'Nhóm phi hành gia dũng cảm du hành qua lỗ sâu không gian để tìm kiếm ngôi nhà mới cho nhân loại trước khi Trái Đất hấp hối.',
   169, 'PG', 'Tiếng Anh', '2014-11-07', '2026-09-15',
   'https://image.tmdb.org/t/p/w500/gEU2QniE6E77NI6lCU6MxlNBvIx.jpg',
   'https://image.tmdb.org/t/p/original/xJHokMbljvjADYdit5fK5VQsXEG.jpg',
   'NOW_SHOWING', 'Christopher Nolan',
   'Matthew McConaughey, Anne Hathaway, Jessica Chastain, Michael Caine, Matt Damon',
   'T13', 8.7),

  ('00000004-0000-0000-0000-000000000000',
   'Dune: Phần Hai', 'Dune: Part Two',
   'Paul Atreides hợp nhất với người Fremen, bước lên con đường báo thù chống lại những kẻ phá hủy gia đình anh và đối mặt với vận mệnh của cả thiên hà.',
   166, 'PG-13', 'Tiếng Anh', '2024-03-01', '2026-08-15',
   'https://image.tmdb.org/t/p/w500/1pdfLvkbY9ohJlCjQH2CZjjYVvJ.jpg',
   'https://image.tmdb.org/t/p/original/xOMo8BRK7PfcJv9JCnx7s5hj0PX.jpg',
   'NOW_SHOWING', 'Denis Villeneuve',
   'Timothée Chalamet, Zendaya, Rebecca Ferguson, Josh Brolin, Austin Butler, Florence Pugh',
   'T16', 8.5),

  ('00000005-0000-0000-0000-000000000000',
   'Lật Mặt 7: Một Điều Ước', 'Lật Mặt 7: Một Điều Ước',
   'Câu chuyện xúc động về tình cha con và những bí mật gia đình khi người con trai trưởng thành phải đối mặt với sự thật về người cha đã khuất.',
   127, 'P', 'Tiếng Việt', '2024-04-19', '2026-07-31',
   'https://upload.wikimedia.org/wikipedia/vi/thumb/4/4f/L%E1%BA%ADt_M%E1%BA%B7t_7_poster.jpg/220px-L%E1%BA%ADt_M%E1%BA%B7t_7_poster.jpg',
   'https://upload.wikimedia.org/wikipedia/vi/thumb/4/4f/L%E1%BA%ADt_M%E1%BA%B7t_7_poster.jpg/220px-L%E1%BA%ADt_M%E1%BA%B7t_7_poster.jpg',
   'NOW_SHOWING', 'Lý Hải',
   'Lý Hải, Minh Hà, NSND Hữu Châu, Quang Tuấn, Midu, Trấn Thành',
   'T16', 6.2),

  ('00000006-0000-0000-0000-000000000000',
   'Avengers: Secret Wars', 'Avengers: Secret Wars',
   'Cuộc chiến vũ trụ tối thượng khi các thế giới song song va chạm — những anh hùng từ mọi chiều không gian phải đoàn kết trước mối đe dọa chưa từng có.',
   180, 'PG-13', 'Tiếng Anh', '2027-05-07', NULL,
   'https://image.tmdb.org/t/p/w500/9RfMCTkSVQIknKGalIYIFGXAWYy.jpg',
   'https://image.tmdb.org/t/p/original/9RfMCTkSVQIknKGalIYIFGXAWYy.jpg',
   'COMING_SOON', 'The Russo Brothers',
   'Robert Downey Jr., Tom Holland, Benedict Cumberbatch, Brie Larson',
   'T13', NULL);

-- Genres
INSERT INTO movie_genres (movie_id, genre) VALUES
  ('00000001-0000-0000-0000-000000000000', 'Hành động'),
  ('00000001-0000-0000-0000-000000000000', 'Phiêu lưu'),
  ('00000001-0000-0000-0000-000000000000', 'Khoa học viễn tưởng'),
  ('00000002-0000-0000-0000-000000000000', 'Hành động'),
  ('00000002-0000-0000-0000-000000000000', 'Khoa học viễn tưởng'),
  ('00000002-0000-0000-0000-000000000000', 'Kinh dị'),
  ('00000003-0000-0000-0000-000000000000', 'Khoa học viễn tưởng'),
  ('00000003-0000-0000-0000-000000000000', 'Phiêu lưu'),
  ('00000003-0000-0000-0000-000000000000', 'Kịch tính'),
  ('00000004-0000-0000-0000-000000000000', 'Khoa học viễn tưởng'),
  ('00000004-0000-0000-0000-000000000000', 'Phiêu lưu'),
  ('00000004-0000-0000-0000-000000000000', 'Hành động'),
  ('00000005-0000-0000-0000-000000000000', 'Tình cảm'),
  ('00000005-0000-0000-0000-000000000000', 'Kịch tính'),
  ('00000005-0000-0000-0000-000000000000', 'Gia đình'),
  ('00000006-0000-0000-0000-000000000000', 'Hành động'),
  ('00000006-0000-0000-0000-000000000000', 'Khoa học viễn tưởng'),
  ('00000006-0000-0000-0000-000000000000', 'Phiêu lưu');

-- Formats
INSERT INTO movie_formats (movie_id, format) VALUES
  ('00000001-0000-0000-0000-000000000000', '2D'),
  ('00000001-0000-0000-0000-000000000000', 'IMAX'),
  ('00000002-0000-0000-0000-000000000000', '2D'),
  ('00000003-0000-0000-0000-000000000000', '2D'),
  ('00000003-0000-0000-0000-000000000000', 'IMAX'),
  ('00000004-0000-0000-0000-000000000000', '2D'),
  ('00000004-0000-0000-0000-000000000000', 'IMAX'),
  ('00000005-0000-0000-0000-000000000000', '2D'),
  ('00000006-0000-0000-0000-000000000000', '2D'),
  ('00000006-0000-0000-0000-000000000000', 'IMAX');
