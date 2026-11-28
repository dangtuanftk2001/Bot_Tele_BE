-- V12: Hỗ trợ nguồn Quang Truc Seller API v1.2.0 (gửi lời mời theo email + gia hạn 1/3/6 tháng).
-- Mỗi lệnh DDL tách riêng để tương thích hoàn toàn với TiDB Cloud Serverless.

ALTER TABLE `order_table` ADD COLUMN `invite_emails` TEXT NULL;

ALTER TABLE `order_table` ADD COLUMN `renew_target_order_ref` VARCHAR(64) NULL;

ALTER TABLE `order_table` ADD COLUMN `renew_months` INT NULL;

CREATE TABLE IF NOT EXISTS `supplier_seat` (
    `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    `supplier_id` BIGINT NOT NULL,
    `product_id` BIGINT NULL,
    `local_order_id` BIGINT NULL,
    `customer_telegram_id` BIGINT NOT NULL,
    `email` VARCHAR(255) NOT NULL,
    `remote_order_id` VARCHAR(64) NOT NULL,
    `status` VARCHAR(32) NOT NULL DEFAULT 'active',
    `expires_at` VARCHAR(64) NULL,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE INDEX `idx_supplier_seat_customer` ON `supplier_seat` (`customer_telegram_id`, `supplier_id`);

CREATE UNIQUE INDEX `uk_supplier_seat_supplier_remote` ON `supplier_seat` (`supplier_id`, `remote_order_id`);
