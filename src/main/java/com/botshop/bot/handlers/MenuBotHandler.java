package com.botshop.bot.handlers;

import java.util.ArrayList;
import java.util.List;

import lombok.extern.slf4j.Slf4j;

import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.bots.AbsSender;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BroadcastService;
import com.botshop.bot.CustomInlineKeyboardButton;
import com.botshop.bot.CustomKeyboardButton;
import com.botshop.bot.MenuBuilder;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;

@Component
@Slf4j
public class MenuBotHandler {

    /** Tên nút đồng bộ giữa bàn phím inline bên trên và bàn phím nhanh bên dưới. */
    public static final String BTN_CATEGORY = "Danh mục";
    public static final String BTN_WALLET = "Ví";
    public static final String BTN_DEPOSIT = "Nạp tiền";
    public static final String BTN_HISTORY = "Lịch sử";
    public static final String BTN_BUFF_TOKEN = "Buff Token";
    public static final String BTN_GUIDE = "Hướng dẫn";
    public static final String BTN_SUPPORT = "Hỗ trợ / Bảo hành";
    public static final String BTN_LANGUAGE = "🌐 Ngôn ngữ";

    /** Tên nút Tiếng Anh đồng bộ giữa inline và bàn phím nhanh. */
    public static final String BTN_CATEGORY_EN = "Products";
    public static final String BTN_WALLET_EN = "Wallet";
    public static final String BTN_DEPOSIT_EN = "Deposit";
    public static final String BTN_HISTORY_EN = "Orders";
    public static final String BTN_GUIDE_EN = "Guide";
    public static final String BTN_SUPPORT_EN = "Support / Warranty";
    public static final String BTN_LANGUAGE_EN = "🌐 Language";

    /** Tên nút cũ giữ lại để tương thích ngược cho khách chưa bấm /start lại. */
    public static final String MY_ORDERS_BUTTON = "📦 Đơn hàng của tôi";
    public static final String BUFF_TOKEN_BUTTON = "⚡ Buff Token Muse AI";

    public static final String START_MENU_CALLBACK = "START_MENU";
    public static final String START_WALLET_CALLBACK = "START_WALLET";
    public static final String START_ORDERS_CALLBACK = "START_ORDERS";
    public static final String START_HELP_CALLBACK = "START_HELP";
    public static final String START_CONTACT_CALLBACK = "START_CONTACT";
    public static final String START_LANGUAGE_CALLBACK = "START_LANGUAGE";
    public static final String SET_LANG_PREFIX = "SET_LANG:";

    public static final String EMOJI_CATEGORY = MenuBuilder.EMOJI_CATEGORY;
    public static final String EMOJI_WALLET = MenuBuilder.EMOJI_WALLET;
    public static final String EMOJI_DEPOSIT = MenuBuilder.EMOJI_DEPOSIT;
    public static final String EMOJI_HISTORY = MenuBuilder.EMOJI_HISTORY;
    public static final String EMOJI_BUFF_TOKEN = MenuBuilder.EMOJI_BUFF_TOKEN;
    public static final String EMOJI_GUIDE = MenuBuilder.EMOJI_GUIDE;
    public static final String EMOJI_SUPPORT = MenuBuilder.EMOJI_SUPPORT;

    /** Dùng khi Admin chưa cấu hình lời chào riêng (welcome_message = NULL). */
    public static final String DEFAULT_WELCOME_TEMPLATE =
              "[e:6075364830854783181] *DTPREMIUM - THẾ GIỚI AI SIÊU TIẾT KIỆM*\n\n"
            + "[e:5864125355551364392] *Xin chào {firstName}!* Chào mừng bạn đến với hệ thống cung cấp tài khoản AI & dịch vụ tự động 24/7.\n\n"
            + "[e:6089047892285200811] *Hướng dẫn mua hàng nhanh:*\n"
            + "[e:6257799936188877029] Bấm nút *Danh mục* để xem sản phẩm & giá bán.\n"
            + "[e:6258074483383340020] Chọn sản phẩm cần mua → bấm *Mua ngay* và nhập số lượng.\n"
            + "[e:6258104307636242778] Thanh toán bằng *Chuyển khoản QR* hoặc *Ví* _(nạp tự động 24/7)_.\n"
            + "[e:6258156585978170743] Hệ thống tự động giao tài khoản ngay sau khi thanh toán thành công!\n\n"
            + "[e:5312361253610475399] *Danh mục* • [e:6088990159334808217] *Ví* • [e:5409048419211682843] *Nạp tiền* • [e:5197269100878907942] *Lịch sử*\n"
            + "[e:6257917132961483195] *Hỗ trợ / Bảo hành:* {supportTelegram}\n\n"
            + "👇 *Hãy chọn một chức năng bên dưới:*";

