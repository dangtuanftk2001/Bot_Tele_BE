-- Migration V8: Thêm cột cho phép xử lý và lưu vết giải quyết sự kiện webhook cần review
ALTER TABLE `payment_webhook_event`
    ADD COLUMN IF NOT EXISTS `resolved_by` VARCHAR(100) NULL,
    ADD COLUMN IF NOT EXISTS `resolved_at` DATETIME NULL,
    ADD COLUMN IF NOT EXISTS `resolution_note` TEXT NULL;

-- Thêm index tối ưu truy vấn theo status và checkoutRequestId
CREATE INDEX IF NOT EXISTS `idx_payment_event_status` ON `payment_webhook_event` (`status`);
CREATE INDEX IF NOT EXISTS `idx_order_checkout_req` ON `order_table` (`checkout_request_id`);
