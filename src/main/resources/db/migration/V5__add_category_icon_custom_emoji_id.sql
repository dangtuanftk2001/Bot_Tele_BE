-- Bot API 9.4: icon_custom_emoji_id hiển thị custom emoji trước text của nút inline danh mục.
-- Nullable: danh mục chưa gắn icon riêng vẫn hiển thị bình thường với icon mặc định (📁).
ALTER TABLE `category` ADD COLUMN `icon_custom_emoji_id` VARCHAR(64) NULL AFTER `image_url`;
