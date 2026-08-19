-- Migration V2: Seed danh mục mặc định "Sản phẩm khác" (Bảo đảm is_active=TRUE và chuẩn hóa sort_order)
INSERT INTO `category` (`name`, `slug`, `description`, `is_active`, `sort_order`)
VALUES ('Sản phẩm khác', 'other', 'Danh mục mặc định cho các sản phẩm chưa được phân loại', TRUE, 9999)
ON DUPLICATE KEY UPDATE 
    `is_active` = TRUE,
    `sort_order` = 9999;
