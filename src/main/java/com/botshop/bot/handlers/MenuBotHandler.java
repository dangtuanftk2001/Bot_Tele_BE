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

@Component
public class MenuBotHandler {

    private final BotConfig botConfig;
    private final BotMessageSender messageSender;
    private final ApplicationContext applicationContext;

    public MenuBotHandler(BotConfig botConfig, BotMessageSender messageSender, ApplicationContext applicationContext) {
        this.botConfig = botConfig;
        this.messageSender = messageSender;
        this.applicationContext = applicationContext;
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
        String helpText = "ℹ️ *Hướng dẫn sử dụng BotShop*\n\n" + "🛒 *Xem sản phẩm* — Xem danh mục và mua hàng\n"
                + "💳 *Ví của tôi* — Xem số dư và nạp tiền\n" + "📞 *Liên hệ Admin* — Hỗ trợ khi cần\n\n"
                + "*Các lệnh:*\n" + "`/start` — Khởi động Bot\n" + "`/menu` — Xem sản phẩm\n" + "`/wallet` — Xem ví\n"
                + "`/help` — Xem hướng dẫn";
        messageSender.sendMessageToUser(sender, chatId, helpText);
    }

    public void handleContactAdmin(AbsSender sender, long chatId) {
        String contactTele = botConfig.getContactTelegram() != null ? botConfig.getContactTelegram()
                : "@admin_username";
        String contactPhone = botConfig.getContactPhone() != null ? botConfig.getContactPhone() : "Chưa cập nhật";
        messageSender.sendMessageToUser(sender, chatId, "📞 Để được hỗ trợ, vui lòng liên hệ:\n\n• Telegram: " + contactTele
                + "\n• Zalo/SĐT: " + contactPhone);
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
