-- V4: Cho phép chọn danh mục hiển thị nút Buff Token Muse AI (mặc định NULL = tự động theo danh mục có chữ "Muse")
ALTER TABLE `supplier_config` ADD COLUMN `buff_category_id` BIGINT NULL;
