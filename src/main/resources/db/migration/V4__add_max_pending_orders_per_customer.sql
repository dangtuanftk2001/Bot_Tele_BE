-- Số đơn chờ thanh toán (PENDING, chuyển khoản) tối đa mỗi khách được giữ cùng lúc.
-- 0 = không giới hạn (giữ nguyên hành vi cũ khi deploy).
ALTER TABLE payment_config ADD COLUMN max_pending_orders_per_customer INT NOT NULL DEFAULT 0;
