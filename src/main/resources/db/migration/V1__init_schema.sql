-- V1__init_schema.sql

-- KHỞI TẠO DATABASE (Chỉ chạy khi bạn copy file này vào MySQL/phpMyAdmin chạy thủ công)
DROP DATABASE IF EXISTS `botshop`;
CREATE DATABASE IF NOT EXISTS `botshop` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE `botshop`;

-- Bảng quản trị viên (Admin/Staff) quản lý hệ thống
CREATE TABLE `user` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính, ID tự tăng
    `username` VARCHAR(255) NOT NULL UNIQUE, -- Tên đăng nhập (duy nhất)
    `password` VARCHAR(255) NOT NULL, -- Mật khẩu (đã được mã hóa bcrypt)
    `full_name` VARCHAR(255), -- Họ và tên người dùng
    `email` VARCHAR(255), -- Địa chỉ email
    `role` VARCHAR(50) NOT NULL DEFAULT 'STAFF', -- Quyền hạn: ADMIN (toàn quyền) hoặc STAFF (nhân viên)
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE, -- Trạng thái tài khoản (đang hoạt động hay bị khóa)
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP, -- Thời gian tạo tài khoản
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP -- Thời gian cập nhật tài khoản gần nhất
);

-- Bảng danh mục sản phẩm (Ví dụ: Tài khoản Netflix, Tài khoản Spotify)
CREATE TABLE `category` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính
    `name` VARCHAR(255) NOT NULL, -- Tên danh mục hiển thị cho khách hàng
    `slug` VARCHAR(255) NOT NULL UNIQUE, -- Đường dẫn tĩnh (để làm link web sau này, ví dụ: tai-khoan-netflix)
    `description` TEXT, -- Mô tả chi tiết về danh mục
    `image_url` VARCHAR(255), -- Đường dẫn tới ảnh đại diện của danh mục
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE, -- Trạng thái hiển thị (TRUE = cho phép khách thấy)
    `sort_order` INT NOT NULL DEFAULT 0, -- Thứ tự sắp xếp hiển thị trên bot/web (càng nhỏ càng đứng trước)
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP -- Thời gian tạo
);

-- Bảng sản phẩm cụ thể (Ví dụ: Netflix 1 tháng, Netflix 3 tháng)
CREATE TABLE `product` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính
    `category_id` BIGINT NOT NULL, -- ID của danh mục chứa sản phẩm này
    `name` VARCHAR(255) NOT NULL, -- Tên sản phẩm
    `slug` VARCHAR(255) NOT NULL UNIQUE, -- Tên định danh trên URL (duy nhất)
    `description` TEXT, -- Thông tin mô tả sản phẩm
    `price` DECIMAL(19, 2) NOT NULL, -- Giá bán của sản phẩm
    `image_url` VARCHAR(255), -- Ảnh đại diện sản phẩm
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE, -- Cho phép bán hay tạm ẩn
    `delivery_mode` VARCHAR(50) NOT NULL DEFAULT 'AUTO', -- Hình thức giao hàng: AUTO (bot tự gửi tài khoản có sẵn) hoặc MANUAL (admin gửi tay)
    `stock_count` INT NOT NULL DEFAULT 0, -- Tổng số lượng tài khoản (Account) đang còn trống (trạng thái AVAILABLE)
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP, -- Ngày tạo sản phẩm
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, -- Ngày cập nhật thông tin sản phẩm
    FOREIGN KEY (`category_id`) REFERENCES `category`(`id`) -- Ràng buộc khóa ngoại với bảng Category
);