    public static final String DEFAULT_WELCOME_TEMPLATE_EN =
              "[e:6075364830854783181] *DTPREMIUM - AUTOMATED DIGITAL STORE*\n\n"
            + "[e:5864125355551364392] *Hello {firstName}!* Welcome to our 24/7 automated AI accounts & digital services store.\n\n"
            + "[e:6089047892285200811] *Quick Start Guide:*\n"
            + "[e:6257799936188877029] Tap *Products* to browse items & live prices.\n"
            + "[e:6258074483383340020] Choose a product → tap *Buy Now* and enter quantity.\n"
            + "[e:6258104307636242778] Pay easily via *USDT (BEP20 / TRON / Binance)*, *Wallet*, or *Bank QR*.\n"
            + "[e:6258156585978170743] Instant automated delivery right after payment confirmation!\n\n"
            + "[e:5312361253610475399] *Products* • [e:6088990159334808217] *Wallet* • [e:5409048419211682843] *Deposit* • [e:5197269100878907942] *Orders*\n"
            + "[e:6257917132961483195] *Support / Warranty:* {supportTelegram}\n\n"
            + "👇 *Choose an option below:*";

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

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.botshop.bot.i18n.BotLocaleService localeService;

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
     * Lấy username Telegram Admin đã cấu hình (ưu tiên Danh bạ Admin hỗ trợ -> Cài đặt Bot).
     * Trả về null nếu Admin chưa điền ở đâu.
     */
    private String resolveConfiguredSupportTelegram() {
        if (messageSender != null) {
            String fromSender = messageSender.resolveSupportTelegramDisplay();
            if (fromSender != null && !fromSender.isBlank()) {
                return fromSender;
            }
        }
        java.util.Set<String> handles = new java.util.LinkedHashSet<>();
        if (userRepository != null) {
            List<User> supportAdmins = userRepository.findByIsActiveTrueAndIsSupportContactTrueOrderByIdAsc();
            if (supportAdmins != null) {
                for (User admin : supportAdmins) {
                    String clean = BotMessageSender.normalizeTelegramUsername(admin.getTelegramUsername());
                    if (clean != null) {
                        handles.add("@" + clean);
                    }
                }
            }
        }
        if (handles.isEmpty() && botConfig != null) {
            String configTele = BotMessageSender.normalizeTelegramUsername(botConfig.getContactTelegram());
            if (configTele != null) {
                handles.add("@" + configTele);
            }
        }
        return handles.isEmpty() ? null : String.join(", ", handles);
    }

    /**
     * Thay biến trong template. Hỗ trợ các biến thông tin khách & hỗ trợ Admin:
     * {firstName} {lastName} {fullName} {username} {supportTelegram}
     */
    public String renderWelcome(String template, String firstName, String lastName, String username) {
        String f = safe(firstName);
        String l = safe(lastName);
        String fullName = (f + " " + l).trim();
        String u = (username != null && !username.isBlank()) ? "@" + safe(username) : fullName;
        String supportTele = resolveConfiguredSupportTelegram();
        String supportText = (supportTele != null && !supportTele.isBlank()) ? supportTele : "Admin";

        return template
                .replace("{firstName}", f)
                .replace("{lastName}", l)
                .replace("{fullName}", fullName.isBlank() ? f : fullName)
                .replace("{username}", u)
                .replace("{supportTelegram}", supportText);
    }

    private boolean isEn(long chatId) {
        return localeService != null && localeService.isEnglish(chatId);
    }

