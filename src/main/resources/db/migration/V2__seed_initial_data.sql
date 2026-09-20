-- ========================================================
-- DỮ LIỆU BAN ĐẦU (SEED DATA)
-- ========================================================

-- 1. Cấu hình thanh toán mặc định
INSERT INTO `payment_config` (`bank_name`, `account_number`, `account_holder`, `bank_code`, `is_active`, `is_default`, `webhook_provider`, `payment_timeout_minutes`, `bank_fee_type`, `bank_fee_amount`)
VALUES ('MBBank', '0988888888', 'NGUYEN VAN A', 'MB', TRUE, TRUE, 'SEPAY', 15, 'FIXED', 0.00)
ON DUPLICATE KEY UPDATE `id`=`id`;

-- 2. Đánh dấu job bảo trì vân tay hoàn thành
INSERT INTO `maintenance_job` (`job_name`, `completed`)
VALUES ('ACCOUNT_FINGERPRINT_BACKFILL_V2', TRUE)
ON DUPLICATE KEY UPDATE `job_name`=`job_name`;

-- 3. Danh mục mặc định "Sản phẩm khác"
INSERT INTO `category` (`name`, `slug`, `description`, `is_active`, `sort_order`)
VALUES ('Sản phẩm khác', 'other', 'Danh mục mặc định cho các sản phẩm chưa được phân loại', TRUE, 9999)
ON DUPLICATE KEY UPDATE
    `is_active` = TRUE,
    `sort_order` = 9999;
