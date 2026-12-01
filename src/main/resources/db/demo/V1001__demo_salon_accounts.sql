-- デモ用の店舗アカウント（demoプロファイルのみ）。パスワードは password123
INSERT INTO users (email, password_hash, user_type, account_status)
SELECT v.email, '$2b$10$8Ghn82mJ1RRCWEQHxOm1AuUhGVfkvja67v.65ZoXGFOO8MDEeVjqG', 'SALON', 'ACTIVE'
FROM (VALUES ('salon@hairia.test'), ('salon2@hairia.test'), ('salon3@hairia.test')) v(email);
UPDATE salons s SET owner_user_id = u.user_id
FROM (VALUES ('salon@hairia.test', 'Hairia 渋谷店'), ('salon2@hairia.test', 'Salon Bloom 表参道'), ('salon3@hairia.test', 'Atelier Mio 新宿')) v(email, name)
JOIN users u ON u.email = v.email
WHERE s.salon_name = v.name;
