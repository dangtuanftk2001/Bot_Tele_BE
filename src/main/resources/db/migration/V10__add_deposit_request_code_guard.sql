-- Mã nạp trùng = webhook cộng tiền cho ví người tạo request CŨ NHẤT
-- (WalletTransactionRepository.findFirstByReferenceCodeAndTypeOrderByIdAsc).
--
-- UNIQUE toàn cục trên reference_code KHÔNG dùng được:
--   - Cùng một NAP_x tồn tại ở cả dòng DEPOSIT_REQUEST lẫn dòng DEPOSIT.
--   - Khách chuyển 2 lần cùng mã = 2 dòng DEPOSIT hợp lệ.
--   - "REFUND" và "ADMIN_ADJUST" là literal lặp lại nhiều lần.
-- Vì vậy ràng buộc chỉ được áp trong phạm vi type = 'DEPOSIT_REQUEST'. MySQL/TiDB không có partial
-- index nên dùng cột sinh: giá trị NULL cho mọi type khác, và unique index cho phép NULL lặp lại.
--
-- VIRTUAL chứ không STORED: TiDB không cho thêm cột STORED qua ALTER TABLE.
--
-- Unique constraint nằm ở V11 riêng: DDL không transactional, gộp chung thì khi tạo index fail vì
-- dữ liệu trùng, cột đã tồn tại nhưng migration bị đánh dấu failed và chạy lại luôn fail.
ALTER TABLE `wallet_transaction`
  ADD COLUMN `deposit_request_code` VARCHAR(100)
  GENERATED ALWAYS AS (CASE WHEN `type` = 'DEPOSIT_REQUEST' THEN `reference_code` END) VIRTUAL;
