# 🛒 BotShop Telegram (Backend)

> Hướng dẫn production mới nhất: [Deploy lên Render](RENDER_DEPLOYMENT_GUIDE.md)

Dự án này là backend cho một cửa hàng tự động trên Telegram (Telegram Shop Bot). Nó cho phép người dùng xem sản phẩm, mua hàng, tự động nhận tài khoản/key, và hỗ trợ nạp tiền vào ví điện tử thông qua tích hợp Webhook với ngân hàng.

## 🏗 Kiến trúc & Công nghệ

- **Framework**: Spring Boot 3.2.4 (Java 17)
- **Database**: MySQL 8.0 + Flyway (Migration)
- **Telegram Bot**: `telegrambots-spring-boot-starter` (Chạy ở chế độ Long Polling)
- **Tự động đối soát**: Tích hợp chuẩn Webhook của **SePay** để nhận biến động số dư.

### Cấu trúc Package chính (`com.botshop.*`)
- `account`: Quản lý kho hàng số (Tài khoản/Key).
- `bot`: Xử lý giao tiếp trực tiếp với Telegram API (Menu, Callback, Command).
- `category` / `product`: Quản lý danh mục và sản phẩm.
- `customer`: Quản lý thông tin user trên Telegram.
- `order`: Xử lý luồng đặt hàng và **Giao hàng tự động (Auto Delivery)**.
- `payment`: Cấu hình ngân hàng & API Webhook (Auto-match thanh toán).
- `wallet`: Hệ thống ví điện tử cho phép nạp và thanh toán bằng ví.

## 🚀 Hướng dẫn Cài đặt & Chạy (Local)

1. Clone dự án về máy.
2. Tạo database MySQL tên là `botshop`.
3. Sửa file `src/main/resources/application-dev.yml`:
   - Điền user/pass MySQL của bạn.
   - Điền `telegram.bot.token` (lấy từ BotFather).
   - Điền `telegram.bot.username`.
   - Điền `telegram.bot.admin-chat-id` (Chat ID của bạn để nhận thông báo có đơn).
4. Chạy project: `mvn spring-boot:run`. Flyway sẽ tự động tạo bảng.

## 🐳 Hướng dẫn Triển khai (Docker / VPS)

Để đưa dự án lên server chạy thực tế, bạn chỉ cần dùng Docker:

1. Build file jar trước:
```bash
mvn clean package -DskipTests
```

2. Tạo một file `.env` cùng thư mục với `docker-compose.yml` để chứa biến môi trường. Lưu ý: **KHÔNG** đẩy file này lên Git vì nó chứa toàn bộ mật khẩu hệ thống!
```env
# Database
DB_PASSWORD=your_db_password_here

# Bảo mật (Chữ ký điện tử)
JWT_SECRET=your_super_secret_jwt_key_at_least_64_characters_long_here

# Telegram Bot
BOT_TOKEN=your_telegram_bot_token_here
BOT_USERNAME=your_bot_username
ADMIN_CHAT_ID=your_admin_chat_id
WEBHOOK_ENABLED=false
```

3. Chạy Docker Compose:
```bash
docker-compose up -d
```

Hệ thống sẽ tự động khởi tạo MySQL và chạy Backend Spring Boot.

## ☁️ Cấu hình Biến Môi Trường (Render / VPS)

Khi bạn triển khai hệ thống lên các nền tảng Cloud (như Render) hoặc VPS mà không dùng `application-dev.yml`, bạn CẦN cấu hình các biến môi trường (Environment Variables) sau. Nếu dùng Render, hãy vào mục **Environment** -> **Add Environment Variable** và thêm danh sách sau:

| Tên biến (Key) | Giải thích / Mẫu (Value) |
| :--- | :--- |
| `SPRING_PROFILES_ACTIVE` | Bắt buộc nhập `prod` để chạy môi trường Production. |
| `DB_HOST` | URL Host của Database MySQL (VD: `c.aivencloud.com`). *Lưu ý: Render không có MySQL miễn phí, khuyên dùng Aiven.io.* |
| `DB_NAME` | Tên của Database (VD: `defaultdb`). |
| `DB_USERNAME` | Tên đăng nhập Database (VD: `avnadmin`). |
| `DB_PASSWORD` | Mật khẩu Database của bạn. |
| `JWT_SECRET` | Chuỗi bí mật mã hóa token web admin (Nên nhập dài và phức tạp). |
| `BOT_USERNAME` | Tên Bot Telegram của bạn (Bỏ chữ @ ở đầu). |
| `BOT_TOKEN` | Mã Token lấy từ BotFather (VD: `1234:ABCDEF...`). |
| `ADMIN_CHAT_ID` | ID Telegram của bạn để nhận thông báo. |

## 🔗 Cấu hình Webhook SePay (Tự động cộng tiền)

1. Đảm bảo API của bạn đã được public ra Internet (Ví dụ: `https://api.shopcuatui.com`).
2. Vào **SePay**, cấu hình Webhook URL trỏ về: `https://api.shopcuatui.com/api/webhook/sepay`.
3. Bật tính năng truyền API Key trong Header của SePay (lưu chuỗi API Key này lại).
4. Gọi API hoặc chèn tay vào Database `botshop` bảng `payment_config`:
   - `webhook_provider` = `SEPAY`
   - `webhook_api_key` = *(API Key lấy ở bước 3)*
   - `is_active` = `1`, `is_default` = `1`.
5. Từ giờ, mọi giao dịch chứa `NAP_xxx` hoặc `ORD_xxx` sẽ được hệ thống xử lý tự động trong tích tắc!

