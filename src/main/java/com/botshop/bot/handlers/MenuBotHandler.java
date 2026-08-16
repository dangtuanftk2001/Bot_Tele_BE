package com.botshop.bot.handlers;

import java.util.ArrayList;
import java.util.List;

import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;
import org.telegram.telegrambots.meta.bots.AbsSender;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BroadcastService;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;

@Component
public class MenuBotHandler {

    private final BotConfig botConfig;
    private final BotMessageSender messageSender;
    private final ApplicationContext applicationContext;
    private final UserRepository userRepository;
    private final PaymentConfigRepository paymentConfigRepository;

    public MenuBotHandler(BotConfig botConfig, BotMessageSender messageSender, ApplicationContext applicationContext, UserRepository userRepository, PaymentConfigRepository paymentConfigRepository) {
        this.botConfig = botConfig;
        this.messageSender = messageSender;
        this.applicationContext = applicationContext;
        this.userRepository = userRepository;
        this.paymentConfigRepository = paymentConfigRepository;
    }

    public void sendWelcomeWithKeyboard(AbsSender sender, long chatId, String firstName) {
        String welcomeText = "🛒 *Xin chào " + firstName + "! Chào mừng đến với BotShop!*\n\n"
                + "Cửa hàng số tự động — mua hàng nhanh, nhận hàng ngay.\n\n" + "Hãy chọn một chức năng bên dưới ↓";

        org.telegram.telegrambots.meta.api.methods.send.SendMessage message = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(welcomeText);
        message.setParseMode("Markdown");
        message.setReplyMarkup(buildMainKeyboard());

        try {
            sender.execute(message);
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            System.err.println("Lỗi gửi tin nhắn chào: " + e.getMessage());
        }
    }

    private ReplyKeyboardMarkup buildMainKeyboard() {
        ReplyKeyboardMarkup keyboard = new ReplyKeyboardMarkup();
        keyboard.setResizeKeyboard(true);
        keyboard.setOneTimeKeyboard(false);
        keyboard.setSelective(false);

        List<KeyboardRow> rows = new ArrayList<>();

        KeyboardRow row1 = new KeyboardRow();
        row1.add(new KeyboardButton("🛒 Xem sản phẩm"));
        row1.add(new KeyboardButton("💳 Ví của tôi"));

        KeyboardRow row2 = new KeyboardRow();
        row2.add(new KeyboardButton("ℹ️ Hướng dẫn"));
        row2.add(new KeyboardButton("📞 Liên hệ Admin"));

        rows.add(row1);
        rows.add(row2);
        keyboard.setKeyboard(rows);

        return keyboard;
    }

    public void sendHelp(AbsSender sender, long chatId) {
        String helpText = paymentConfigRepository.findByIsDefaultTrue()
                .map(PaymentConfig::getGuideContent)
                .filter(content -> content != null && !content.isBlank())
                .orElse("ℹ️ *Hướng dẫn sử dụng BotShop*\n\n"
                        + "🛒 *Xem sản phẩm* — Xem danh mục và mua hàng\n"
                        + "💳 *Ví của tôi* — Xem số dư và nạp tiền\n"
                        + "📞 *Liên hệ Admin* — Hỗ trợ khi cần\n\n"
                        + "*Các lệnh:*\n"
                        + "`/start` — Khởi động Bot\n"
                        + "`/menu` — Xem sản phẩm\n"
                        + "`/wallet` — Xem ví\n"
                        + "`/help` — Xem hướng dẫn");
        messageSender.sendMessageToUser(sender, chatId, helpText);
    }

