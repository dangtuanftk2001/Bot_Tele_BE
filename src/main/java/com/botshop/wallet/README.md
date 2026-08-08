# 💳 Module Wallet (Hệ thống Ví Điện tử)

Module này chịu trách nhiệm quản lý số dư của khách hàng, cho phép họ nạp tiền trước vào Bot để thanh toán đơn hàng một cách nhanh chóng mà không cần chờ đợi.

## 🚀 Tính năng chính

- **Quản lý Ví (Wallet)**: Mỗi người dùng Telegram có 1 Ví duy nhất.
- **Nạp tiền (Deposit)**: Khi người dùng bấm `Nạp tiền`, Bot sinh ra một mã giao dịch duy nhất dạng `NAP_ABC123` và yêu cầu người dùng chuyển khoản với nội dung này.
- **Thanh toán bằng Ví (Purchase)**: Người dùng có thể dùng số dư Ví để thanh toán trực tiếp cho đơn hàng. Nếu đủ tiền, đơn hàng được xử lý ngay lập tức (gọi `OrderService.confirmPayment()`) và tự động giao hàng.
- **Lịch sử giao dịch (WalletTransaction)**: Mọi biến động số dư (Nạp, Mua, Trừ tiền) đều được lưu trữ minh bạch.

## 📂 Cấu trúc

- `Wallet`, `WalletTransaction`: Các Entity liên quan đến Ví.
- `WalletService`: Xử lý logic nạp, trừ tiền và tra cứu số dư.
- Các hàm giao tiếp Telegram trong `BotShopTelegramBot` (`/wallet`, `PAY_WALLET`, `WALLET_DEPOSIT`).

## 🔄 Luồng hoạt động (Workflow)

### Luồng nạp tiền:
1. Gõ `/wallet` -> Bấm `[💵 Nạp tiền vào ví]`.
2. Bot yêu cầu nhập số tiền muốn nạp.
3. Người dùng nhập số tiền (VD: `50000`).
4. Bot sinh mã `NAP_XYZ`, cấp thông tin tài khoản ngân hàng nhận tiền.
5. *(Phase sau: Webhook lắng nghe biến động số dư, tự động bắt chuỗi `NAP_XYZ` và gọi `WalletService.deposit()`).*

### Luồng thanh toán:
1. Bấm `[🛒 Mua ngay]` -> Chọn `[💳 Thanh toán qua Ví Bot]`.
2. `BotShopTelegramBot` gọi `walletService.purchase()`.
3. Nếu đủ tiền: Trừ Ví -> Đổi trạng thái đơn hàng -> Tự động trả hàng (Auto Delivery).
4. Nếu thiếu tiền: Báo lỗi.
