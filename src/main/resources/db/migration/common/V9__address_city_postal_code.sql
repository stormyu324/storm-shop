-- 收货地址拆出城市和邮编（以前都写在 address 一个字段里，旧数据保持不变、新列为空）
ALTER TABLE customer_order ADD COLUMN ship_city VARCHAR(100);
ALTER TABLE customer_order ADD COLUMN ship_postal_code VARCHAR(20);
ALTER TABLE member_address ADD COLUMN city VARCHAR(100);
ALTER TABLE member_address ADD COLUMN region VARCHAR(20);
ALTER TABLE member_address ADD COLUMN postal_code VARCHAR(20);
