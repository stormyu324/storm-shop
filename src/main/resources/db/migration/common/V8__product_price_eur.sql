-- 欧元结账：商品可单独填写欧元售价（为空时按汇率从人民币换算）
ALTER TABLE product ADD COLUMN price_eur DECIMAL(12, 2);
