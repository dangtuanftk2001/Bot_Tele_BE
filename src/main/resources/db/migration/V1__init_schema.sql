-- ========================================================
-- PHẦN 1: TẠO CẤU TRÚC CÁC BẢNG (SCHEMA)
-- ========================================================

CREATE TABLE `user` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `username` VARCHAR(255) NOT NULL UNIQUE,
    `password` VARCHAR(255) NOT NULL,
    `full_name` VARCHAR(255),
    `email` VARCHAR(255),
    `role` VARCHAR(50) NOT NULL DEFAULT 'STAFF',
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE `category` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `name` VARCHAR(255) NOT NULL,
    `slug` VARCHAR(255) NOT NULL UNIQUE,
    `description` TEXT,
    `image_url` VARCHAR(255),
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE,
    `sort_order` INT NOT NULL DEFAULT 0,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE `product` (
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
    `attributes` JSON, -- Cột tuỳ chỉnh (Được đưa thẳng vào cấu trúc gốc)
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    FOREIGN KEY (`category_id`) REFERENCES `category`(`id`)
);

CREATE TABLE `telegram_customer` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `telegram_id` BIGINT NOT NULL UNIQUE,
    `username` VARCHAR(255),
    `first_name` VARCHAR(255),
    `last_name` VARCHAR(255),
    `total_orders` INT NOT NULL DEFAULT 0,
    `total_spent` DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    `first_seen` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `last_seen` TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE `wallet` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `customer_id` BIGINT NOT NULL UNIQUE,
    `balance` DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    FOREIGN KEY (`customer_id`) REFERENCES `telegram_customer`(`id`)
);

CREATE TABLE `order_table` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `order_code` VARCHAR(100) NOT NULL UNIQUE,
    `customer_id` BIGINT NOT NULL,
    `total_amount` DECIMAL(19, 2) NOT NULL,
    `status` VARCHAR(50) NOT NULL DEFAULT 'PENDING',
    `delivery_mode` VARCHAR(50) NOT NULL DEFAULT 'AUTO',
    `payment_method` VARCHAR(50),
    `admin_note` TEXT,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    FOREIGN KEY (`customer_id`) REFERENCES `telegram_customer`(`id`)
);

CREATE TABLE `wallet_transaction` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `wallet_id` BIGINT NOT NULL,
    `type` VARCHAR(50) NOT NULL,
    `amount` DECIMAL(19, 2) NOT NULL,
    `balance_before` DECIMAL(19, 2) NOT NULL,
    `balance_after` DECIMAL(19, 2) NOT NULL,
    `reference_code` VARCHAR(100),
    `order_id` BIGINT,
    `description` TEXT,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (`wallet_id`) REFERENCES `wallet`(`id`),
    FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`)
);

CREATE TABLE `account_import_log` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `product_id` BIGINT NOT NULL,
    `source` VARCHAR(50) NOT NULL,
    `file_name` VARCHAR(255),
    `total_rows` INT NOT NULL DEFAULT 0,
    `success_count` INT NOT NULL DEFAULT 0,
    `error_count` INT NOT NULL DEFAULT 0,
    `error_details` TEXT,
    `status` VARCHAR(50) NOT NULL,
    `created_by` BIGINT NOT NULL,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (`product_id`) REFERENCES `product`(`id`),
    FOREIGN KEY (`created_by`) REFERENCES `user`(`id`)
);

CREATE TABLE `order_item` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `order_id` BIGINT NOT NULL,
    `product_id` BIGINT NOT NULL,
    `quantity` INT NOT NULL,
    `unit_price` DECIMAL(19, 2) NOT NULL,
    `subtotal` DECIMAL(19, 2) NOT NULL,
    FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`),
    FOREIGN KEY (`product_id`) REFERENCES `product`(`id`)
);

CREATE TABLE `account` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `product_id` BIGINT NOT NULL,
    `account_data` JSON NOT NULL,
    `status` VARCHAR(50) NOT NULL DEFAULT 'AVAILABLE',
    `order_item_id` BIGINT,
    `import_source` VARCHAR(50) DEFAULT 'MANUAL',
    `import_log_id` BIGINT,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `sold_at` TIMESTAMP,
    FOREIGN KEY (`product_id`) REFERENCES `product`(`id`),
    FOREIGN KEY (`order_item_id`) REFERENCES `order_item`(`id`),
    FOREIGN KEY (`import_log_id`) REFERENCES `account_import_log`(`id`)
);

