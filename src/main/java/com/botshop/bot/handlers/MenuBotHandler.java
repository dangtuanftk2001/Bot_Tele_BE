package com.botshop.bot.handlers;

import java.util.ArrayList;
import java.util.List;

import lombok.extern.slf4j.Slf4j;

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
@Slf4j
public class MenuBotHandler {

    public static final String MY_ORDERS_BUTTON = "📦 Đơn hàng của tôi";
    public static final String BUFF_TOKEN_BUTTON = "⚡ Buff Token Muse AI";

    /** Dùng khi Admin chưa cấu hình lời chào riêng (welcome_message = NULL). */
    public static final String DEFAULT_WELCOME_TEMPLATE =
              "🛒 *Xin chào {firstName}! Chào mừng đến với BotShop!*\n\n"
            + "Cửa hàng số tự động — mua hàng nhanh, nhận hàng ngay.\n\n"
            + "Hãy chọn một chức năng bên dưới ↓";

    /**
     * Telegram legacy Markdown KHÔNG hỗ trợ escape bằng backslash.
     * Tên Telegram của khách là dữ liệu họ tự đặt: một người tên "Manh_*[" đủ làm vỡ parser.
     * Cách an toàn duy nhất là LOẠI BỎ ký tự đặc biệt khỏi *giá trị thay thế*.
     * Template của Admin giữ nguyên — Admin được phép dùng markdown.
     */
    private static final String MD_UNSAFE_CHARS = "*_`[]";

    private final BotConfig botConfig;
    private final BotMessageSender messageSender;
    private final ApplicationContext applicationContext;
    private final UserRepository userRepository;
    private final PaymentConfigRepository paymentConfigRepository;
    private final com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository;

    public MenuBotHandler(BotConfig botConfig, BotMessageSender messageSender, ApplicationContext applicationContext, UserRepository userRepository, PaymentConfigRepository paymentConfigRepository) {
        this(botConfig, messageSender, applicationContext, userRepository, paymentConfigRepository, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public MenuBotHandler(BotConfig botConfig, BotMessageSender messageSender, ApplicationContext applicationContext,
                          UserRepository userRepository, PaymentConfigRepository paymentConfigRepository,
                          @org.springframework.beans.factory.annotation.Autowired(required = false)
                          com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository) {
        this.botConfig = botConfig;
        this.messageSender = messageSender;
        this.applicationContext = applicationContext;
        this.userRepository = userRepository;
        this.paymentConfigRepository = paymentConfigRepository;
        this.supplierConfigRepository = supplierConfigRepository;
    }

    private static String safe(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (MD_UNSAFE_CHARS.indexOf(c) < 0) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    /**
     * Thay biến trong template. Hỗ trợ đúng 4 biến, khớp chính xác danh sách hiển thị trên UI Admin:
     * {firstName} {lastName} {fullName} {username}
     */
    public String renderWelcome(String template, String firstName, String lastName, String username) {
        String f = safe(firstName);
        String l = safe(lastName);
        String fullName = (f + " " + l).trim();
        String u = (username != null && !username.isBlank()) ? "@" + safe(username) : fullName;

        return template
                .replace("{firstName}", f)
                .replace("{lastName}", l)
                .replace("{fullName}", fullName.isBlank() ? f : fullName)
                .replace("{username}", u);
    }

    public void sendWelcomeWithKeyboard(AbsSender sender, long chatId,
            org.telegram.telegrambots.meta.api.objects.User from) {
        String template = botConfig.getWelcomeMessage();
        if (template == null || template.isBlank()) {
            template = DEFAULT_WELCOME_TEMPLATE;
        }

        String welcomeText = renderWelcome(
                template,
                from != null ? from.getFirstName() : null,
                from != null ? from.getLastName() : null,
                from != null ? from.getUserName() : null);

        org.telegram.telegrambots.meta.api.methods.send.SendMessage message = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(welcomeText);
        message.setParseMode("Markdown");
        message.setReplyMarkup(buildMainKeyboard());

        try {
            sender.execute(message);
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            // Fallback VÔ ĐIỀU KIỆN — không so khớp chuỗi lỗi (Telegram đổi câu chữ là hỏng).
            // Thà mất định dạng còn hơn khách bấm /start mà không nhận được gì.
            log.warn("Lời chào Markdown bị Telegram từ chối (chatId={}): {}. Fallback plain text.", chatId, e.getMessage());
            message.setParseMode(null);
            try {
                sender.execute(message);
            } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e2) {
                log.error("Fallback plain text cũng thất bại (chatId={})", chatId, e2);
            }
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
        row2.add(new KeyboardButton(MY_ORDERS_BUTTON));
        row2.add(new KeyboardButton("ℹ️ Hướng dẫn"));

        KeyboardRow row3 = new KeyboardRow();
        boolean showBuff = supplierConfigRepository != null && supplierConfigRepository
                .findFirstByIsActiveTrueOrderByIdAsc()
                .map(cfg -> Boolean.TRUE.equals(cfg.getBuffEnabled())
                        && cfg.getApiKeyEncrypted() != null && !cfg.getApiKeyEncrypted().isBlank())
                .orElse(false);
        if (showBuff) {
            row3.add(new KeyboardButton(BUFF_TOKEN_BUTTON));
        }
        row3.add(new KeyboardButton("📞 Liên hệ Admin"));

        rows.add(row1);
        rows.add(row2);
        rows.add(row3);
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
                        + "📦 *Đơn hàng của tôi* — Xem lại đơn và tài khoản đã mua\n"
                        + "📞 *Liên hệ Admin* — Hỗ trợ khi cần\n\n"
                        + "*Các lệnh:*\n"
                        + "`/start` — Khởi động Bot\n"
                        + "`/menu` — Xem sản phẩm\n"
                        + "`/wallet` — Xem ví\n"
                        + "`/orders` — Xem đơn hàng đã mua\n"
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

        InlineKeyboardMarkup markup = messageSender.buildAdminContactKeyboard();
        messageSender.sendMessageWithMarkup(sender, chatId, sb.toString(), markup);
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
