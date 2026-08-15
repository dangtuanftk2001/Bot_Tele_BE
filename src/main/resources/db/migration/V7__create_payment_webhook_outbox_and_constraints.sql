-- 1. Bảng lưu vết Webhook Idempotency chống Replay
CREATE TABLE IF NOT EXISTS `payment_webhook_event` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `provider` VARCHAR(50) NOT NULL,
    `provider_transaction_id` VARCHAR(100) NOT NULL,
    `reference_code` VARCHAR(100) NULL,
    `amount` DECIMAL(19, 2) NOT NULL,
    `status` VARCHAR(50) NOT NULL,
    `error_code` VARCHAR(50) NULL,
    `raw_content` TEXT NULL,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT `uk_provider_event` UNIQUE (`provider`, `provider_transaction_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. Bảng Delivery Outbox chống mất hàng với Lease Lock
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

-- 3. Unique Idempotency Key cho Order Checkout Request
ALTER TABLE `order_table`
    ADD COLUMN IF NOT EXISTS `checkout_request_id` VARCHAR(100) NULL;
