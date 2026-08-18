USE `botshop`;

-- Tắt kiểm tra khóa ngoại và Safe mode để xóa / nạp dữ liệu mượt mà
SET FOREIGN_KEY_CHECKS = 0;
SET SQL_SAFE_UPDATES = 0;

-- 1. Xóa sạch dữ liệu cũ
DELETE FROM `user_notification_read`;
DELETE FROM `app_notifications`;
DELETE FROM `delivery_outbox`;
DELETE FROM `payment_webhook_event`;
DELETE FROM `wallet_transaction`;
DELETE FROM `account`;
DELETE FROM `account_import_log`;
DELETE FROM `order_item`;
DELETE FROM `order_table`;
DELETE FROM `wallet`;
DELETE FROM `telegram_customer`;
DELETE FROM `product`;
DELETE FROM `category`;
DELETE FROM `payment_config`;
DELETE FROM `user`;
DELETE FROM `maintenance_job`;

-- 2. Reset ID tự tăng
ALTER TABLE `category` AUTO_INCREMENT = 1;
ALTER TABLE `product` AUTO_INCREMENT = 1;
ALTER TABLE `account` AUTO_INCREMENT = 1;
ALTER TABLE `order_table` AUTO_INCREMENT = 1;
ALTER TABLE `order_item` AUTO_INCREMENT = 1;
ALTER TABLE `telegram_customer` AUTO_INCREMENT = 1;
ALTER TABLE `wallet` AUTO_INCREMENT = 1;
ALTER TABLE `wallet_transaction` AUTO_INCREMENT = 1;
ALTER TABLE `payment_config` AUTO_INCREMENT = 1;
ALTER TABLE `user` AUTO_INCREMENT = 1;
ALTER TABLE `app_notifications` AUTO_INCREMENT = 1;

-- ========================================================
-- 3. INSERT DỮ LIỆU BẢNG USER (Admin Mặc Định: admin / admin)
-- ========================================================
INSERT INTO `user` (`id`, `username`, `password`, `full_name`, `email`, `role`, `is_active`) 
VALUES (1, 'admin', '$2a$10$t2GkjzrieJIwOX5J.eTDxedxY3kg9pCOTf3AHxJRyAZTyn3z/hEzy', 'Administrator', 'admin@botshop.com', 'ADMIN', TRUE);

-- ========================================================
-- 4. INSERT DỮ LIỆU BẢNG PAYMENT_CONFIG (MBBank SePay)
-- ========================================================
INSERT INTO `payment_config` (`bank_name`, `account_number`, `account_holder`, `bank_code`, `is_active`, `is_default`, `webhook_provider`, `payment_timeout_minutes`, `bank_fee_type`, `bank_fee_amount`)
VALUES ('MBBank', '0988888888', 'NGUYEN VAN A', 'MB', TRUE, TRUE, 'SEPAY', 15, 'FIXED', 0.00);

-- ========================================================
-- 5. INSERT DỮ LIỆU BẢNG CATEGORY (Danh Mục)
-- ========================================================
INSERT INTO `category` (`id`, `name`, `slug`, `description`, `image_url`, `is_active`, `sort_order`) VALUES 
(1, 'Tài khoản Netflix', 'tai-khoan-netflix', 'Cung cấp tài khoản Netflix Premium 4K UHD chất lượng cao.', 'https://images.unsplash.com/photo-1574375927938-d5a98e8ffe85?w=500', TRUE, 1),
(2, 'Tài khoản Spotify', 'tai-khoan-spotify', 'Nâng cấp Spotify Premium chính chủ nghe nhạc không giới hạn.', 'https://images.unsplash.com/photo-1614680376593-902f749f7ffc?w=500', TRUE, 2),
(3, 'Phần mềm Microsoft', 'phan-mem-microsoft', 'Key bản quyền Windows 11, Office 365, Office 2021.', 'https://images.unsplash.com/photo-1633419461186-7d40a38105ec?w=500', TRUE, 3),
(4, 'Game Bản Quyền Steam', 'game-ban-quyen-steam', 'Tài khoản, CD Key game Steam bản quyền giá rẻ.', 'https://images.unsplash.com/photo-1612287271929-166c30f40d42?w=500', TRUE, 4),
(5, 'Thiết Kế & Học Tập', 'thiet-ke-hoc-tap', 'Canva Pro vĩnh viễn, Chat GPT Plus, Youtube Premium.', 'https://images.unsplash.com/photo-1626785774573-4b799315345d?w=500', TRUE, 5);