    public void sendLanguagePicker(AbsSender sender, long chatId) {
        boolean en = isEn(chatId);
        String text = en
                ? "🌐 *CHOOSE LANGUAGE / CHỌN NGÔN NGỮ*\n\nCurrent language: *🇬🇧 English*\nSelect your preferred language below:"
                : "🌐 *CHỌN NGÔN NGỮ / CHOOSE LANGUAGE*\n\nNgôn ngữ hiện tại: *🇻🇳 Tiếng Việt*\nVui lòng chọn ngôn ngữ bạn muốn sử dụng:";

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(List.of(
                List.of(
                        inlineButton("🇻🇳 Tiếng Việt", SET_LANG_PREFIX + "vi"),
                        inlineButton("🇬🇧 English", SET_LANG_PREFIX + "en")
                )
        ));
        messageSender.sendMessageWithMarkup(sender, chatId, text, markup);
    }

    public void handleLanguageSelection(AbsSender sender, long chatId, long messageId, String langCode,
            org.telegram.telegrambots.meta.api.objects.User from) {
        String applied = (localeService != null)
                ? localeService.setLanguage(chatId, langCode, from)
                : com.botshop.bot.i18n.BotLocaleService.normalize(langCode);
        boolean en = com.botshop.bot.i18n.BotLocaleService.LANG_EN.equals(applied);

        messageSender.deleteMessage(sender, chatId, (int) messageId);
        messageSender.sendMessageToUser(sender, chatId,
                en ? "✅ Language switched to *🇬🇧 English*!" : "✅ Đã chuyển ngôn ngữ sang *🇻🇳 Tiếng Việt*!");
        sendWelcomeWithKeyboard(sender, chatId, from);
    }