    public void handleContactAdmin(AbsSender sender, long chatId) {
        List<User> supportAdmins = userRepository.findByIsActiveTrueAndIsSupportContactTrueOrderByIdAsc();

        if (supportAdmins == null || supportAdmins.isEmpty()) {
            String contactTele = botConfig.getContactTelegram() != null && !botConfig.getContactTelegram().isBlank()
                    ? botConfig.getContactTelegram() : "@admin_username";
            String contactPhone = botConfig.getContactPhone() != null && !botConfig.getContactPhone().isBlank()
                    ? botConfig.getContactPhone() : "Chưa cập nhật";
            messageSender.sendMessageToUser(sender, chatId, "📞 Để được hỗ trợ, vui lòng liên hệ:\n\n• Telegram: " + contactTele
                    + "\n• Zalo/SĐT: " + contactPhone);
            return;
        }

        StringBuilder sb = new StringBuilder("📞 *DANH SÁCH ADMIN HỖ TRỢ*\n\n");
        sb.append("Quý khách có thể liên hệ trực tiếp với đội ngũ hỗ trợ bên dưới:\n\n");

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();

        int index = 1;
        for (User admin : supportAdmins) {
            String roleName = admin.getRole() == Role.ADMIN ? "Quản trị viên" : "Hỗ trợ viên";
            String name = (admin.getFullName() != null && !admin.getFullName().isBlank()) ? admin.getFullName() : admin.getUsername();

            sb.append("👤 *").append(index++).append(". ").append(name).append("* (").append(roleName).append(")\n");
            if (admin.getPhoneNumber() != null && !admin.getPhoneNumber().isBlank()) {
                sb.append("• 📱 SĐT: `").append(admin.getPhoneNumber().trim()).append("`\n");
            }
            if (admin.getZalo() != null && !admin.getZalo().isBlank()) {
                sb.append("• 💬 Zalo: `").append(admin.getZalo().trim()).append("`\n");
            }
            if (admin.getTelegramUsername() != null && !admin.getTelegramUsername().isBlank()) {
                String teleUser = admin.getTelegramUsername().trim();
                if (!teleUser.startsWith("@")) {
                    teleUser = "@" + teleUser;
                }
                sb.append("• ✈️ Telegram: ").append(teleUser).append("\n");
            }
            sb.append("\n");

            // Nút bấm 1-chạm Zalo / Telegram
            List<InlineKeyboardButton> row = new ArrayList<>();
            if (admin.getTelegramUsername() != null && !admin.getTelegramUsername().isBlank()) {
                String cleanTele = admin.getTelegramUsername().replace("@", "").trim();
                InlineKeyboardButton teleBtn = new InlineKeyboardButton();
                teleBtn.setText("✈️ Tele " + name);
                teleBtn.setUrl("https://t.me/" + cleanTele);
                row.add(teleBtn);
            }
            if (admin.getZalo() != null && !admin.getZalo().isBlank()) {
                String zaloVal = admin.getZalo().trim();
                String zaloUrl = zaloVal.startsWith("http") ? zaloVal : "https://zalo.me/" + zaloVal.replaceAll("[^0-9]", "");
                InlineKeyboardButton zaloBtn = new InlineKeyboardButton();
                zaloBtn.setText("💬 Zalo " + name);
                zaloBtn.setUrl(zaloUrl);
                row.add(zaloBtn);
            }
            if (!row.isEmpty()) {
                rows.add(row);
            }
        }

        markup.setKeyboard(rows);
        messageSender.sendMessageWithMarkup(sender, chatId, sb.toString(), rows.isEmpty() ? null : markup);
    }

    public void handleBroadcastCommand(AbsSender sender, long chatId, String messageText) {
        if (botConfig.getAdminChatId() != null && botConfig.getAdminChatId().equals(chatId)) {
            String text = messageText.substring("/broadcast ".length());
            BroadcastService broadcastService = applicationContext.getBean(BroadcastService.class);
            broadcastService.sendBroadcast(text, null);
            messageSender.sendMessageToUser(sender, chatId, "✅ Đã bắt đầu phát sóng thông báo tới toàn bộ khách hàng!");
        } else {
            messageSender.sendMessageToUser(sender, chatId, "❌ Bạn không có quyền sử dụng lệnh này.");
        }
    }

    public void handleUnknownCommand(AbsSender sender, long chatId) {
        messageSender.sendMessageToUser(sender, chatId, "Không hiểu lệnh. Vui lòng nhấn vào một trong các nút bên dưới ⇓");
    }
}