-- ========================================================
-- 6. INSERT DỮ LIỆU BẢNG PRODUCT (Sản Phẩm)
-- ========================================================
INSERT INTO `product` (`id`, `category_id`, `name`, `slug`, `description`, `price`, `image_url`, `is_active`, `delivery_mode`, `stock_count`, `account_format`, `display_type`) VALUES 
-- Danh mục 1: Netflix
(1, 1, 'Netflix Premium 1 Tháng (Tự Động)', 'netflix-premium-1-thang', 'Tài khoản Netflix 4K UHD 1 Profile riêng tư. Hệ thống tự động cấp acc ngay khi thanh toán.', 65000.00, 'https://images.unsplash.com/photo-1574375927938-d5a98e8ffe85?w=500', TRUE, 'AUTO', 0, 'Email|Mật khẩu|Mã PIN', 'MULTI_LINE'),
(2, 1, 'Netflix Gia Đình 1 Tháng (Nâng Cấp Chính Chủ)', 'netflix-gia-dinh-1-thang', 'Nâng cấp trực tiếp trên email cá nhân của bạn. Admin hỗ trợ làm thủ công trong 15 phút.', 260000.00, 'https://images.unsplash.com/photo-1574375927938-d5a98e8ffe85?w=500', TRUE, 'MANUAL', 20, 'Tài khoản|Mật khẩu', 'MULTI_LINE'),

-- Danh mục 2: Spotify
(3, 2, 'Spotify Premium 3 Tháng (Tự Động)', 'spotify-premium-3-thang', 'Tài khoản Spotify Premium 3 tháng cấp tự động.', 45000.00, 'https://images.unsplash.com/photo-1614680376593-902f749f7ffc?w=500', TRUE, 'AUTO', 0, 'Email|Mật khẩu', 'MULTI_LINE'),
(4, 2, 'Spotify Family 1 Năm (Nâng Cấp)', 'spotify-family-1-nam', 'Nâng cấp gói Spotify Family 1 năm không bị văng. Admin gửi link gia đình thủ công.', 180000.00, 'https://images.unsplash.com/photo-1614680376593-902f749f7ffc?w=500', TRUE, 'MANUAL', 50, 'Link mời gia đình', 'RAW'),

-- Danh mục 3: Microsoft
(5, 3, 'Key Office 365 Pro Plus (Vĩnh Viễn)', 'key-office-365-pro-plus', 'Key kích hoạt bản quyền Office 365 cho 5 thiết bị Windows/Mac/Android.', 120000.00, 'https://images.unsplash.com/photo-1633419461186-7d40a38105ec?w=500', TRUE, 'AUTO', 0, 'License Key', 'RAW'),
(6, 3, 'Key Windows 11 Pro Bản Quyền', 'key-windows-11-pro', 'Key Windows 11 Pro kích hoạt online vĩnh viễn theo mainboard.', 85000.00, 'https://images.unsplash.com/photo-1633419461186-7d40a38105ec?w=500', TRUE, 'AUTO', 0, 'Product Key', 'RAW'),

-- Danh mục 4: Steam Game
(7, 4, 'Black Myth: Wukong - Steam Key', 'black-myth-wukong-steam-key', 'CD Key bản quyền game Black Myth: Wukong kích hoạt trên tài khoản Steam cá nhân.', 1150000.00, 'https://images.unsplash.com/photo-1612287271929-166c30f40d42?w=500', TRUE, 'AUTO', 0, 'Steam CD Key', 'RAW'),

-- Danh mục 5: Thiết Kế & Học Tập
(8, 5, 'Canva Pro Bản Quyền (Gia Nhập Nhóm)', 'canva-pro-vinh-vien', 'Gia nhập đội nhóm Canva Pro mở khóa toàn bộ template và công cụ AI. Admin gửi link mời gia đình.', 99000.00, 'https://images.unsplash.com/photo-1626785774573-4b799315345d?w=500', TRUE, 'MANUAL', 100, 'Link mời nhóm Canva', 'RAW'),
(9, 5, 'Youtube Premium 6 Tháng (Chính Chủ)', 'youtube-premium-6-thang', 'Nâng cấp Youtube Premium trên chính Gmail cá nhân. Không quảng cáo, hỗ trợ Youtube Music.', 150000.00, 'https://images.unsplash.com/photo-1611162617213-7d7a39e9b1d7?w=500', TRUE, 'MANUAL', 30, 'Email|Trạng thái', 'MULTI_LINE');

-- ========================================================
-- 7. INSERT DỮ LIỆU BẢNG ACCOUNT (Kho Tài Khoản Khả Dụng - JSON Format)
-- ========================================================

