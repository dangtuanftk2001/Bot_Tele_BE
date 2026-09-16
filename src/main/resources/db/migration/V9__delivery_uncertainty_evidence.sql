-- Boolean delivery_uncertain (V8) chặn được hoàn tiền 100% nhưng không nói được vì sao và từ lúc nào.
-- Admin cần phân biệt hai nguồn nghi ngờ khác nhau để quyết cách xử lý:
--   SEND_TIMEOUT_OR_5XX          : lỗi mạng/5xx ngay trong lần gửi, tiến trình vẫn sống và đã ghi lại được.
--   LOCK_EXPIRED_WHILE_PROCESSING: tiến trình chết giữa lúc gửi, không bao giờ biết Telegram đã giao chưa.
ALTER TABLE `delivery_outbox`
  ADD COLUMN `delivery_uncertain_at` DATETIME NULL,
  ADD COLUMN `delivery_uncertain_reason` VARCHAR(100) NULL;
