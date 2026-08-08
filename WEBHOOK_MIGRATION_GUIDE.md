# 🔄 Hướng Dẫn Chuyển Đổi Sang Webhook (Production)

Mặc định, dự án đang chạy ở chế độ **Long Polling** (Bot chủ động hỏi Telegram 5 giây/lần xem có tin nhắn mới không). Chế độ này cực kỳ tiện lợi cho quá trình phát triển (Local Development) vì bạn không cần Public IP hay Domain.

Tuy nhiên, khi bạn đã triển khai lên **VPS thực tế**, bạn NÊN chuyển sang **Webhook**. 
Với Webhook, Telegram sẽ chủ động bắn thông báo (HTTP POST) vào Server của bạn ngay khi có người dùng nhắn tin, giúp:
- **Phản hồi tức thời** (Không bị trễ 5s).
- **Tiết kiệm tài nguyên Server** (Không cần mở kết nối liên tục).

---

## 🛠️ Các Bước Chuyển Đổi (Mất ~10 phút)

### Bước 1: Chuẩn bị Domain và SSL (Bắt buộc)
Telegram yêu cầu endpoint Webhook **BẮT BUỘC** phải chạy trên `HTTPS` (SSL hợp lệ). 
Bạn cần cấu hình Nginx/Apache trên VPS trỏ Domain về Port `8080` của Spring Boot và cài Let's Encrypt SSL.

### Bước 2: Cập nhật thư viện Telegram
Mở `pom.xml`, kiểm tra xem thư viện đang dùng có hỗ trợ Webhook chưa. (Spring Boot Starter mặc định đã hỗ trợ).

### Bước 3: Thay thế Code Bot
1. Xóa file `BotInitializer.java` (Vì Webhook Spring Boot tự động khởi tạo).
2. Mở file `src/main/java/com/botshop/bot/BotShopTelegramWebhookBot.java.bak`, đổi tên bỏ đuôi `.bak`.
3. Sửa file `BotShopTelegramBot.java` cũ (Hoặc copy toàn bộ ruột của nó sang WebhookBot).
   - Đổi `extends TelegramLongPollingBot` thành `extends TelegramWebhookBot`.
   - Cập nhật hàm `onUpdateReceived(Update update)` thành `onWebhookUpdateReceived(Update update)`. Hàm này trả về `BotApiMethod<?>` (Bạn có thể `return null` nếu vẫn muốn gọi `execute()` như cũ).
   - Thêm hàm `getBotPath()` trả về URL Path của bạn (thường dùng chính `botToken` làm path để bảo mật).

### Bước 4: Khai báo Webhook URL
Mở `application-prod.yml`, cấu hình URL mà Telegram sẽ gọi đến:
```yaml
telegram:
  bot:
    username: ...
    token: ...
    webhook-url: "https://api.shopcuatui.com"
```
*(Lưu ý: Domain phải có SSL)*

### Bước 5: Cấu hình Controller cho Webhook (Tùy chọn)
Thư viện `telegrambots-spring-boot-starter` thường tự động tạo Endpoint POST tại URL Path. Nếu cần thiết lập thủ công, bạn cần gọi API của Telegram để setWebhook:
`https://api.telegram.org/bot<TOKEN>/setWebhook?url=https://api.shopcuatui.com/<TOKEN>`

---

**Sau khi hoàn thành 5 bước trên, bạn Restart Server là Bot sẽ chạy vèo vèo qua Webhook!**
