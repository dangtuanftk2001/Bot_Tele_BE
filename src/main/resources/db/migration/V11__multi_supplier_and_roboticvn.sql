-- V11: Hỗ trợ đa nguồn API (TunVnMMO + Roboticvn) với mã sản phẩm/biến thể dạng chuỗi.
-- Mỗi lệnh ALTER TABLE / CREATE INDEX tách riêng để tương thích hoàn toàn với TiDB Cloud Serverless.

ALTER TABLE `product` ADD COLUMN `external_product_key` VARCHAR(128) NULL;

ALTER TABLE `product` ADD COLUMN `external_variant_key` VARCHAR(128) NULL;

CREATE INDEX `idx_product_supplier_variant` ON `product` (`supplier_id`, `external_variant_key`);

CREATE INDEX `idx_product_supplier_extkey` ON `product` (`supplier_id`, `external_product_key`);

-- Backfill mã sản phẩm chuỗi cho các sản phẩm EXTERNAL_API cũ (TunVnMMO)
UPDATE `product`
SET `external_product_key` = CAST(`external_product_id` AS CHAR)
WHERE `external_product_id` IS NOT NULL AND `external_product_key` IS NULL;
