# Deploy backend BotShop lên Render

Tài liệu này áp dụng cho Dockerfile và source code hiện tại của dự án.

## 1. Tạo Web Service

1. Push code đã merge lên nhánh `master`.
2. Trên Render, tạo **Web Service** từ repository backend.
3. Chọn runtime **Docker**.
4. Cấu hình:
   - Branch: `master`
   - Root Directory: để trống
   - Dockerfile Path: `Dockerfile`
   - Health Check Path: `/actuator/health`
5. Nếu có thể, chọn region Singapore để gần TiDB `ap-southeast-1`.

Render tự cấp biến `PORT`; không tạo biến `PORT` thủ công.

## 2. Biến môi trường cần thiết

Không đưa giá trị thật của token, password hoặc secret vào Git.

| Tên biến | Bắt buộc | Giá trị/gợi ý |
| --- | --- | --- |
| `BOT_TOKEN` | Có | Token mới lấy từ BotFather |
| `BOT_USERNAME` | Có | Username bot, không cần ký tự `@` |
| `ADMIN_CHAT_ID` | Nên có | Telegram chat ID của admin |
| `JWT_SECRET` | Có | Chuỗi Base64 ngẫu nhiên, tối thiểu 64 byte trước khi encode |
| `JWT_EXPIRATION_MS` | Không | Mặc định `86400000` (24 giờ) |
| `SPRING_DATASOURCE_URL` | Có | JDBC URL đầy đủ của TiDB/MySQL, gồm tùy chọn SSL theo nhà cung cấp |
| `SPRING_DATASOURCE_USERNAME` | Có | Tài khoản database |
| `SPRING_DATASOURCE_PASSWORD` | Có | Mật khẩu database |
| `SPRING_JPA_HIBERNATE_DDL_AUTO` | Nên có | Đặt `none`; schema do Flyway quản lý |
| `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` | Không | Khuyên dùng `3` trên Render instance nhỏ |
| `SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE` | Không | Khuyên dùng `1` |
| `WEBHOOK_ENABLED` | Có trên production | Đặt `true` để dùng Telegram webhook |
| `TELEGRAM_WEBHOOK_URL` | Có khi bật webhook | URL đầy đủ, ví dụ `https://bot-tele-be.onrender.com/api/webhook/telegram` |

Tạo `JWT_SECRET` bằng PowerShell:

```powershell
$bytes = New-Object byte[] 64
[System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
[Convert]::ToBase64String($bytes)
```

## 3. Biến tùy chọn

Các biến seed chỉ dùng khi cần tạo tài khoản admin ban đầu:

| Tên biến | Cách dùng |
| --- | --- |
| `SEED_ADMIN_ENABLED` | Mặc định `false`; chỉ đặt `true` trong lần seed cần thiết |
| `SEED_ADMIN_USERNAME` | Username admin muốn tạo |
| `SEED_ADMIN_PASSWORD` | Password mạnh; không dùng `admin` |

Sau khi seed thành công, đặt `SEED_ADMIN_ENABLED=false` hoặc xóa cả ba biến rồi deploy lại.

`CONTACT_PHONE` và `CONTACT_TELEGRAM` hiện chưa được source code đọc. Có thể giữ trên Render để chuẩn bị cho tính năng liên hệ sau này; chúng không ảnh hưởng hiệu năng, database hoặc webhook.

## 4. Các biến có thể bỏ

Source và Spring Boot hiện tại không cần khai báo riêng:

```text
SPRING_DATASOURCE_DRIVER_CLASS_NAME
SPRING_FLYWAY_ENABLED
SPRING_FLYWAY_BASELINE_ON_MIGRATE
SPRING_PROFILES_ACTIVE
```

- MySQL driver được tự phát hiện.
- Flyway tự bật vì dependency đã có trong `pom.xml`.
- Cấu hình chung đã dùng trực tiếp trong `application.yml`.

## 5. Telegram webhook

Với:

```text
WEBHOOK_ENABLED=true
TELEGRAM_WEBHOOK_URL=https://<render-domain>/api/webhook/telegram
```

ứng dụng sẽ đăng ký webhook với Telegram sau khi Spring khởi động. Kiểm tra trạng thái:

```text
https://api.telegram.org/bot<BOT_TOKEN>/getWebhookInfo
```

Không chia sẻ URL trên vì nó chứa bot token. Nếu đổi domain hoặc bot token, cập nhật biến Render rồi deploy lại.

## 6. SePay webhook

Webhook SePay độc lập với `WEBHOOK_ENABLED`; biến này chỉ điều khiển Telegram.

Đặt URL trong SePay:

```text
https://<render-domain>/api/webhook/sepay
```

SePay API key không lấy từ biến môi trường. Source đọc cấu hình mặc định trong bảng `payment_config`:

```text
webhook_provider = SEPAY
webhook_api_key = <API key cấu hình trên SePay>
is_active = 1
is_default = 1
```

Request hợp lệ phải gửi header:

```text
Authorization: Apikey <webhook_api_key>
```

Xóa các biến môi trường dư không làm mất cấu hình SePay, miễn là kết nối database và bản ghi `payment_config` còn hoạt động.

## 7. Database và Flyway

- Không xóa ba biến `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`.
- Giữ `SPRING_JPA_HIBERNATE_DDL_AUTO=none` để tránh Hibernate quét/validate schema TiDB lần nữa khi startup.
- Flyway chạy migration trong `src/main/resources/db/migration` khi ứng dụng khởi động.
- Không chọn **Clear build cache** cho mọi deployment; chỉ dùng khi cache Docker thực sự có vấn đề.

## 8. Deploy và kiểm tra

1. Chọn **Manual Deploy > Deploy latest commit**.
2. Kiểm tra log có `Tomcat started on port ...`.
3. Mở `https://<render-domain>/actuator/health`; kết quả mong đợi là HTTP 200.
4. Kiểm tra Telegram bằng `getWebhookInfo`.
5. Gửi một webhook thử từ SePay hoặc môi trường thử nghiệm và kiểm tra lịch sử giao dịch.

Nếu Render báo `No open ports detected`, kiểm tra commit đang deploy, biến database, region và tài nguyên instance trước khi xóa cache.

## 9. Bảo mật

- Nếu token/password xuất hiện trong ảnh, log hoặc commit, coi như đã bị lộ và đổi ngay.
- Không lưu `BOT_TOKEN`, `JWT_SECRET`, database password hoặc SePay API key trong repository.
- Khi đổi `BOT_TOKEN`, deploy lại để ứng dụng đăng ký Telegram webhook bằng token mới.
- Khi đổi mật khẩu database, cập nhật Render trước khi restart service.

