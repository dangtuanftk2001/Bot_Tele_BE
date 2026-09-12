-- Bot API 9.4: icon_custom_emoji_id hiển thị custom emoji trước text của nút inline.
-- Nullable: sản phẩm chưa gắn icon vẫn hiển thị bình thường, chỉ không có icon riêng.
ALTER TABLE `product` ADD COLUMN `icon_custom_emoji_id` VARCHAR(64) NULL AFTER `image_url`;
