-- ========================================================
-- V3: Tích hợp Nguồn hàng API (Dropship) & Buff Token Muse AI
-- ========================================================

CREATE TABLE IF NOT EXISTS `supplier_config` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `name` VARCHAR(100) NOT NULL DEFAULT 'TunVnMMO API',
    `provider_type` VARCHAR(50) NOT NULL DEFAULT 'TUNVNMMO',
    `base_url` VARCHAR(255) NOT NULL DEFAULT 'https://tunvnmmo.duckdns.org',
    `api_key_encrypted` VARCHAR(1100) NULL,
    `is_active` BOOLEAN NOT NULL DEFAULT FALSE,
    `timeout_ms` INT NOT NULL DEFAULT 15000,
    `sync_interval_seconds` INT NOT NULL DEFAULT 60,
    `price_increase_guard` VARCHAR(30) NOT NULL DEFAULT 'BLOCK_ON_ANY_INCREASE',
    `default_pricing_mode` VARCHAR(30) NOT NULL DEFAULT 'MARKUP_PERCENT',
    `default_markup_value` DECIMAL(19, 2) NOT NULL DEFAULT 20.00,
    `default_min_profit` DECIMAL(19, 2) NOT NULL DEFAULT 3000.00,
    `rounding_step` INT NOT NULL DEFAULT 1000,
    `low_balance_threshold_vnd` DECIMAL(19, 2) NOT NULL DEFAULT 200000.00,
    `last_balance_vnd` DECIMAL(19, 2) NULL,
    `last_balance_usdt` DECIMAL(19, 4) NULL,
    `last_usdt_vnd_rate` DECIMAL(19, 2) NULL,
    `last_remote_username` VARCHAR(100) NULL,
    `last_balance_checked_at` DATETIME NULL,
    `low_balance_alerted_at` DATETIME NULL,
    `buff_enabled` BOOLEAN NOT NULL DEFAULT FALSE,
    `buff_pricing_mode` VARCHAR(30) NOT NULL DEFAULT 'PER_BILLION',
    `buff_markup_value` DECIMAL(19, 2) NOT NULL DEFAULT 500.00,
    `buff_min_profit` DECIMAL(19, 2) NOT NULL DEFAULT 2000.00,
    `buff_rounding_step` INT NOT NULL DEFAULT 1000,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Tách riêng từng ALTER TABLE để tương thích 100% với cả MySQL 8 và TiDB Cloud
ALTER TABLE `product` ADD COLUMN `supplier_id` BIGINT NULL;
ALTER TABLE `product` ADD COLUMN `external_product_id` BIGINT NULL;
ALTER TABLE `product` ADD COLUMN `pricing_mode` VARCHAR(30) NOT NULL DEFAULT 'INHERIT_SUPPLIER';
ALTER TABLE `product` ADD COLUMN `markup_value` DECIMAL(19, 2) NULL;
ALTER TABLE `product` ADD COLUMN `min_profit` DECIMAL(19, 2) NULL;
ALTER TABLE `product` ADD COLUMN `supplier_cost_price` DECIMAL(19, 2) NULL;
ALTER TABLE `product` ADD COLUMN `supplier_discount_threshold` INT NULL;
ALTER TABLE `product` ADD COLUMN `supplier_discount_price` DECIMAL(19, 2) NULL;
ALTER TABLE `product` ADD COLUMN `last_stock_synced_at` DATETIME NULL;
ALTER TABLE `product` ADD INDEX `idx_product_supplier_ext` (`supplier_id`, `external_product_id`);
ALTER TABLE `product` ADD CONSTRAINT `fk_product_supplier` FOREIGN KEY (`supplier_id`) REFERENCES `supplier_config`(`id`);

ALTER TABLE `order_table` ADD COLUMN `order_type` VARCHAR(30) NOT NULL DEFAULT 'STANDARD';
ALTER TABLE `order_table` ADD COLUMN `buff_orders_text` TEXT NULL;
ALTER TABLE `order_table` ADD COLUMN `buff_total_billions` INT NULL;
ALTER TABLE `order_table` ADD COLUMN `expected_supplier_cost` DECIMAL(19, 2) NULL;
ALTER TABLE `order_table` ADD COLUMN `supplier_cost_total` DECIMAL(19, 2) NULL;
ALTER TABLE `order_table` ADD COLUMN `external_order_ref` VARCHAR(100) NULL;

CREATE TABLE IF NOT EXISTS `supplier_fulfillment_outbox` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `order_id` BIGINT NOT NULL,
    `supplier_id` BIGINT NOT NULL,
    `fulfillment_type` VARCHAR(30) NOT NULL,
    `status` VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    `expected_max_cost_vnd` DECIMAL(19, 2) NOT NULL,
    `sold_total_vnd` DECIMAL(19, 2) NOT NULL,
    `external_order_ref` VARCHAR(100) NULL,
    `actual_cost_vnd` DECIMAL(19, 2) NULL,
    `raw_response` TEXT NULL,
    `last_error` TEXT NULL,
    `attempt_count` INT NOT NULL DEFAULT 0,
    `next_attempt_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `locked_until` DATETIME NULL,
    `lock_token` VARCHAR(100) NULL,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT `uk_supplier_fulfillment_order` UNIQUE (`order_id`),
    CONSTRAINT `fk_supplier_fulfillment_order` FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`),
    CONSTRAINT `fk_supplier_fulfillment_supplier` FOREIGN KEY (`supplier_id`) REFERENCES `supplier_config`(`id`),
    INDEX `idx_supplier_fulfillment_claim` (`status`, `next_attempt_at`, `locked_until`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `supplier_config` (`name`, `provider_type`, `base_url`, `is_active`)
SELECT 'TunVnMMO API', 'TUNVNMMO', 'https://tunvnmmo.duckdns.org', FALSE
WHERE NOT EXISTS (SELECT 1 FROM `supplier_config`);
