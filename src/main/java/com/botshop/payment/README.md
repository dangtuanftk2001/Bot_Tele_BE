# 🔗 Module Payment & Webhook (Tự động Đối soát)

Đây là "trái tim" của sự tự động hóa trong dự án BotShop. Thay vì Admin phải liên tục check app ngân hàng và bấm xác nhận đơn hàng bằng tay, chúng ta tích hợp Webhook để nhận thông báo tức thời mỗi khi có tiền vào tài khoản.

## 🚀 Tính năng chính

- **Webhook Controller**: Một điểm neo (endpoint) `POST /api/webhook/sepay` mở công khai ra Internet để cổng thanh toán (ví dụ: SePay) bắn dữ liệu vào mỗi khi có giao dịch.
- **Xác thực Bảo mật**: Endpoint này có kiểm tra chuỗi `Apikey` trong Header `Authorization` để đảm bảo dữ liệu thật sự đến từ SePay, tránh bị giả mạo (Fake Request) dẫn đến cộng khống tiền.
- **Auto-Match (Khớp lệnh tự động)**:
  - Nếu nội dung chuyển khoản chứa `NAP_` (Ví dụ: `NAP_1A2B3C4D`), hệ thống sẽ tìm giao dịch nạp tiền, cộng số dư vào Ví (Wallet) cho khách, và báo tin nhắn Telegram.
  - Nếu nội dung chứa `ORD_` (Ví dụ: `ORD_XYZ123`), hệ thống tự động đánh dấu đơn hàng là đã thanh toán (`PAID`) và kích hoạt **Auto Delivery** gửi account thẳng qua Telegram.

## 📂 Cấu trúc

- `PaymentService`: Logic xử lý nghiệp vụ đối soát. Tìm kiếm mã trong `content` và gọi `WalletService` hoặc `OrderService`.
- `WebhookController`: REST API hứng request webhook.
- `SepayWebhookRequest`: DTO map chuẩn form JSON của SePay.

## ⚙️ Hướng dẫn Cấu hình SePay

SePay (sepay.vn) cung cấp giải pháp nhận biến động số dư qua SMS/App ngân hàng rồi bắn Webhook về server của ta.

1. Đăng ký tài khoản SePay và kết nối ngân hàng của bạn.
2. Vào phần **Webhook**, thêm URL: `https://<domain-cua-ban>/api/webhook/sepay`.
3. Tạo **API Key** bên SePay và lưu lại.
4. Trở lại database của BotShop, tìm bảng `payment_config`, nhập cấu hình:
   - `webhook_provider` = `SEPAY`
   - `webhook_api_key` = *(API Key vừa tạo)*
   - `bank_name`, `account_number`, `account_holder` = *(Thông tin hiển thị cho khách)*
5. Vậy là xong! Mọi giao dịch từ nay sẽ tự động 100%.
