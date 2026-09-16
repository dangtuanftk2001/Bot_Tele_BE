-- Chặn thất thoát tiền trước go-live.

-- Đơn được Admin duyệt tay "đã nhận tiền": webhook đến sau với cùng mã đơn không được tự cộng ví
-- (có thể chính là giao dịch đã duyệt). Mã GD ngân hàng unique: một biên lai không duyệt được nhiều đơn.
ALTER TABLE order_table ADD COLUMN payment_confirmed_manually BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE order_table ADD COLUMN manual_payment_ref VARCHAR(100) NULL;
ALTER TABLE order_table ADD CONSTRAINT uk_order_manual_payment_ref UNIQUE (manual_payment_ref);

-- Có lần gửi lỗi mạng/timeout (Telegram có thể đã giao credential): không cho hoàn 100%.
ALTER TABLE delivery_outbox ADD COLUMN delivery_uncertain BOOLEAN NOT NULL DEFAULT FALSE;

-- Khóa webhook SePay lưu dạng "enc:v1:" + AES-GCM base64 (EncryptedStringConverter), dài hơn plaintext 255.
-- Giá trị plaintext cũ vẫn đọc được; Admin cần nhập lại key để được mã hóa.
ALTER TABLE payment_config MODIFY COLUMN webhook_api_key VARCHAR(1100) NULL;
ALTER TABLE payment_config MODIFY COLUMN webhook_secret VARCHAR(1100) NULL;

-- 0 = không giới hạn cho phép spam đơn PENDING giữ sạch kho và khóa lượt voucher.
ALTER TABLE payment_config ALTER COLUMN max_pending_orders_per_customer SET DEFAULT 3;
UPDATE payment_config SET max_pending_orders_per_customer = 3 WHERE max_pending_orders_per_customer = 0;