-- Bảng thông tin khách hàng từ Telegram
CREATE TABLE `telegram_customer` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính nội bộ hệ thống
    `telegram_id` BIGINT NOT NULL UNIQUE, -- ID user của Telegram (chuỗi số do Telegram cấp)
    `username` VARCHAR(255), -- @username trên Telegram của khách (nếu có)
    `first_name` VARCHAR(255), -- Tên khách trên Telegram
    `last_name` VARCHAR(255), -- Họ khách trên Telegram
    `total_orders` INT NOT NULL DEFAULT 0, -- Thống kê tổng số đơn hàng đã mua
    `total_spent` DECIMAL(19, 2) NOT NULL DEFAULT 0.00, -- Thống kê tổng số tiền đã chi tiêu
    `first_seen` TIMESTAMP DEFAULT CURRENT_TIMESTAMP, -- Thời điểm lần đầu tiên nhắn tin cho Bot
    `last_seen` TIMESTAMP DEFAULT CURRENT_TIMESTAMP -- Thời điểm tương tác gần nhất với Bot
);

-- Bảng Ví tiền điện tử nội bộ của khách hàng
CREATE TABLE `wallet` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính
    `customer_id` BIGINT NOT NULL UNIQUE, -- ID khách hàng (mỗi khách có đúng 1 ví)
    `balance` DECIMAL(19, 2) NOT NULL DEFAULT 0.00, -- Số dư hiện tại trong ví
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE, -- Ví có đang bị khóa hay không
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP, -- Ngày tạo ví
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, -- Ngày số dư ví thay đổi lần cuối
    FOREIGN KEY (`customer_id`) REFERENCES `telegram_customer`(`id`)
);

-- Bảng lưu trữ Đơn Hàng (khi khách mua một hoặc nhiều sản phẩm)
CREATE TABLE `order_table` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính
    `order_code` VARCHAR(100) NOT NULL UNIQUE, -- Mã đơn hàng hiển thị cho khách (Ví dụ: ORD-123456)
    `customer_id` BIGINT NOT NULL, -- ID người mua
    `total_amount` DECIMAL(19, 2) NOT NULL, -- Tổng tiền của đơn hàng
    `status` VARCHAR(50) NOT NULL DEFAULT 'PENDING', -- Trạng thái: PENDING (Đang chờ thanh toán), PAID (Đã thanh toán), COMPLETED (Đã giao hàng), CANCELLED (Đã hủy), REFUNDED (Đã hoàn tiền)
    `delivery_mode` VARCHAR(50) NOT NULL DEFAULT 'AUTO', -- Giao tự động (lấy account có sẵn) hay thủ công
    `payment_method` VARCHAR(50), -- Phương thức khách chọn thanh toán: WALLET (trừ ví), BANK_TRANSFER (chuyển khoản)
    `admin_note` TEXT, -- Ghi chú nội bộ của admin về đơn hàng này
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP, -- Thời gian đặt hàng
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, -- Thời gian cập nhật đơn hàng
    FOREIGN KEY (`customer_id`) REFERENCES `telegram_customer`(`id`)
);