    public void sendWelcomeWithKeyboard(AbsSender sender, long chatId,
            org.telegram.telegrambots.meta.api.objects.User from) {
        boolean en = false;
        if (localeService != null) {
            String lang = localeService.detectAndEnsureLanguage(chatId, from);
            en = com.botshop.bot.i18n.BotLocaleService.LANG_EN.equals(lang);
        }

        String template;
        if (en) {
            template = DEFAULT_WELCOME_TEMPLATE_EN;
        } else {
            template = botConfig.getWelcomeMessage();
            if (template == null || template.isBlank()) {
                template = DEFAULT_WELCOME_TEMPLATE;
            }
        }

        String welcomeText = renderWelcome(
                template,
                from != null ? from.getFirstName() : null,
                from != null ? from.getLastName() : null,
                from != null ? from.getUserName() : null);

        boolean buffEnabled = isBuffTokenEnabled();

        // 1. Cập nhật bàn phím nhanh cố định bên dưới đồng bộ 100% tên & Custom Emoji với menu inline
        org.telegram.telegrambots.meta.api.methods.send.SendMessage keyboardSync = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
        keyboardSync.setChatId(String.valueOf(chatId));
        keyboardSync.setText(MenuBuilder.emojiTag(MenuBuilder.EMOJI_CATEGORY)
                + (en ? " *Quick Menu*" : " *Menu thao tác nhanh*"));
        keyboardSync.setParseMode("Markdown");
        keyboardSync.setReplyMarkup(buildWelcomeReplyKeyboard(buffEnabled, en));
        try {
            sender.execute(keyboardSync);
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            log.warn("Không cập nhật được bàn phím nhanh bên dưới (chatId={}): {}", chatId, e.getMessage());
        }

        // 2. Gửi lời chào kèm các nút bấm inline 2 cột trực tiếp bên dưới
        org.telegram.telegrambots.meta.api.methods.send.SendMessage message = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(welcomeText);
        message.setParseMode("Markdown");
        message.setReplyMarkup(buildWelcomeInlineKeyboard(buffEnabled, en));

        try {
            sender.execute(message);
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            log.warn("Lời chào Markdown bị Telegram từ chối (chatId={}): {}. Fallback plain text.", chatId, e.getMessage());
            message.setParseMode(null);
            try {
                sender.execute(message);
            } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e2) {
                log.error("Fallback plain text cũng thất bại (chatId={})", chatId, e2);
            }
        }
    }

    public InlineKeyboardMarkup buildWelcomeInlineKeyboard() {
        return buildWelcomeInlineKeyboard(isBuffTokenEnabled(), false);
    }

    public InlineKeyboardMarkup buildWelcomeInlineKeyboard(boolean buffEnabled) {
        return buildWelcomeInlineKeyboard(buffEnabled, false);
    }

    public InlineKeyboardMarkup buildWelcomeInlineKeyboard(boolean buffEnabled, boolean en) {
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();

        rows.add(List.of(
                inlineButton(en ? BTN_CATEGORY_EN : BTN_CATEGORY, START_MENU_CALLBACK, EMOJI_CATEGORY),
                inlineButton(en ? BTN_WALLET_EN : BTN_WALLET, START_WALLET_CALLBACK, EMOJI_WALLET)
        ));
        rows.add(List.of(
                inlineButton(en ? BTN_DEPOSIT_EN : BTN_DEPOSIT, "WALLET_DEPOSIT", EMOJI_DEPOSIT),
                inlineButton(en ? BTN_HISTORY_EN : BTN_HISTORY, START_ORDERS_CALLBACK, EMOJI_HISTORY)
        ));

        if (buffEnabled) {
            rows.add(List.of(
                    inlineButton(BTN_BUFF_TOKEN, MenuBuilder.BUFF_TOKEN_CALLBACK, EMOJI_BUFF_TOKEN),
                    inlineButton(en ? BTN_GUIDE_EN : BTN_GUIDE, START_HELP_CALLBACK, EMOJI_GUIDE)
            ));
            rows.add(List.of(
                    inlineButton(en ? BTN_SUPPORT_EN : BTN_SUPPORT, START_CONTACT_CALLBACK, EMOJI_SUPPORT),
                    inlineButton(en ? BTN_LANGUAGE_EN : BTN_LANGUAGE, START_LANGUAGE_CALLBACK)
            ));
        } else {
            rows.add(List.of(
                    inlineButton(en ? BTN_GUIDE_EN : BTN_GUIDE, START_HELP_CALLBACK, EMOJI_GUIDE),
                    inlineButton(en ? BTN_SUPPORT_EN : BTN_SUPPORT, START_CONTACT_CALLBACK, EMOJI_SUPPORT)
            ));
            rows.add(List.of(
                    inlineButton(en ? BTN_LANGUAGE_EN : BTN_LANGUAGE, START_LANGUAGE_CALLBACK)
            ));
        }

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(rows);
        return markup;
    }

    public ReplyKeyboardMarkup buildWelcomeReplyKeyboard() {
        return buildWelcomeReplyKeyboard(isBuffTokenEnabled(), false);
    }

    public ReplyKeyboardMarkup buildWelcomeReplyKeyboard(boolean buffEnabled) {
        return buildWelcomeReplyKeyboard(buffEnabled, false);
    }

    public ReplyKeyboardMarkup buildWelcomeReplyKeyboard(boolean buffEnabled, boolean en) {
        ReplyKeyboardMarkup keyboard = new ReplyKeyboardMarkup();
        keyboard.setResizeKeyboard(true);
        keyboard.setOneTimeKeyboard(false);
        keyboard.setSelective(false);

        List<KeyboardRow> rows = new ArrayList<>();

        KeyboardRow row1 = new KeyboardRow();
        row1.add(replyButton(en ? BTN_CATEGORY_EN : BTN_CATEGORY, EMOJI_CATEGORY));
        row1.add(replyButton(en ? BTN_WALLET_EN : BTN_WALLET, EMOJI_WALLET));
        rows.add(row1);

        KeyboardRow row2 = new KeyboardRow();
        row2.add(replyButton(en ? BTN_DEPOSIT_EN : BTN_DEPOSIT, EMOJI_DEPOSIT));
        row2.add(replyButton(en ? BTN_HISTORY_EN : BTN_HISTORY, EMOJI_HISTORY));
        rows.add(row2);

        if (buffEnabled) {
            KeyboardRow row3 = new KeyboardRow();
            row3.add(replyButton(BTN_BUFF_TOKEN, EMOJI_BUFF_TOKEN));
            row3.add(replyButton(en ? BTN_GUIDE_EN : BTN_GUIDE, EMOJI_GUIDE));
            rows.add(row3);

            KeyboardRow row4 = new KeyboardRow();
            row4.add(replyButton(en ? BTN_SUPPORT_EN : BTN_SUPPORT, EMOJI_SUPPORT));
            row4.add(replyButton(en ? BTN_LANGUAGE_EN : BTN_LANGUAGE, null));
            rows.add(row4);
        } else {
            KeyboardRow row3 = new KeyboardRow();
            row3.add(replyButton(en ? BTN_GUIDE_EN : BTN_GUIDE, EMOJI_GUIDE));
            row3.add(replyButton(en ? BTN_SUPPORT_EN : BTN_SUPPORT, EMOJI_SUPPORT));
            rows.add(row3);

            KeyboardRow row4 = new KeyboardRow();
            row4.add(replyButton(en ? BTN_LANGUAGE_EN : BTN_LANGUAGE, null));
            rows.add(row4);
        }

        keyboard.setKeyboard(rows);
        return keyboard;
    }

    private static CustomKeyboardButton replyButton(String text, String iconCustomEmojiId) {
        CustomKeyboardButton btn = new CustomKeyboardButton(text);
        if (iconCustomEmojiId != null && !iconCustomEmojiId.isBlank()) {
            btn.setIconCustomEmojiId(iconCustomEmojiId);
        }
        return btn;
    }

    private boolean isBuffTokenEnabled() {
        if (supplierConfigRepository == null) {
            return false;
        }
        return supplierConfigRepository.findFirstByIsActiveTrueAndBuffEnabledTrueOrderByIdAsc()
                .or(() -> supplierConfigRepository.findFirstByIsActiveTrueOrderByIdAsc())
                .map(s -> Boolean.TRUE.equals(s.getBuffEnabled())
                        && s.getApiKeyEncrypted() != null
                        && !s.getApiKeyEncrypted().isBlank())
                .orElse(false);
    }

    private static InlineKeyboardButton inlineButton(String text, String callbackData) {
        return inlineButton(text, callbackData, null);
    }

    private static InlineKeyboardButton inlineButton(String text, String callbackData, String iconCustomEmojiId) {
        CustomInlineKeyboardButton btn = new CustomInlineKeyboardButton();
        btn.setText(text);
        btn.setCallbackData(callbackData);
        if (iconCustomEmojiId != null && !iconCustomEmojiId.isBlank()) {
            btn.setIconCustomEmojiId(iconCustomEmojiId);
        }
        return btn;
    }

    public void sendHelp(AbsSender sender, long chatId) {
        boolean en = isEn(chatId);
        String supportTele = resolveConfiguredSupportTelegram();
        String supportText = (supportTele != null && !supportTele.isBlank()) ? supportTele : "Admin";
        if (en) {
            String helpTextEn = MenuBuilder.emojiTag(MenuBuilder.EMOJI_GUIDE) + " *BotShop User Guide*\n\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_CATEGORY) + " *Products* — Browse categories & purchase\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_WALLET) + " *Wallet* — Check balance & top up\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_HISTORY) + " *Orders* — View your orders & delivered items\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_SUPPORT) + " *Support / Warranty:* " + supportText + "\n\n"
                    + "*Commands:*\n"
                    + "`/start` — Open main menu\n"
                    + "`/menu` — Browse products\n"
                    + "`/wallet` — View wallet\n"
                    + "`/orders` — View order history\n"
                    + "`/lang` — Switch language (🇻🇳 / 🇬🇧)\n"
                    + "`/contact` — Contact support\n"
                    + "`/help` — Show this guide";
            messageSender.sendMessageToUser(sender, chatId, helpTextEn);
            return;
        }
        String helpText = paymentConfigRepository.findByIsDefaultTrue()
                .map(PaymentConfig::getGuideContent)
                .filter(content -> content != null && !content.isBlank())
                .map(content -> content.replace("{supportTelegram}", supportText))
                .orElse(MenuBuilder.emojiTag(MenuBuilder.EMOJI_GUIDE) + " *Hướng dẫn sử dụng BotShop*\n\n"
                        + MenuBuilder.emojiTag(MenuBuilder.EMOJI_CATEGORY) + " *Danh mục* — Xem danh mục và mua hàng\n"
                        + MenuBuilder.emojiTag(MenuBuilder.EMOJI_WALLET) + " *Ví* — Xem số dư và nạp tiền\n"
                        + MenuBuilder.emojiTag(MenuBuilder.EMOJI_HISTORY) + " *Lịch sử* — Xem lại đơn và tài khoản đã mua\n"
                        + MenuBuilder.emojiTag(MenuBuilder.EMOJI_SUPPORT) + " *Hỗ trợ / Bảo hành:* " + supportText + "\n\n"
                        + "*Các lệnh:*\n"
                        + "`/start` — Khởi động Bot\n"
                        + "`/menu` — Xem sản phẩm\n"
                        + "`/wallet` — Xem ví\n"
                        + "`/orders` — Xem đơn hàng đã mua\n"
                        + "`/lang` — Đổi ngôn ngữ (🇻🇳 / 🇬🇧)\n"
                        + "`/buff` — Buff Token Muse AI\n"
                        + "`/contact` — Liên hệ Admin hỗ trợ\n"
                        + "`/help` — Xem hướng dẫn");
        messageSender.sendMessageToUser(sender, chatId, helpText);
    }

    public void handleContactAdmin(AbsSender sender, long chatId) {
        boolean en = isEn(chatId);
        InlineKeyboardMarkup markup = messageSender.buildAdminContactKeyboard();
        String supportTele = resolveConfiguredSupportTelegram();
        String supportZalo = messageSender != null ? messageSender.resolveSupportZaloDisplay() : null;
        if ((supportZalo == null || supportZalo.isBlank()) && botConfig != null
                && botConfig.getContactPhone() != null && !botConfig.getContactPhone().isBlank()) {
            supportZalo = botConfig.getContactPhone().trim();
        }
        String contactPhone = (supportZalo != null && !supportZalo.isBlank()) ? supportZalo : null;
        String title = MenuBuilder.emojiTag(MenuBuilder.EMOJI_SUPPORT)
                + (en ? " *SUPPORT / WARRANTY*\n\n" : " *HỖ TRỢ / BẢO HÀNH*\n\n");

        if (markup != null) {
            StringBuilder sb = new StringBuilder(title);
            if (supportTele != null && !supportTele.isBlank()) {
                sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_TELE))
                        .append(" *Telegram Admin:* ").append(supportTele).append("\n");
            }
            if (contactPhone != null) {
                sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_ZALO))
                        .append(en ? " *Zalo / Phone:* " : " *Zalo / SĐT:* ").append(contactPhone).append("\n");
            }
            sb.append(en
                    ? "\nPlease tap a button below to contact our support team directly:"
                    : "\nQuý khách vui lòng bấm nút bên dưới để liên hệ trực tiếp với Admin:");
            messageSender.sendMessageWithMarkup(sender, chatId, sb.toString(), markup);
            return;
        }

        if (supportTele != null || contactPhone != null) {
            StringBuilder sb = new StringBuilder(title);
            if (supportTele != null) {
                sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_TELE))
                        .append(" *Telegram Admin:* ").append(supportTele).append("\n");
            }
            if (contactPhone != null) {
                sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_ZALO))
                        .append(en ? " *Zalo / Phone:* " : " *Zalo / SĐT:* ").append(contactPhone).append("\n");
            }
            messageSender.sendMessageToUser(sender, chatId, sb.toString());
            return;
        }

        messageSender.sendMessageToUser(sender, chatId,
                title + (en
                        ? "Support contact information is not configured yet. Please try again later!"
                        : "Hiện chưa cập nhật thông tin liên hệ Admin. Vui lòng thử lại sau!"));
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
        boolean en = isEn(chatId);
        messageSender.sendMessageToUser(sender, chatId, en
                ? "Command not recognized. Please use the buttons below or tap /start to open the main menu ⇓"
                : "Không hiểu lệnh. Vui lòng chọn nút bên dưới hoặc bấm /start để mở menu chính ⇓");
    }
}
