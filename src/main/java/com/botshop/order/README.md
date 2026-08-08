# 📦 Module Order (Quản lý & Giao Hàng)

Module này chịu trách nhiệm xử lý toàn bộ nghiệp vụ liên quan đến đơn hàng, từ lúc khách đặt mua, thanh toán cho đến giao hàng tự động.

## 🚀 Tính năng chính

- **Xử lý Đặt Hàng**: Tạo `OrderTable` và `OrderItem`.
- **Giao Hàng Tự Động (Auto Delivery)**: Ngay khi đơn hàng chuyển sang trạng thái `PAID`, hệ thống sẽ tự động quét bảng `Account`, lấy những tài khoản còn `AVAILABLE`, gán cho đơn hàng (`SOLD`) và gửi thẳng tin nhắn tài khoản cho khách hàng qua Telegram.
- **Xác nhận thủ công (Admin)**: Khi khách chuyển khoản ngân hàng, Admin sẽ nhận được thông báo về Telegram cá nhân. Admin có thể bấm nút `[Xác nhận đơn]` trên Telegram để kích hoạt Auto Delivery ngay lập tức mà không cần vào web.

## 📂 Cấu trúc

- `OrderTable`, `OrderItem`: Các Entity lưu thông tin đơn hàng.
- `OrderService`: Service lõi. Chứa hàm `confirmPayment()` và `deliverOrder()`.
- `OrderRepository`, `OrderItemRepository`: Database access.

## ⚙️ Cấu hình liên quan

Để tính năng gửi thông báo cho Admin hoạt động, bạn cần cấu hình Telegram ChatId của Admin trong file `application.yml` hoặc biến môi trường:

```yaml
telegram:
  bot:
    admin-chat-id: 123456789 # Thay bằng Chat ID của bạn
```
*(Bạn có thể lấy Chat ID bằng cách chat với con bot @userinfobot trên Telegram).*

## 🔄 Luồng hoạt động (Workflow)

1. **Khách hàng** bấm Mua -> Tạo `OrderTable(status = PENDING)`.
2. **Khách hàng** chuyển khoản.
3. Bot gửi thông báo **"CÓ ĐƠN HÀNG MỚI"** tới Telegram của **Admin**.
4. **Admin** kiểm tra app ngân hàng thấy tiền vào -> Bấm **[Xác nhận đơn]**.
5. Gọi `orderService.confirmPayment()`.
6. Order chuyển sang `PAID`.
7. Kích hoạt `deliverOrder()` -> Trích xuất tài khoản (Account) -> Gửi cho khách -> Order chuyển sang `COMPLETED`.