CREATE TABLE `payment_config` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `bank_name` VARCHAR(100) NOT NULL,
    `account_number` VARCHAR(100) NOT NULL,
    `account_holder` VARCHAR(255) NOT NULL,
    `bank_code` VARCHAR(50),
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE,
    `is_default` BOOLEAN NOT NULL DEFAULT FALSE,
    `webhook_provider` VARCHAR(50) DEFAULT 'NONE',
    `webhook_secret` VARCHAR(255),
    `webhook_api_key` VARCHAR(255),
    `provider_bank_acc_id` VARCHAR(100),
    `payment_timeout_minutes` INT NOT NULL DEFAULT 15,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE `payment` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `order_id` BIGINT NOT NULL,
    `payment_config_id` BIGINT,
    `amount` DECIMAL(19, 2) NOT NULL,
    `method` VARCHAR(50) NOT NULL,
    `status` VARCHAR(50) NOT NULL DEFAULT 'PENDING',
    `transaction_ref` VARCHAR(255),
    `bank_code` VARCHAR(50),
    `qr_data` TEXT,
    `expired_at` TIMESTAMP,
    `confirmed_at` TIMESTAMP,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`),
    FOREIGN KEY (`payment_config_id`) REFERENCES `payment_config`(`id`)
);

CREATE TABLE `app_notifications` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `title` VARCHAR(255) NULL,
    `message` TEXT NULL,
    `type` VARCHAR(255) NULL,
    `reference_id` VARCHAR(255) NULL,
    `is_read` BOOLEAN NOT NULL DEFAULT FALSE,
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);


-- ========================================================
-- PHẦN 2: THÊM DỮ LIỆU MẪU (SEED DATA)
-- ========================================================

-- Tạo tài khoản Admin mặc định (Pass: admin)
INSERT INTO `user` (`username`, `password`, `full_name`, `role`, `is_active`) VALUES 
('admin', '$2a$10$wN9X.Z6V7J4Y4bJ3X0V5N.Y8/P9M/K5U0B3X/Z9H2Y5V4N8', 'System Admin', 'ADMIN', 1);

-- Danh mục
INSERT INTO `category` (`name`, `slug`, `description`, `image_url`, `is_active`, `sort_order`) VALUES 
('Tài khoản Netflix', 'tai-khoan-netflix', 'Cung cấp tài khoản Netflix Premium giá rẻ, chất lượng cao.', 'https://example.com/images/netflix.png', 1, 0),
('Tài khoản Spotify', 'tai-khoan-spotify', 'Nâng cấp Spotify Premium chính chủ.', 'https://example.com/images/spotify.png', 1, 0),
('Phần mềm Office', 'phan-mem-office', 'Key bản quyền Office 365, Office 2021.', 'https://example.com/images/office.png', 1, 0),
('Game Steam', 'game-steam', 'Tài khoản, key game Steam bản quyền.', 'https://example.com/images/steam.png', 1, 0);

-- Sản phẩm
INSERT INTO `product` (`category_id`, `name`, `slug`, `description`, `price`, `image_url`, `delivery_mode`, `stock_count`, `is_active`) VALUES 
(1, 'Netflix Premium 1 Tháng', 'netflix-premium-1-thang', 'Tài khoản dùng chung 1 tháng. 4K UHD.', 65000.00, 'https://example.com/images/nf-1m.png', 'AUTO', 3, 1),
(1, 'Netflix Gia Đình 1 Tháng (Chính Chủ)', 'netflix-gia-dinh-1-thang', 'Nâng cấp email cá nhân.', 250000.00, 'https://example.com/images/nf-family.png', 'MANUAL', 10, 1),
(2, 'Spotify Premium 1 Tháng', 'spotify-premium-1-thang', 'Nâng cấp gói Premium 1 tháng.', 25000.00, 'https://example.com/images/sp-1m.png', 'MANUAL', 100, 1),
(3, 'Key Office 365 vĩnh viễn', 'key-office-365', 'Key kích hoạt Office 365.', 150000.00, 'https://example.com/images/office365.png', 'AUTO', 2, 1),
(4, 'Black Myth: Wukong - Steam Key', 'black-myth-wukong', 'Key game Black Myth: Wukong.', 1150000.00, 'https://example.com/images/wukong.png', 'AUTO', 1, 1);

-- Kho tài khoản cho các sản phẩm giao tự động (AUTO)
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(1, '["netflix_user1@gmail.com", "pass1234"]', 'AVAILABLE', 'MANUAL'),
(1, '["netflix_user2@gmail.com", "pass1234"]', 'AVAILABLE', 'MANUAL'),
(1, '["netflix_user3@gmail.com", "pass1234"]', 'AVAILABLE', 'MANUAL'),
(4, '["OFFICE-365-KEY-ABC123XYZ"]', 'AVAILABLE', 'MANUAL'),
(4, '["OFFICE-365-KEY-DEF456UVW"]', 'AVAILABLE', 'MANUAL'),
(5, '["STEAM-KEY-WUKONG-111222"]', 'AVAILABLE', 'MANUAL');