-- Bảng Lịch sử Giao dịch Ví (Biến động số dư)
CREATE TABLE `wallet_transaction` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính
    `wallet_id` BIGINT NOT NULL, -- Ví thực hiện giao dịch
    `type` VARCHAR(50) NOT NULL, -- Loại giao dịch: DEPOSIT (nạp tiền), PURCHASE (mua hàng bị trừ tiền), REFUND (hoàn tiền), ADMIN_ADJUST (Admin tự cộng/trừ)
    `amount` DECIMAL(19, 2) NOT NULL, -- Số tiền biến động (luôn là số dương, cộng trừ dựa vào type)
    `balance_before` DECIMAL(19, 2) NOT NULL, -- Số dư ví TRƯỚC khi giao dịch
    `balance_after` DECIMAL(19, 2) NOT NULL, -- Số dư ví SAU khi giao dịch
    `reference_code` VARCHAR(100), -- Mã tham chiếu (ví dụ: mã giao dịch ngân hàng NAP_123, hoặc mã đơn hàng ORD_456)
    `order_id` BIGINT, -- Giao dịch này thuộc về đơn hàng nào (nếu là PURCHASE/REFUND)
    `description` TEXT, -- Mô tả chi tiết giao dịch hiển thị cho khách
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP, -- Thời gian xảy ra biến động
    FOREIGN KEY (`wallet_id`) REFERENCES `wallet`(`id`),
    FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`)
);

-- Bảng Lịch sử Nhập hàng (Lưu log mỗi khi Admin up file Excel hoặc nhập list tài khoản)
CREATE TABLE `account_import_log` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính
    `product_id` BIGINT NOT NULL, -- Nhập hàng cho sản phẩm nào
    `source` VARCHAR(50) NOT NULL, -- Nhập qua đâu: EXCEL (upload file), hay TEXT (dán text trực tiếp)
    `file_name` VARCHAR(255), -- Tên file Excel (nếu có)
    `total_rows` INT NOT NULL DEFAULT 0, -- Tổng số tài khoản tìm thấy trong lần nhập
    `success_count` INT NOT NULL DEFAULT 0, -- Số lượng nhập thành công
    `error_count` INT NOT NULL DEFAULT 0, -- Số lượng bị lỗi (ví dụ format sai, để trống...)
    `error_details` TEXT, -- Lưu chi tiết lỗi dưới dạng JSON để admin xem lại
    `status` VARCHAR(50) NOT NULL, -- Trạng thái tiến trình nhập: PROCESSING (đang chạy), COMPLETED (hoàn thành), FAILED (lỗi toàn bộ)
    `created_by` BIGINT NOT NULL, -- ID của Admin thực hiện việc nhập hàng
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP, -- Thời gian nhập
    FOREIGN KEY (`product_id`) REFERENCES `product`(`id`),
    FOREIGN KEY (`created_by`) REFERENCES `user`(`id`)
);

-- Bảng Chi tiết Đơn hàng (Lưu thông tin khách mua sản phẩm nào, số lượng bao nhiêu)
CREATE TABLE `order_item` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính
    `order_id` BIGINT NOT NULL, -- Thuộc đơn hàng nào
    `product_id` BIGINT NOT NULL, -- Khách mua sản phẩm nào
    `quantity` INT NOT NULL, -- Mua số lượng bao nhiêu
    `unit_price` DECIMAL(19, 2) NOT NULL, -- Đơn giá của sản phẩm TẠI THỜI ĐIỂM MUA (quan trọng vì giá gốc có thể bị đổi sau này)
    `subtotal` DECIMAL(19, 2) NOT NULL, -- Tổng tiền của dòng này (quantity * unit_price)
    FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`),
    FOREIGN KEY (`product_id`) REFERENCES `product`(`id`)
);

-- Bảng Kho Tài khoản thực tế (Lưu thông tin tk/mk Netflix, Spotify...)
CREATE TABLE `account` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính
    `product_id` BIGINT NOT NULL, -- Tài khoản này thuộc loại sản phẩm nào
    `account_data` TEXT NOT NULL, -- Dữ liệu tài khoản (Thường có dạng user|pass hoặc key)
    `status` VARCHAR(50) NOT NULL DEFAULT 'AVAILABLE', -- Trạng thái: AVAILABLE (Còn trống, sẵn sàng bán), SOLD (Đã bán), RESERVED (Đang bị giữ vì có người đang thanh toán)
    `order_item_id` BIGINT, -- Khi đã bán (SOLD), nó sẽ trỏ tới chi tiết đơn hàng của người mua nó
    `import_source` VARCHAR(50) DEFAULT 'MANUAL', -- Nguồn gốc nhập: MANUAL (nhập tay), EXCEL, TEXT
    `import_log_id` BIGINT, -- ID của lần nhập hàng loạt (để biết lô hàng nào)
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP, -- Thời gian đưa tài khoản vào kho
    `sold_at` TIMESTAMP, -- Thời điểm tài khoản được giao cho khách
    FOREIGN KEY (`product_id`) REFERENCES `product`(`id`),
    FOREIGN KEY (`order_item_id`) REFERENCES `order_item`(`id`),
    FOREIGN KEY (`import_log_id`) REFERENCES `account_import_log`(`id`)
);

