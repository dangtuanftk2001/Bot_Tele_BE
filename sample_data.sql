USE `botshop`;

-- Tắt chế độ bảo vệ (Safe Mode) để cho phép xóa sạch dữ liệu
SET SQL_SAFE_UPDATES = 0;

-- Xóa dữ liệu cũ để tránh lỗi trùng lặp (nếu cần chạy lại nhiều lần)
DELETE FROM `account`;
DELETE FROM `product`;
DELETE FROM `category`;

-- Reset ID tự tăng
ALTER TABLE `category` AUTO_INCREMENT = 1;
ALTER TABLE `product` AUTO_INCREMENT = 1;
ALTER TABLE `account` AUTO_INCREMENT = 1;

-- ========================================================
-- 1. INSERT DỮ LIỆU BẢNG CATEGORY
-- (Bỏ qua is_active, sort_order, created_at vì đã có DEFAULT)
-- ========================================================
INSERT INTO `category` (`name`, `slug`, `description`, `image_url`) VALUES 
('Tài khoản Netflix', 'tai-khoan-netflix', 'Cung cấp tài khoản Netflix Premium giá rẻ, chất lượng cao.', 'https://example.com/images/netflix.png'),
('Tài khoản Spotify', 'tai-khoan-spotify', 'Nâng cấp Spotify Premium chính chủ.', 'https://example.com/images/spotify.png'),
('Phần mềm Office', 'phan-mem-office', 'Key bản quyền Office 365, Office 2021.', 'https://example.com/images/office.png'),
('Game Steam', 'game-steam', 'Tài khoản, key game Steam bản quyền.', 'https://example.com/images/steam.png');


-- ========================================================
-- 2. INSERT DỮ LIỆU BẢNG PRODUCT
-- (Bỏ qua created_at, updated_at vì đã có DEFAULT)
-- ========================================================

-- Sản phẩm cho Category 1 (Netflix)
INSERT INTO `product` (`category_id`, `name`, `slug`, `description`, `price`, `image_url`, `delivery_mode`, `stock_count`) VALUES 
(1, 'Netflix Premium 1 Tháng', 'netflix-premium-1-thang', 'Tài khoản dùng chung 1 tháng. 4K UHD.', 65000.00, 'https://example.com/images/nf-1m.png', 'AUTO', 50),
(1, 'Netflix Gia Đình 1 Tháng (Chính Chủ)', 'netflix-gia-dinh-1-thang', 'Nâng cấp email cá nhân.', 250000.00, 'https://example.com/images/nf-family.png', 'MANUAL', 10);

-- Sản phẩm cho Category 2 (Spotify)
INSERT INTO `product` (`category_id`, `name`, `slug`, `description`, `price`, `image_url`, `delivery_mode`, `stock_count`) VALUES 
(2, 'Spotify Premium 1 Tháng', 'spotify-premium-1-thang', 'Nâng cấp gói Premium 1 tháng.', 25000.00, 'https://example.com/images/sp-1m.png', 'MANUAL', 100);

-- Sản phẩm cho Category 3 (Office)
INSERT INTO `product` (`category_id`, `name`, `slug`, `description`, `price`, `image_url`, `delivery_mode`, `stock_count`) VALUES 
(3, 'Key Office 365 vĩnh viễn', 'key-office-365', 'Key kích hoạt Office 365.', 150000.00, 'https://example.com/images/office365.png', 'AUTO', 200);

-- Sản phẩm cho Category 4 (Steam)
INSERT INTO `product` (`category_id`, `name`, `slug`, `description`, `price`, `image_url`, `delivery_mode`, `stock_count`) VALUES 
(4, 'Black Myth: Wukong - Steam Key', 'black-myth-wukong', 'Key game Black Myth: Wukong.', 1150000.00, 'https://example.com/images/wukong.png', 'AUTO', 15);


-- ========================================================
-- 3. INSERT DỮ LIỆU BẢNG ACCOUNT (Kho tài khoản)
-- (Sản phẩm AUTO cần có account trong kho để bot tự động giao)
-- ========================================================

-- Giả sử Product ID 1 (Netflix 1 Tháng) là AUTO
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(1, 'netflix_user1@gmail.com|pass1234', 'AVAILABLE', 'MANUAL'),
(1, 'netflix_user2@gmail.com|pass1234', 'AVAILABLE', 'MANUAL'),
(1, 'netflix_user3@gmail.com|pass1234', 'AVAILABLE', 'MANUAL');

-- Giả sử Product ID 4 (Key Office 365) là AUTO
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(4, 'OFFICE-365-KEY-ABC123XYZ', 'AVAILABLE', 'MANUAL'),
(4, 'OFFICE-365-KEY-DEF456UVW', 'AVAILABLE', 'MANUAL');

-- Giả sử Product ID 5 (Black Myth: Wukong) là AUTO
INSERT INTO `account` (`product_id`, `account_data`, `status`, `import_source`) VALUES 
(5, 'STEAM-KEY-WUKONG-111222', 'AVAILABLE', 'MANUAL');
