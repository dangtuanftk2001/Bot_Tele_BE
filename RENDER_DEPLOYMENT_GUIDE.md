# Deploy backend BotShop lên Render

Tài liệu này hướng dẫn cách deploy Backend BotShop lên Render với kiến trúc **Dynamic Bot Config** (Cấu hình Bot lưu trong Database).

## 1. Tạo Web Service

1. Push code đã merge lên nhánh `master`.
2. Trên Render, tạo **Web Service** từ repository backend.
3. Chọn runtime **Docker**.
4. Cấu hình:
   - Branch: `master`
   - Root Directory: để trống
   - Dockerfile Path: `Dockerfile`
   - Health Check Path: `/actuator/health`
5. Khuyên dùng region Singapore để tối ưu độ trễ với TiDB `ap-southeast-1`.

*(Render sẽ tự cấp phát biến môi trường `PORT`, không cần cấu hình thủ công)*

## 2. Biến môi trường bắt buộc (Environment Variables)

Hệ thống mới **KHÔNG CẦN** cấu hình `BOT_TOKEN`, `BOT_USERNAME`, `ADMIN_CHAT_ID` hay `WEBHOOK_URL` trên Render. Tất cả sẽ được thiết lập thông qua Web Admin sau khi deploy.

Trên Render, bạn chỉ cần nhập các biến cốt lõi sau:

| Tên biến | Bắt buộc | Giá trị / Gợi ý |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | Có | Nhập: `prod` |
| `SPRING_DATASOURCE_URL` | Có | Chuỗi kết nối JDBC TiDB/MySQL |
| `SPRING_DATASOURCE_USERNAME` | Có | Tài khoản đăng nhập database |
| `SPRING_DATASOURCE_PASSWORD` | Có | Mật khẩu database |
| `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` | Nên | `3` (Tối ưu cho gói Free/Hobby) |
| `SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE` | Nên | `1` |
| `ENCRYPTION_KEY` | Có | Chuỗi Base64 của đúng 32 bytes (AES-256) |
| `JWT_SECRET` | Có | Chuỗi Base64 của tối thiểu 64 bytes (HS512) |
| `JWT_EXPIRATION_MS` | Có | Thời gian sống của JWT (Mặc định: `86400000` = 24 giờ) |
| `WEBHOOK_ENABLED` | Tùy chọn | Đặt `true` nếu dùng Webhook, để trống hoặc `false` nếu dùng Long Polling |
| `APP_BASE_URL` | Tùy chọn | `https://<render-backend-app>.onrender.com` (Dùng khi bật Webhook) |
| `TELEGRAM_WEBHOOK_URL` | Tùy chọn | `https://<render-backend-app>.onrender.com/api/v1/telegram/webhook` |
| `SPRING_JPA_HIBERNATE_DDL_AUTO` | Có | Đặt `none`; schema do Flyway quản lý |
| `SPRING_FLYWAY_ENABLED` | Có | Đặt `true` |
| `CORS_ALLOWED_ORIGINS` | Nên | Domain FE admin, ví dụ `https://admin.example.com` (nhiều domain cách nhau dấu phẩy). Bỏ trống = cho phép mọi origin |
| `SPRINGDOC_ENABLED` | Nên | Đặt `false` ở production để tắt Swagger/OpenAPI |

> **Bắt buộc với TiDB:** chạy `SHOW VARIABLES LIKE 'tidb_txn_mode';` phải ra `pessimistic`. Checkout dùng `READ COMMITTED` để chống vượt giới hạn voucher/đơn chờ khi nhiều request đồng thời; ở chế độ `optimistic` TiDB lặng lẽ bỏ qua mức cô lập này. Với MySQL: `SELECT @@binlog_format;` phải là `ROW`.

### Cách tạo `ENCRYPTION_KEY` và `JWT_SECRET` an toàn:
Sử dụng **PowerShell** trên máy tính của bạn chạy các lệnh sau để tạo key chuẩn (Copy output dán vào Render):

**Tạo ENCRYPTION_KEY (32 bytes):**
```powershell
$bytes = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
[Convert]::ToBase64String($bytes)
```

**Tạo JWT_SECRET (64 bytes):**
```powershell
$bytes = New-Object byte[] 64
[System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
[Convert]::ToBase64String($bytes)
```

## 3. Các biến tùy chọn (Tài khoản Admin)

Nếu database hoàn toàn mới và chưa có tài khoản đăng nhập Web Admin, bạn cần cấu hình thêm để khởi tạo tài khoản ban đầu:

| Tên biến | Giá trị |
| --- | --- |
| `SEED_ADMIN_ENABLED` | `true` |
| `SEED_ADMIN_USERNAME` | `admin` (hoặc tên tùy ý) |
| `SEED_ADMIN_PASSWORD` | Mật khẩu mạnh để đăng nhập |

*(Lưu ý: Sau khi đăng nhập thành công vào Web Admin, hãy vào Render đổi `SEED_ADMIN_ENABLED` thành `false`)*

## 4. Thiết lập Telegram Bot & Webhook (Sau khi Deploy)

Sau khi deploy thành công (Health Check báo HTTP 200), bạn thực hiện kết nối Bot như sau:

1. Đăng nhập vào trang Web Admin.
2. Vào mục **Cấu hình Bot (Bot Configuration)**.
3. Nhập Token lấy từ BotFather.
4. Chọn chế độ hoạt động: **Webhook**.
5. Cập nhật **Admin Chat ID** để nhận thông báo.
6. Hệ thống sẽ tự động gọi API Telegram để đăng ký Webhook URL (mặc định là `https://<render-domain>/api/v1/telegram/webhook`) và khởi động Bot tức thì.

*Lợi ích:* Bạn có thể thay đổi Bot, đổi Token hoặc Ngắt kết nối bất cứ lúc nào qua giao diện mà **không cần phải Redeploy** ứng dụng!

## 5. Cấu hình SePay Webhook

Cấu hình SePay độc lập hoàn toàn với Telegram.
- URL Webhook để cấu hình trên SePay: `https://<render-domain>/api/webhook/sepay`
- API Key để bảo mật được lưu trong database (Bảng `payment_config`). SePay cần gửi Header `Authorization: Apikey <webhook_api_key>` mỗi khi gọi webhook.

## 6. Bảo mật & Lưu ý

- **Tuyệt đối KHÔNG LƯU** `ENCRYPTION_KEY`, `JWT_SECRET`, hay thông tin kết nối Database vào Git/Source Code.
- Nếu token hay password bị lộ, phải đổi ngay lập tức. Cập nhật lại trên giao diện Admin hoặc Render tùy vào loại mật khẩu.
- Khi đổi `ENCRYPTION_KEY`, toàn bộ các Token Bot mã hóa cũ trong Database sẽ không thể giải mã. Hãy cẩn trọng khi đổi biến này!
