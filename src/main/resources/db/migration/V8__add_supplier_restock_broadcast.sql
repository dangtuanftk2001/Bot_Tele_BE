-- V8: Cấu hình tự động phát sóng hàng mới về cho sản phẩm nguồn API (có giãn cách chống spam & mẫu tin tùy chỉnh)
ALTER TABLE `supplier_config` ADD COLUMN `restock_broadcast_enabled` BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE `supplier_config` ADD COLUMN `restock_cooldown_minutes` INT NOT NULL DEFAULT 30;
ALTER TABLE `supplier_config` ADD COLUMN `restock_broadcast_template` TEXT NULL;
ALTER TABLE `product` ADD COLUMN `last_restock_notified_at` DATETIME NULL;