-- Kho cho Product 1: Netflix Premium 1 Tháng (AUTO)
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(1, JSON_ARRAY('netflix_vip01@gmail.com', 'NetFlix@2026', 'PIN: 1234'), 'AVAILABLE', 'MANUAL'),
(1, JSON_ARRAY('netflix_vip02@gmail.com', 'NetFlix@2026', 'PIN: 5678'), 'AVAILABLE', 'MANUAL'),
(1, JSON_ARRAY('netflix_vip03@gmail.com', 'NetFlix@2026', 'PIN: 9999'), 'AVAILABLE', 'MANUAL'),
(1, JSON_ARRAY('netflix_vip04@gmail.com', 'NetFlix@2026', 'PIN: 8888'), 'AVAILABLE', 'MANUAL'),
(1, JSON_ARRAY('netflix_vip05@gmail.com', 'NetFlix@2026', 'PIN: 7777'), 'AVAILABLE', 'MANUAL');

-- Kho cho Product 2: Netflix Gia Đình (MANUAL - Có sẵn trong kho để Admin bốc)
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(2, JSON_ARRAY('netflix_family_master1@gmail.com', 'MasterFamilyPass#1'), 'AVAILABLE', 'MANUAL'),
(2, JSON_ARRAY('netflix_family_master2@gmail.com', 'MasterFamilyPass#2'), 'AVAILABLE', 'MANUAL'),
(2, JSON_ARRAY('netflix_family_master3@gmail.com', 'MasterFamilyPass#3'), 'AVAILABLE', 'MANUAL');

-- Kho cho Product 3: Spotify 3 Tháng (AUTO)
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(3, JSON_ARRAY('spotify_user01@outlook.com', 'Spot@Pass2026'), 'AVAILABLE', 'MANUAL'),
(3, JSON_ARRAY('spotify_user02@outlook.com', 'Spot@Pass2026'), 'AVAILABLE', 'MANUAL'),
(3, JSON_ARRAY('spotify_user03@outlook.com', 'Spot@Pass2026'), 'AVAILABLE', 'MANUAL');

-- Kho cho Product 4: Spotify Family Link (MANUAL)
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(4, JSON_ARRAY('https://spotify.com/family/join/invite/CODE_ALPHA_12345'), 'AVAILABLE', 'MANUAL'),
(4, JSON_ARRAY('https://spotify.com/family/join/invite/CODE_BETA_67890'), 'AVAILABLE', 'MANUAL');

-- Kho cho Product 5: Key Office 365 (AUTO)
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(5, JSON_ARRAY('OFFICE365-XXXXX-YYYYY-ZZZZZ-AAAAA'), 'AVAILABLE', 'MANUAL'),
(5, JSON_ARRAY('OFFICE365-BBBBB-CCCCC-DDDDD-EEEEE'), 'AVAILABLE', 'MANUAL'),
(5, JSON_ARRAY('OFFICE365-FFFFF-GGGGG-HHHHH-IIIII'), 'AVAILABLE', 'MANUAL');

-- Kho cho Product 6: Key Windows 11 (AUTO)
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(6, JSON_ARRAY('WIN11PRO-VK7JG-NPHTM-C97JM-9MPGT'), 'AVAILABLE', 'MANUAL'),
(6, JSON_ARRAY('WIN11PRO-W269N-WFGWX-YVC9B-4J6C9'), 'AVAILABLE', 'MANUAL');

-- Kho cho Product 7: Steam Key Black Myth Wukong (AUTO)
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(7, JSON_ARRAY('STEAM-WUKONG-DELUXE-KEY-8888-9999'), 'AVAILABLE', 'MANUAL'),
(7, JSON_ARRAY('STEAM-WUKONG-DELUXE-KEY-7777-6666'), 'AVAILABLE', 'MANUAL');

-- Kho cho Product 8: Canva Pro Link Mời (MANUAL)
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(8, JSON_ARRAY('https://www.canva.com/brand/join?token=INVITE_TOKEN_CANVA_01'), 'AVAILABLE', 'MANUAL'),
(8, JSON_ARRAY('https://www.canva.com/brand/join?token=INVITE_TOKEN_CANVA_02'), 'AVAILABLE', 'MANUAL');

-- ========================================================
-- 8. INSERT DỮ LIỆU BẢNG MAINTENANCE_JOB
-- ========================================================
INSERT INTO `maintenance_job` (`job_name`, `completed`)
VALUES ('ACCOUNT_FINGERPRINT_BACKFILL_V2', TRUE)
ON DUPLICATE KEY UPDATE `completed`=TRUE;

-- Bật lại kiểm tra khóa ngoại và Safe mode
SET FOREIGN_KEY_CHECKS = 1;
SET SQL_SAFE_UPDATES = 1;
