-- 销售税：后台配置的税率表（国家，可细到州 / 省），订单记录收货州 / 省和税额
CREATE TABLE tax_rate (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    country VARCHAR(2) NOT NULL,
    region VARCHAR(20),
    rate DECIMAL(6, 4) NOT NULL,
    include_shipping BOOLEAN NOT NULL,
    enabled BOOLEAN NOT NULL,
    CONSTRAINT uk_tax_rate_country_region UNIQUE (country, region)
);
ALTER TABLE customer_order ADD COLUMN ship_region VARCHAR(20);
ALTER TABLE customer_order ADD COLUMN tax_amount DECIMAL(12, 2) DEFAULT 0 NOT NULL;

-- 发票：顾客申请（抬头、税号），商家开好后上传 PDF（存数据库，集群各节点都能读，并随数据库一起备份）
CREATE TABLE invoice_request (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL UNIQUE,
    title_type VARCHAR(20) NOT NULL,
    title VARCHAR(200) NOT NULL,
    tax_no VARCHAR(50),
    email VARCHAR(254) NOT NULL,
    state VARCHAR(20) NOT NULL,
    note VARCHAR(500),
    file_name VARCHAR(255),
    file_data BLOB,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    issued_at TIMESTAMP(6)
);
CREATE INDEX idx_invoice_state_created ON invoice_request (state, created_at);
