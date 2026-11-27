-- V6: Cho phép Admin tùy chỉnh tin nhắn menu danh mục và danh sách sản phẩm thuộc danh mục
ALTER TABLE `bot_config` ADD COLUMN `category_menu_message` TEXT NULL;
ALTER TABLE `bot_config` ADD COLUMN `category_products_message` TEXT NULL;
