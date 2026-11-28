-- TiDB Serverless safe single-DDL migration: 4 Telegram Admin notification groups + API stock snapshot + renewal reminder tracking

ALTER TABLE bot_config ADD COLUMN order_action_group_chat_id BIGINT NULL;
ALTER TABLE bot_config ADD COLUMN supplier_stock_group_chat_id BIGINT NULL;
ALTER TABLE bot_config ADD COLUMN wallet_group_chat_id BIGINT NULL;
ALTER TABLE bot_config ADD COLUMN renewal_group_chat_id BIGINT NULL;

ALTER TABLE product ADD COLUMN duration_days INT NULL;

ALTER TABLE order_table ADD COLUMN renewal_notified_stage VARCHAR(32) NULL;

ALTER TABLE supplier_seat ADD COLUMN last_expiry_notified_stage VARCHAR(32) NULL;

CREATE TABLE IF NOT EXISTS supplier_remote_stock_snapshot (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    supplier_id BIGINT NOT NULL,
    remote_key VARCHAR(160) NOT NULL,
    product_name VARCHAR(255) NOT NULL,
    last_stock INT NOT NULL DEFAULT 0,
    last_price_vnd DECIMAL(19, 2) NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uk_supplier_remote_snapshot (supplier_id, remote_key),
    INDEX idx_supplier_remote_snapshot_supplier (supplier_id)
);