-- Bảng Cấu hình Ngân hàng nhận tiền (Để check Webhook tự động)
CREATE TABLE `payment_config` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính
    `bank_name` VARCHAR(100) NOT NULL, -- Tên ngân hàng (VD: Vietcombank, MBBank)
    `account_number` VARCHAR(100) NOT NULL, -- Số tài khoản nhận tiền của Admin
    `account_holder` VARCHAR(255) NOT NULL, -- Tên chủ tài khoản
    `bank_code` VARCHAR(50), -- Mã ngân hàng (phục vụ việc tạo mã QR chuẩn VietQR)
    `is_active` BOOLEAN NOT NULL DEFAULT TRUE, -- Tài khoản này có đang được dùng không
    `is_default` BOOLEAN NOT NULL DEFAULT FALSE, -- Nếu có nhiều tài khoản, tài khoản nào được hiển thị mặc định
    `webhook_provider` VARCHAR(50) DEFAULT 'NONE', -- Đối tác cung cấp API Webhook: NONE (không dùng), SEPAY (dùng SePay), CASSO...
    `webhook_secret` VARCHAR(255), -- Chìa khóa bảo mật để hệ thống xác thực dữ liệu từ Webhook gửi về là thật
    `webhook_api_key` VARCHAR(255), -- API Key (nếu tích hợp cần gọi lên đối tác)
    `provider_bank_acc_id` VARCHAR(100), -- ID tài khoản ngân hàng trên hệ thống của SePay/Casso (nếu có)
    `payment_timeout_minutes` INT NOT NULL DEFAULT 15, -- Thời gian chờ khách chuyển khoản (hết hạn sẽ tự hủy QR/Đơn hàng)
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP, -- Thời gian thêm cấu hình
    `updated_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP -- Cập nhật lần cuối
);

-- Bảng Giao dịch Thanh toán (Theo dõi các mã QR chờ chuyển khoản)
CREATE TABLE `payment` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY, -- Khóa chính
    `order_id` BIGINT NOT NULL, -- Thanh toán cho đơn hàng (hoặc yêu cầu nạp tiền) nào
    `payment_config_id` BIGINT, -- Khách được yêu cầu chuyển vào ngân hàng nào của Admin
    `amount` DECIMAL(19, 2) NOT NULL, -- Số tiền cần thanh toán
    `method` VARCHAR(50) NOT NULL, -- Phương thức: BANK_TRANSFER (chuyển khoản), WALLET (trừ ví)
    `status` VARCHAR(50) NOT NULL DEFAULT 'PENDING', -- Trạng thái: PENDING (chờ chuyển khoản), CONFIRMED (webhook báo đã nhận), FAILED (lỗi), EXPIRED (quá hạn 15 phút)
    `transaction_ref` VARCHAR(255), -- Cú pháp chuyển khoản yêu cầu khách nhập (Ví dụ: NAP 1234)
    `bank_code` VARCHAR(50), -- Lịch sử lưu lại mã ngân hàng lúc đó
    `qr_data` TEXT, -- Dữ liệu VietQR text tĩnh sinh ra (giúp khách quét mã)
    `expired_at` TIMESTAMP, -- Hạn chót phải chuyển khoản (ví dụ 15 phút sau khi tạo)
    `confirmed_at` TIMESTAMP, -- Thời điểm webhook báo tiền đã vào tài khoản admin thành công
    `created_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP, -- Thời điểm tạo yêu cầu thanh toán
    FOREIGN KEY (`order_id`) REFERENCES `order_table`(`id`),
    FOREIGN KEY (`payment_config_id`) REFERENCES `payment_config`(`id`)
);

CREATE TABLE `app_notifications` (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(255) NULL,
    message TEXT NULL,
    type VARCHAR(255) NULL,
    reference_id VARCHAR(255) NULL,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME NULL
);

-- Thêm tài khoản admin mặc định với password là 'admin' (đã hash bcrypt)
INSERT INTO `user` (`username`, `password`, `full_name`, `role`, `is_active`) 
VALUES ('admin', '$2a$10$xn3LI/AjqicFYZFruSwve.681477XaVNaUQbr1gioaWPn4t1KsnmG', 'System Admin', 'ADMIN', TRUE);
