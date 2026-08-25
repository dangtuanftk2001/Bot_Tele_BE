-- ========================================================
-- PHẦN 1: TẠO CẤU TRÚC TOÀN BỘ CÁC BẢNG (SCHEMA)
-- ========================================================

CREATE TABLE IF NOT EXISTS `user` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `username` VARCHAR(255) NOT NULL UNIQUE,
    `password` VARCHAR(255) NOT NULL,
    `full_name` VARCHAR(255),
    `email` VARCHAR(255),
    `role` VARCHAR(50) NOT NULL DEFAULT 'STAFF',
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE,
    `is_deleted` BOOLEAN NOT NULL DEFAULT FALSE,
    `deleted_at` DATETIME NULL,
    `telegram_chat_id` VARCHAR(100) NULL,
    `phone_number` VARCHAR(50) NULL,
    `zalo` VARCHAR(255) NULL,
    `telegram_username` VARCHAR(100) NULL,
    `is_support_contact` BOOLEAN NOT NULL DEFAULT TRUE,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX `idx_user_deleted` (`is_deleted`),
    INDEX `idx_user_active` (`is_active`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `category` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `name` VARCHAR(255) NOT NULL,
    `slug` VARCHAR(255) NOT NULL UNIQUE,
    `description` TEXT,
    `image_url` VARCHAR(255),
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE,
    `sort_order` INT NOT NULL DEFAULT 0,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `product` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `category_id` BIGINT NOT NULL,
    `name` VARCHAR(255) NOT NULL,
    `slug` VARCHAR(255) NOT NULL UNIQUE,
    `description` TEXT,
    `price` DECIMAL(19, 2) NOT NULL,
    `image_url` VARCHAR(255),
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE,
    `delivery_mode` VARCHAR(50) NOT NULL DEFAULT 'AUTO',
    `stock_count` INT NOT NULL DEFAULT 0,
    `account_format` VARCHAR(255) DEFAULT 'Tài khoản|Mật khẩu',
    `display_type` VARCHAR(50) DEFAULT 'MULTI_LINE',
    `attributes` JSON,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT `fk_product_category` FOREIGN KEY (`category_id`) REFERENCES `category`(`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `telegram_customer` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `telegram_id` BIGINT NOT NULL UNIQUE,
    `username` VARCHAR(255),
    `first_name` VARCHAR(255),
    `last_name` VARCHAR(255),
    `total_orders` INT NOT NULL DEFAULT 0,
    `total_spent` DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    `is_deleted` BOOLEAN NOT NULL DEFAULT FALSE,
    `deleted_at` DATETIME NULL,
    `first_seen` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `last_seen` TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `wallet` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `customer_id` BIGINT NOT NULL UNIQUE,
    `balance` DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT `fk_wallet_customer` FOREIGN KEY (`customer_id`) REFERENCES `telegram_customer`(`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `order_table` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `order_code` VARCHAR(100) NOT NULL UNIQUE,
    `checkout_request_id` VARCHAR(100) NULL,
    `customer_id` BIGINT NULL,
    `customer_telegram_id` BIGINT NULL,
    `customer_username` VARCHAR(255) NULL,
    `customer_full_name` VARCHAR(255) NULL,
    `subtotal_amount` DECIMAL(19, 2) NULL,
    `fee_amount` DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    `total_amount` DECIMAL(19, 2) NOT NULL,
    `status` VARCHAR(50) NOT NULL DEFAULT 'PENDING',
    `delivery_mode` VARCHAR(50) NOT NULL DEFAULT 'AUTO',
    `payment_method` VARCHAR(50),
    `telegram_message_id` INT NULL,
    `delivery_source` VARCHAR(20) NULL,
    `manual_delivery_content` TEXT NULL,
    `manually_delivered_by` VARCHAR(100) NULL,
    `manually_delivered_at` DATETIME NULL,
    `admin_note` TEXT,
    `voucher_id` BIGINT NULL,
    `voucher_code` VARCHAR(100) NULL,
    `discount_amount` DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT `fk_order_customer` FOREIGN KEY (`customer_id`) REFERENCES `telegram_customer`(`id`),
    CONSTRAINT `uk_order_checkout_request` UNIQUE (`checkout_request_id`),
    INDEX `idx_order_checkout_req` (`checkout_request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `wallet_transaction` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `idempotency_key` VARCHAR(100) NULL,
    `wallet_id` BIGINT NOT NULL,
    `type` VARCHAR(50) NOT NULL,
    `amount` DECIMAL(19, 2) NOT NULL,
    `balance_before` DECIMAL(19, 2) NOT NULL,
    `balance_after` DECIMAL(19, 2) NOT NULL,
    `reference_code` VARCHAR(100),
    `order_id` BIGINT,
    `description` TEXT,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT `fk_wallet_tx_wallet` FOREIGN KEY (`wallet_id`) REFERENCES `wallet`(`id`),
    CONSTRAINT `fk_wallet_tx_order` FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`),
    CONSTRAINT `uk_wallet_transaction_idempotency` UNIQUE (`idempotency_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `order_item` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `order_id` BIGINT NOT NULL,
    `product_id` BIGINT NOT NULL,
    `quantity` INT NOT NULL,
    `unit_price` DECIMAL(19, 2) NOT NULL,
    `subtotal` DECIMAL(19, 2) NOT NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT `fk_order_item_order` FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`),
    CONSTRAINT `fk_order_item_product` FOREIGN KEY (`product_id`) REFERENCES `product`(`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `account_import_log` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `product_id` BIGINT NOT NULL,
    `source` VARCHAR(50) NOT NULL,
    `file_name` VARCHAR(255),
    `total_rows` INT NOT NULL DEFAULT 0,
    `success_count` INT NOT NULL DEFAULT 0,
    `error_count` INT NOT NULL DEFAULT 0,
    `error_details` TEXT NULL,
    `status` VARCHAR(50) NOT NULL DEFAULT 'PROCESSING',
    `created_by` BIGINT NOT NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT `fk_import_log_product` FOREIGN KEY (`product_id`) REFERENCES `product`(`id`),
    CONSTRAINT `fk_import_log_user` FOREIGN KEY (`created_by`) REFERENCES `user`(`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `account` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `product_id` BIGINT NOT NULL,
    `account_data` JSON NOT NULL,
    `credential_fingerprint` VARCHAR(64) NULL,
    `status` VARCHAR(50) NOT NULL DEFAULT 'AVAILABLE',
    `order_item_id` BIGINT,
    `import_source` VARCHAR(50) NOT NULL DEFAULT 'MANUAL',
    `import_log_id` BIGINT,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `sold_at` TIMESTAMP NULL,
    CONSTRAINT `fk_account_product` FOREIGN KEY (`product_id`) REFERENCES `product`(`id`),
    CONSTRAINT `fk_account_order_item` FOREIGN KEY (`order_item_id`) REFERENCES `order_item`(`id`),
    CONSTRAINT `fk_account_import_log` FOREIGN KEY (`import_log_id`) REFERENCES `account_import_log`(`id`),
    CONSTRAINT `uk_account_product_fingerprint` UNIQUE (`product_id`, `credential_fingerprint`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `payment_config` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `bank_name` VARCHAR(100) NOT NULL,
    `account_number` VARCHAR(50) NOT NULL,
    `account_holder` VARCHAR(100) NOT NULL,
    `bank_code` VARCHAR(50),
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE,
    `is_default` BOOLEAN NOT NULL DEFAULT FALSE,
    `default_guard` TINYINT GENERATED ALWAYS AS (
        CASE WHEN `is_default` = TRUE THEN 1 ELSE NULL END
    ) STORED,
    `webhook_provider` VARCHAR(50) NOT NULL DEFAULT 'NONE',
    `webhook_api_key` VARCHAR(255),
    `webhook_secret` VARCHAR(255),
    `provider_bank_acc_id` VARCHAR(100),
    `payment_timeout_minutes` INT NOT NULL DEFAULT 15,
    `bank_fee_type` VARCHAR(20) NOT NULL DEFAULT 'FIXED',
    `bank_fee_amount` DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    `guide_content` TEXT NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY `uk_payment_config_single_default` (`default_guard`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `payment` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `order_id` BIGINT NOT NULL,
    `payment_config_id` BIGINT NULL,
    `amount` DECIMAL(19, 2) NOT NULL,
    `method` VARCHAR(50) NOT NULL,
    `status` VARCHAR(50) NOT NULL DEFAULT 'PENDING',
    `transaction_ref` VARCHAR(100) NULL,
    `bank_code` VARCHAR(50) NULL,
    `qr_data` TEXT NULL,
    `expired_at` DATETIME NULL,
    `confirmed_at` DATETIME NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT `fk_payment_order` FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`),
    CONSTRAINT `fk_payment_config` FOREIGN KEY (`payment_config_id`) REFERENCES `payment_config`(`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `app_notifications` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `title` VARCHAR(255) NOT NULL,
    `message` TEXT,
    `type` VARCHAR(50) NOT NULL,
    `reference_id` VARCHAR(100),
    `is_read` BOOLEAN NOT NULL DEFAULT FALSE,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `user_notification_read` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `user_id` BIGINT NOT NULL,
    `notification_id` BIGINT NOT NULL,
    `read_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT `fk_user_notif_user` FOREIGN KEY (`user_id`) REFERENCES `user`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_user_notif_notification` FOREIGN KEY (`notification_id`) REFERENCES `app_notifications`(`id`) ON DELETE CASCADE,
    UNIQUE KEY `uk_user_notification` (`user_id`, `notification_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `payment_webhook_event` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `provider` VARCHAR(50) NOT NULL,
    `provider_transaction_id` VARCHAR(100) NOT NULL,
    `reference_code` VARCHAR(100) NULL,
    `amount` DECIMAL(19, 2) NOT NULL,
    `status` VARCHAR(50) NOT NULL,
    `error_code` VARCHAR(50) NULL,
    `raw_content` TEXT NULL,
    `resolved_by` VARCHAR(100) NULL,
    `resolved_at` DATETIME NULL,
    `resolution_note` TEXT NULL,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT `uk_provider_event` UNIQUE (`provider`, `provider_transaction_id`),
    INDEX `idx_payment_event_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `delivery_outbox` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `order_id` BIGINT NOT NULL,
    `customer_telegram_id` BIGINT NOT NULL,
    `credential_content` TEXT NOT NULL,
    `status` VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    `retry_count` INT NOT NULL DEFAULT 0,
    `next_attempt_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `locked_until` DATETIME NULL,
    `lock_token` VARCHAR(100) NULL,
    `telegram_message_id` BIGINT NULL,
    `last_error` TEXT NULL,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT `uk_delivery_outbox_order` UNIQUE (`order_id`),
    CONSTRAINT `fk_delivery_outbox_order` FOREIGN KEY (`order_id`) REFERENCES `order_table` (`id`),
    INDEX `idx_outbox_claim` (`status`, `next_attempt_at`, `locked_until`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `maintenance_job` (
    `job_name` VARCHAR(100) PRIMARY KEY,
    `completed` BOOLEAN NOT NULL DEFAULT FALSE,
    `completed_at` DATETIME NULL,
    `last_error` TEXT NULL,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `bot_config` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `bot_token_encrypted` VARCHAR(255) NOT NULL,
    `bot_username` VARCHAR(100) NOT NULL,
    `masked_token` VARCHAR(50) NOT NULL,
    `mode` VARCHAR(20) NOT NULL,
    `webhook_url` VARCHAR(255) NULL,
    `webhook_secret_encrypted` VARCHAR(500) NULL,
    `admin_chat_id` BIGINT NULL,
    `contact_telegram` VARCHAR(100) NULL,
    `contact_phone` VARCHAR(50) NULL,
    `status` VARCHAR(20) NOT NULL DEFAULT 'DISCONNECTED',
    `is_active` BOOLEAN NOT NULL DEFAULT FALSE,
    `active_guard` TINYINT(1) GENERATED ALWAYS AS (IF(`is_active` = 1, 1, NULL)) STORED,
    `error_message` TEXT NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT `uk_bot_active_single` UNIQUE (`active_guard`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `telegram_update_inbox` (
    `update_id` BIGINT PRIMARY KEY,
    `status` VARCHAR(20) NOT NULL DEFAULT 'RECEIVED',
    `payload_json` JSON NOT NULL,
    `attempts` INT NOT NULL DEFAULT 0,
    `last_error` TEXT NULL,
    `locked_until` TIMESTAMP NULL,
    `processed_at` TIMESTAMP NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX `idx_inbox_status_locked` (`status`, `locked_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `bot_config_audit_log` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `bot_config_id` BIGINT NOT NULL,
    `action` VARCHAR(50) NOT NULL,
    `performed_by` VARCHAR(100) NOT NULL,
    `details` TEXT NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_audit_config_id` (`bot_config_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ========================================================
-- BẢNG VOUCHER & QUẢN LÝ MÃ GIẢM GIÁ
-- ========================================================

CREATE TABLE IF NOT EXISTS `voucher` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `code` VARCHAR(100) NOT NULL UNIQUE,
    `description` VARCHAR(255),
    `discount_type` VARCHAR(10) NOT NULL,           -- 'PERCENT' | 'FIXED'
    `discount_value` DECIMAL(19, 2) NOT NULL,
    `max_discount_amount` DECIMAL(19, 2) NULL,      -- Cap giảm tối đa (khi PERCENT)
    `min_order_amount` DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    `scope` VARCHAR(20) NOT NULL DEFAULT 'ALL',      -- 'ALL' | 'PRODUCTS'
    `target` VARCHAR(20) NOT NULL DEFAULT 'PUBLIC',   -- 'PUBLIC' | 'SPECIFIC'
    `total_quantity` INT NULL,                       -- NULL = vô hạn
    `used_count` INT NOT NULL DEFAULT 0,
    `max_usage_per_customer` INT NOT NULL DEFAULT 1,
    `start_date` DATETIME NULL,
    `end_date` DATETIME NULL,
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE,
    `is_deleted` BOOLEAN NOT NULL DEFAULT FALSE,
    `deleted_at` DATETIME NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX `idx_voucher_code` (`code`),
    INDEX `idx_voucher_active` (`is_active`),
    INDEX `idx_voucher_deleted` (`is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `voucher_product` (
    `voucher_id` BIGINT NOT NULL,
    `product_id` BIGINT NOT NULL,
    PRIMARY KEY (`voucher_id`, `product_id`),
    CONSTRAINT `fk_voucher_product_voucher` FOREIGN KEY (`voucher_id`) REFERENCES `voucher`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_voucher_product_product` FOREIGN KEY (`product_id`) REFERENCES `product`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `voucher_customer` (
    `voucher_id` BIGINT NOT NULL,
    `customer_id` BIGINT NOT NULL,
    PRIMARY KEY (`voucher_id`, `customer_id`),
    CONSTRAINT `fk_voucher_customer_voucher` FOREIGN KEY (`voucher_id`) REFERENCES `voucher`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_voucher_customer_customer` FOREIGN KEY (`customer_id`) REFERENCES `telegram_customer`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `voucher_usage` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `voucher_id` BIGINT NOT NULL,
    `customer_id` BIGINT NOT NULL,
    `order_id` BIGINT NOT NULL,
    `discount_amount` DECIMAL(19, 2) NOT NULL,
    `used_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT `fk_voucher_usage_voucher` FOREIGN KEY (`voucher_id`) REFERENCES `voucher`(`id`),
    CONSTRAINT `fk_voucher_usage_customer` FOREIGN KEY (`customer_id`) REFERENCES `telegram_customer`(`id`),
    CONSTRAINT `fk_voucher_usage_order` FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`),
    INDEX `idx_usage_voucher_customer` (`voucher_id`, `customer_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ========================================================
-- BẢNG NHẬT KÝ THAO TÁC QUẢN TRỊ (ADMIN AUDIT LOG)
-- ========================================================

CREATE TABLE IF NOT EXISTS `admin_audit_log` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `admin_username` VARCHAR(100) NOT NULL,
    `action_type` VARCHAR(50) NOT NULL,
    `target_id` VARCHAR(100),
    `details` TEXT,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_admin_audit_action` (`action_type`),
    INDEX `idx_admin_audit_username` (`admin_username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ========================================================
-- PHẦN 2: DỮ LIỆU BAN ĐẦU (SEED DATA)
-- ========================================================

-- 1. Tài khoản quản trị mặc định (admin / admin)
-- INSERT INTO `user` (`username`, `password`, `full_name`, `email`, `role`, `is_active`) 
-- VALUES ('admin', '$2a$10$t2GkjzrieJIwOX5J.eTDxedxY3kg9pCOTf3AHxJRyAZTyn3z/hEzy', 'Administrator', 'admin@botshop.com', 'ADMIN', TRUE)
-- ON DUPLICATE KEY UPDATE `id`=`id`;

-- 2. Cấu hình thanh toán mặc định
INSERT INTO `payment_config` (`bank_name`, `account_number`, `account_holder`, `bank_code`, `is_active`, `is_default`, `webhook_provider`, `payment_timeout_minutes`, `bank_fee_type`, `bank_fee_amount`)
VALUES ('MBBank', '0988888888', 'NGUYEN VAN A', 'MB', TRUE, TRUE, 'SEPAY', 15, 'FIXED', 0.00)
ON DUPLICATE KEY UPDATE `id`=`id`;

-- 3. Đánh dấu job bảo trì vân tay hoàn thành
INSERT INTO `maintenance_job` (`job_name`, `completed`)
VALUES ('ACCOUNT_FINGERPRINT_BACKFILL_V2', TRUE)
ON DUPLICATE KEY UPDATE `job_name`=`job_name`;
