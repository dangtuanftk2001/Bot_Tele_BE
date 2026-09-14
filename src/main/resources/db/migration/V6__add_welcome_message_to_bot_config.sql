-- Lời chào /start do Admin tự soạn từ trang quản trị.
-- NULL = dùng DEFAULT_WELCOME_TEMPLATE trong MenuBotHandler (hành vi cũ, không đổi).
-- TEXT vì Telegram cho phép tối đa 4096 ký tự và emoji chiếm nhiều byte.
ALTER TABLE `bot_config` ADD COLUMN `welcome_message` TEXT NULL AFTER `contact_phone`;
