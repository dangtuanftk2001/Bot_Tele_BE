-- Chốt chặn cuối cho mã nạp trùng (xem V10 để hiểu vì sao phải qua cột sinh).
--
-- PREFLIGHT bắt buộc chạy trước trên DB có dữ liệu (reference_code là nullable, phải loại NULL
-- vì unique index cho phép nhiều NULL — nếu không sẽ báo blocker giả):
--
--   SELECT reference_code, COUNT(*) FROM wallet_transaction
--   WHERE type = 'DEPOSIT_REQUEST' AND reference_code IS NOT NULL
--   GROUP BY reference_code HAVING COUNT(*) > 1;
--
-- Nếu có kết quả: KHÔNG giữ dòng nào trên mã gốc và KHÔNG xóa dòng nào. Khách của dòng bị đổi mã
-- vẫn có thể đang giữ mã cũ trong tin nhắn chuyển khoản, nên để lại một dòng sở hữu mã gốc là tiếp
-- tục cộng nhầm ví. Thay vào đó đổi mã TẤT CẢ các dòng trùng sang NAP_QUARANTINE_<id>; webhook mang
-- mã cũ khi đó không tìm thấy request và tự rơi vào DEPOSIT_REQUEST_NOT_FOUND -> REVIEW_REQUIRED
-- kèm thông báo cho Admin (PaymentWebhookProcessor), rồi sinh mã mới và nhắn lại đúng từng khách.
--
-- Migration này fail là an toàn: V10 không bị ảnh hưởng, xử lý duplicate xong thì
-- `flyway repair` + chạy lại riêng V11.
ALTER TABLE `wallet_transaction`
  ADD CONSTRAINT `uk_wallet_tx_deposit_request_code` UNIQUE (`deposit_request_code`);
