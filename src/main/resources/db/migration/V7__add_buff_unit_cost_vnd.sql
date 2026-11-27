-- V7: Lưu giá gốc Buff Token Muse AI (VNĐ / 1B) tự động đồng bộ từ API nguồn để tính giá hiển thị nhất quán
ALTER TABLE `supplier_config` ADD COLUMN `buff_unit_cost_vnd` DECIMAL(19,2) NULL;
ALTER TABLE `supplier_config` ADD COLUMN `buff_cost_synced_at` DATETIME NULL;