## 🤖 Hướng dẫn bật chế độ Telegram Webhook (Production)

Mặc định ở Local, Bot chạy bằng cơ chế **Long Polling**. Khi đưa lên Server thật (Production), bạn có thể bật cơ chế **Webhook** để tăng tốc độ phản hồi và giảm tải server. Cực kỳ đơn giản:

1. Trong file `application.yml` (hoặc Environment Variables trên Render/VPS), cấu hình đủ 3 biến sau:
   ```yml
   WEBHOOK_ENABLED=true
   TELEGRAM_WEBHOOK_URL=https://<TEN_MIEN_CUA_BAN>/api/webhook/telegram
   TELEGRAM_WEBHOOK_SECRET=<CHUOI_NGAU_NHIEN_RIENG_CHO_WEBHOOK>
   ```
   `TELEGRAM_WEBHOOK_SECRET` là bắt buộc khi bật Webhook; không dùng chung với JWT secret và không công khai giá trị thật.
2. Đặt `BOT_USERNAME` không có ký tự `@` ở đầu, ví dụ `manhpt_shop_bot`.
3. **Khởi động lại Server:** Hệ thống sẽ **tự động** gọi API Telegram để thiết lập lại Webhook cùng secret token.
4. Ở Local, đặt `WEBHOOK_ENABLED=false` để tiếp tục dùng Polling; khi đó không cần cấu hình URL hoặc webhook secret.
5. Trước khi mở bán sản phẩm AUTO, xác nhận migration đã tạo bảng giao hàng:
   ```sql
   SHOW TABLES LIKE 'delivery_outbox';
   ```

## 📜 Danh sách các API (RESTful)

> [!TIP]
> **Tài liệu API Tự động (Swagger UI):**
> Hệ thống đã tích hợp sẵn Swagger/OpenAPI. Bạn chỉ cần chạy Backend và truy cập vào đường dẫn:
> 👉 **[http://localhost:8080/swagger-ui/index.html](http://localhost:8080/swagger-ui/index.html)**
> Tại đây, toàn bộ các API dưới đây sẽ tự động hiển thị trực quan, cho phép bạn test (gửi request) trực tiếp trên trình duyệt cực kỳ tiện lợi!

Dưới đây là tổng hợp toàn bộ các endpoint của hệ thống Backend:

### 1. Xác thực & Phân quyền (Auth) - `/api/v1/auth`
- `POST /login` : Đăng nhập lấy JWT Token.
- `POST /register` : Đăng ký tài khoản (Mặc định role `STAFF`).

### 2. Quản lý Sản phẩm - `/api/v1/products`
- `GET /` : Lấy danh sách toàn bộ sản phẩm.
- `GET /{id}` : Lấy thông tin 1 sản phẩm.
- `POST /` : Thêm sản phẩm mới *(Yêu cầu quyền ADMIN)*.
- `PUT /{id}` : Sửa sản phẩm *(Yêu cầu quyền ADMIN)*.
- `DELETE /{id}` : Xóa sản phẩm *(Yêu cầu quyền ADMIN)*.

### 3. Quản lý Danh mục - `/api/v1/categories`
- `GET /` : Lấy danh sách danh mục.
- `GET /{id}` : Lấy chi tiết danh mục.
- `POST /` : Thêm danh mục mới *(Yêu cầu quyền ADMIN)*.
- `PUT /{id}` : Sửa danh mục *(Yêu cầu quyền ADMIN)*.
- `DELETE /{id}` : Xóa danh mục *(Yêu cầu quyền ADMIN)*.

### 4. Quản lý Kho tài khoản - `/api/v1/accounts` *(Yêu cầu quyền ADMIN)*
- `GET /` : Xem danh sách các tài khoản/key đã nhập.
- `POST /` : Thêm 1 tài khoản đơn lẻ.
- `POST /bulk` : Thêm nhiều tài khoản cùng lúc dạng Text.
- `POST /import/excel` : Nhập hàng loạt tài khoản từ file Excel.
- `DELETE /{id}` : Xóa tài khoản.

### 5. Quản lý Đơn hàng - `/api/v1/admin/orders` *(Yêu cầu quyền ADMIN)*
- `GET /` : Lấy danh sách toàn bộ đơn hàng.
- `PUT /{orderCode}/confirm` : Xác nhận thủ công đã thanh toán cho 1 đơn hàng (Dùng khi Webhook lỗi hoặc khách CK sai cú pháp).

### 6. Cấu hình Thanh toán - `/api/v1/admin/payment-configs` *(Yêu cầu quyền ADMIN)*
- `GET /` : Lấy thông tin cấu hình tài khoản ngân hàng hiện tại.
- `POST /` : Lưu / Cập nhật cấu hình tài khoản ngân hàng nhận tiền.

### 7. Thống kê Dashboard - `/api/v1/admin/dashboard` *(Yêu cầu quyền ADMIN)*
- `GET /stats` : Lấy thông số tổng quan (Doanh thu hôm nay, tổng doanh thu, số đơn chờ, biểu đồ 7 ngày...).

### 8. Lịch sử Nạp ví - `/api/v1/admin/wallets` *(Yêu cầu quyền ADMIN)*
- `GET /` : Lấy danh sách lịch sử nạp tiền vào ví của tất cả khách hàng.

### 9. Webhook tự động nhận tiền - `/api/webhook`
- `POST /sepay` : Endpoint mở cho SePay gọi vào mỗi khi có biến động số dư. (Dùng API Key header để xác thực).
