-- 店舗アカウント（SALON）と、カラー剤マスタの初期データ
ALTER TABLE users DROP CONSTRAINT IF EXISTS users_user_type_check;
ALTER TABLE users ADD CONSTRAINT users_user_type_check CHECK (user_type IN ('HAIRDRESSER', 'CUSTOMER', 'SALON'));
ALTER TABLE salons ADD COLUMN owner_user_id BIGINT UNIQUE REFERENCES users (user_id), ADD COLUMN avatar_uri TEXT;

INSERT INTO treatment_products (product_name, manufacturer, product_type) VALUES
    ('アルカリカラー（ブラウン系）', '汎用', 'COLOR'),
    ('アルカリカラー（アッシュ系）', '汎用', 'COLOR'),
    ('アルカリカラー（ベージュ系）', '汎用', 'COLOR'),
    ('ブリーチ剤', '汎用', 'BLEACH'),
    ('オキシ 3%', '汎用', 'OXIDIZER'),
    ('オキシ 6%', '汎用', 'OXIDIZER'),
    ('カラートリートメント', '汎用', 'TREATMENT'),
    ('ケア剤（ダメージ補修）', '汎用', 'TREATMENT');
