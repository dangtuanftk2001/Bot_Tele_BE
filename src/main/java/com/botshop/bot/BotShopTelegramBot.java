package com.botshop.bot;

import java.util.Objects;

import org.telegram.telegrambots.bots.DefaultBotOptions;
import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Update;

import com.botshop.bot.handlers.AdminGroupCommandHandler;
import com.botshop.bot.handlers.BuffTokenBotHandler;
import com.botshop.bot.handlers.MenuBotHandler;
import com.botshop.bot.handlers.OrderBotHandler;
import com.botshop.bot.handlers.OrderHistoryBotHandler;
import com.botshop.bot.handlers.ProductBotHandler;
import com.botshop.bot.handlers.QuangTrucRenewalBotHandler;
import com.botshop.bot.handlers.UsdtBotHandler;
import com.botshop.bot.handlers.WalletBotHandler;
import com.botshop.customer.service.CustomerService;

public class BotShopTelegramBot extends TelegramLongPollingBot {

    private final String botUsername;
    private final BotConfig botConfig;
    private final BotSessionService sessionService;
    private final MenuBotHandler menuBotHandler;
    private final ProductBotHandler productBotHandler;
    private final OrderBotHandler orderBotHandler;
    private final WalletBotHandler walletBotHandler;
    private final OrderHistoryBotHandler orderHistoryBotHandler;
    private final CustomerService customerService;
    private final BuffTokenBotHandler buffTokenBotHandler;
    private final QuangTrucRenewalBotHandler quangTrucRenewalBotHandler;
    private final AdminGroupCommandHandler adminGroupCommandHandler;
    private UsdtBotHandler usdtBotHandler;

    public void setUsdtBotHandler(UsdtBotHandler usdtBotHandler) {
        this.usdtBotHandler = usdtBotHandler;
    }

    public BotShopTelegramBot(DefaultBotOptions options, String botToken, String botUsername,
            BotConfig botConfig, BotSessionService sessionService,
            MenuBotHandler menuBotHandler, ProductBotHandler productBotHandler,
            OrderBotHandler orderBotHandler, WalletBotHandler walletBotHandler,
            OrderHistoryBotHandler orderHistoryBotHandler,
            CustomerService customerService) {
        this(options, botToken, botUsername, botConfig, sessionService, menuBotHandler, productBotHandler,
                orderBotHandler, walletBotHandler, orderHistoryBotHandler, customerService, null, null, null);
    }

    public BotShopTelegramBot(DefaultBotOptions options, String botToken, String botUsername,
            BotConfig botConfig, BotSessionService sessionService,
            MenuBotHandler menuBotHandler, ProductBotHandler productBotHandler,
            OrderBotHandler orderBotHandler, WalletBotHandler walletBotHandler,
            OrderHistoryBotHandler orderHistoryBotHandler,
            CustomerService customerService,
            BuffTokenBotHandler buffTokenBotHandler) {
        this(options, botToken, botUsername, botConfig, sessionService, menuBotHandler, productBotHandler,
                orderBotHandler, walletBotHandler, orderHistoryBotHandler, customerService, buffTokenBotHandler, null,
                null);
    }

    public BotShopTelegramBot(DefaultBotOptions options, String botToken, String botUsername,
            BotConfig botConfig, BotSessionService sessionService,
            MenuBotHandler menuBotHandler, ProductBotHandler productBotHandler,
            OrderBotHandler orderBotHandler, WalletBotHandler walletBotHandler,
            OrderHistoryBotHandler orderHistoryBotHandler,
            CustomerService customerService,
            BuffTokenBotHandler buffTokenBotHandler,
            QuangTrucRenewalBotHandler quangTrucRenewalBotHandler) {
        this(options, botToken, botUsername, botConfig, sessionService, menuBotHandler, productBotHandler,
                orderBotHandler, walletBotHandler, orderHistoryBotHandler, customerService,
                buffTokenBotHandler, quangTrucRenewalBotHandler, null);
    }

    public BotShopTelegramBot(DefaultBotOptions options, String botToken, String botUsername,
            BotConfig botConfig, BotSessionService sessionService,
            MenuBotHandler menuBotHandler, ProductBotHandler productBotHandler,
            OrderBotHandler orderBotHandler, WalletBotHandler walletBotHandler,
            OrderHistoryBotHandler orderHistoryBotHandler,
            CustomerService customerService,
            BuffTokenBotHandler buffTokenBotHandler,
            QuangTrucRenewalBotHandler quangTrucRenewalBotHandler,
            AdminGroupCommandHandler adminGroupCommandHandler) {
        super(options, botToken);
        this.botUsername = botUsername;
        this.botConfig = botConfig;
        this.sessionService = sessionService;
        this.menuBotHandler = menuBotHandler;
        this.productBotHandler = productBotHandler;
        this.orderBotHandler = orderBotHandler;
        this.walletBotHandler = walletBotHandler;
        this.orderHistoryBotHandler = orderHistoryBotHandler;
        this.customerService = customerService;
        this.buffTokenBotHandler = buffTokenBotHandler;
        this.quangTrucRenewalBotHandler = quangTrucRenewalBotHandler;
        this.adminGroupCommandHandler = adminGroupCommandHandler;
    }

    @Override
    public String getBotUsername() {
        if (botUsername != null && botUsername.startsWith("@")) {
            return botUsername.substring(1);
        }
        return botUsername;
    }

    @Override
    public void onUpdateReceived(Update update) {
        // Bot chỉ phục vụ chat riêng 1-1. Trong group/channel, chatId là id của group
        // nên đơn hàng,
        // ví và nội dung bàn giao sẽ bị gắn/gửi vào group -> lộ tài khoản cho mọi thành
        // viên.
        // Kiểm tra trước khi lưu khách hàng để không ghi nhận dữ liệu từ group.
        Long chatId = resolveChatId(update);
        if (chatId == null) {
            return;
        }
        if (!isPrivateChat(update, chatId)) {
            if (isAdminChat(chatId)) {
                handleAdminGroupUpdate(update);
            } else {
                handleGroupChatIdCommand(update, chatId);
            }
            return;
        }

        try {
            if (update.hasMessage() && update.getMessage().getFrom() != null) {
                var from = update.getMessage().getFrom();
                customerService.saveOrUpdateCustomer(from.getId(), from.getUserName(), from.getFirstName(),
                        from.getLastName(), from.getLanguageCode());
            } else if (update.hasCallbackQuery() && update.getCallbackQuery().getFrom() != null) {
                var from = update.getCallbackQuery().getFrom();
                customerService.saveOrUpdateCustomer(from.getId(), from.getUserName(), from.getFirstName(),
                        from.getLastName(), from.getLanguageCode());
            }
        } catch (Exception e) {
            // Không làm gián đoạn luồng xử lý chính của Bot nếu việc lưu log gặp ngoại lệ
        }

        if (update.hasMessage() && update.getMessage().hasText()) {
            handleTextMessage(update);
        } else if (update.hasCallbackQuery()) {
            handleCallbackQuery(update);
        }
    }

    private Long resolveChatId(Update update) {
        if (update.hasMessage()) {
            return update.getMessage().getChatId();
        }
        if (update.hasCallbackQuery() && update.getCallbackQuery().getMessage() != null) {
            return update.getCallbackQuery().getMessage().getChatId();
        }
        return null;
    }

    // Chat riêng 1-1 trên Telegram luôn có chat id == user id của người gửi;
    // group/channel có id khác (âm)
    private boolean isPrivateChat(Update update, Long chatId) {
        if (update.hasMessage()) {
            Chat chat = update.getMessage().getChat();
            return chat != null && chat.isUserChat();
        }
        return update.hasCallbackQuery()
                && update.getCallbackQuery().getFrom() != null
                && Objects.equals(update.getCallbackQuery().getFrom().getId(), chatId);
    }

    private boolean isAdminChat(Long chatId) {
        if (chatId == null)
            return false;
        Long adminChatId = botConfig.getAdminChatId();
        if (adminChatId != null && adminChatId.equals(chatId)) {
            return true;
        }
        Long orderGroup = botConfig.getOrderActionGroupChatId();
        if (orderGroup != null && orderGroup.equals(chatId)) {
            return true;
        }
        Long stockGroup = botConfig.getSupplierStockGroupChatId();
        if (stockGroup != null && stockGroup.equals(chatId)) {
            return true;
        }
        Long walletGroup = botConfig.getWalletGroupChatId();
        if (walletGroup != null && walletGroup.equals(chatId)) {
            return true;
        }
        Long renewalGroup = botConfig.getRenewalGroupChatId();
        return renewalGroup != null && renewalGroup.equals(chatId);
    }

    // Group admin (adminChatId hoặc các group thông báo): chỉ cho qua thao tác quản
    // trị & tra cứu Admin, bỏ qua mọi lệnh mua hàng/xem đơn
    private void handleAdminGroupUpdate(Update update) {
        if (update.hasCallbackQuery()) {
            String data = update.getCallbackQuery().getData();
            // Duyệt "đã nhận tiền" chỉ qua web (mật khẩu + mã GD ngân hàng), không có nút
            // Telegram
            if (data != null && data.startsWith("CANCEL_ORD_")) {
                handleCallbackQuery(update);
                return;
            }
            if (data != null && data.startsWith(AdminGroupCommandHandler.CALLBACK_PREFIX)
                    && adminGroupCommandHandler != null
                    && update.getCallbackQuery().getFrom() != null
                    && botConfig.isAdminUser(update.getCallbackQuery().getFrom().getId())) {
                try {
                    org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery answer = new org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery();
                    answer.setCallbackQueryId(update.getCallbackQuery().getId());
                    this.execute(answer);
                } catch (Exception ignored) {
                }
                adminGroupCommandHandler.handleCallback(this, update.getCallbackQuery());
            }
            return;
        }
        if (update.hasMessage() && update.getMessage().hasText()
                && update.getMessage().getFrom() != null
                && botConfig.isAdminUser(update.getMessage().getFrom().getId())) {
            String text = update.getMessage().getText();
            String cmd = normalizeSlashCommand(text);
            if ("/chatid".equals(cmd) || "/id".equals(cmd)) {
                sendChatIdReply(update.getMessage().getChatId(), update.getMessage().getChat());
                return;
            }
            if (text.startsWith("/broadcast ")) {
                menuBotHandler.handleBroadcastCommand(this, update.getMessage().getChatId(), text);
                return;
            }
            if (adminGroupCommandHandler != null) {
                adminGroupCommandHandler.tryHandleMessage(this, update.getMessage().getChatId(), text, true);
            }
        }
    }

    // Cho phép Admin gõ /chatid trong bất kỳ group nào vừa thêm Bot để lấy nhanh
    // Group Chat ID (-100...)
    private void handleGroupChatIdCommand(Update update, Long chatId) {
        if (update.hasMessage() && update.getMessage().hasText()
                && update.getMessage().getFrom() != null) {
            String cmd = normalizeSlashCommand(update.getMessage().getText());
            if (("/chatid".equals(cmd) || "/id".equals(cmd))
                    && botConfig.isAdminUser(update.getMessage().getFrom().getId())) {
                sendChatIdReply(chatId, update.getMessage().getChat());
            }
        }
    }

    private void sendChatIdReply(Long chatId, Chat chat) {
        String title = (chat != null && chat.getTitle() != null && !chat.getTitle().isBlank())
                ? chat.getTitle().replace("*", "").replace("_", " ").trim()
                : "Chat này";
        org.telegram.telegrambots.meta.api.methods.send.SendMessage reply = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
        reply.setChatId(String.valueOf(chatId));
        reply.setText("🆔 *Chat ID của " + title + ":* `" + chatId + "`\n\n"
                + "👉 Copy dãy số trên _(giữ nguyên dấu `-` nếu có)_ rồi dán vào **Web Admin → Cấu hình → Group Thông Báo**.");
        reply.setParseMode("Markdown");
        try {
            this.execute(reply);
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            System.err.println("Lỗi trả /chatid: " + e.getMessage());
        }
    }

    private void handleTextMessage(Update update) {
        String messageText = update.getMessage().getText();
        long chatId = update.getMessage().getChatId();
        String firstName = update.getMessage().getChat().getFirstName();

        // Admin gửi custom emoji -> bot trả lại ID để dán vào ô "Icon Custom Emoji ID"
        // bên trang quản trị
        if (update.getMessage().getFrom() != null
                && botConfig.isAdminUser(update.getMessage().getFrom().getId())
                && update.getMessage().getEntities() != null) {
            String foundId = update.getMessage().getEntities().stream()
                    .filter(e -> "custom_emoji".equals(e.getType()))
                    .map(org.telegram.telegrambots.meta.api.objects.MessageEntity::getCustomEmojiId)
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .orElse(null);
            if (foundId != null) {
                org.telegram.telegrambots.meta.api.methods.send.SendMessage reply = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
                reply.setChatId(String.valueOf(chatId));
                reply.setText("🆔 Custom Emoji ID: `" + foundId
                        + "`\n\nDán ID này vào ô \"Icon Custom Emoji ID\" khi thêm/sửa sản phẩm hoặc danh mục trong trang quản trị.");
                reply.setParseMode("Markdown");
                try {
                    this.execute(reply);
                } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
                    System.err.println("Lỗi trả custom emoji ID: " + e.getMessage());
                }
                return;
            }
        }

        boolean isCommandOrMenu = messageText.startsWith("/")
                || messageText.equals(MenuBotHandler.BTN_CATEGORY) || messageText.equals(MenuBotHandler.BTN_CATEGORY_EN) || messageText.equals("🛒 Xem sản phẩm")
                || messageText.equals(MenuBotHandler.BTN_WALLET) || messageText.equals(MenuBotHandler.BTN_WALLET_EN) || messageText.equals("💳 Ví của tôi")
                || messageText.equals(MenuBotHandler.BTN_DEPOSIT) || messageText.equals(MenuBotHandler.BTN_DEPOSIT_EN)
                || messageText.equals(MenuBotHandler.BTN_HISTORY) || messageText.equals(MenuBotHandler.BTN_HISTORY_EN) || messageText.equals(MenuBotHandler.MY_ORDERS_BUTTON)
                || messageText.equals(MenuBotHandler.BTN_BUFF_TOKEN)
                || messageText.equals(MenuBotHandler.BUFF_TOKEN_BUTTON)
                || messageText.equals(MenuBotHandler.BTN_GUIDE) || messageText.equals(MenuBotHandler.BTN_GUIDE_EN) || messageText.equals("ℹ️ Hướng dẫn")
                || messageText.equals(MenuBotHandler.BTN_SUPPORT) || messageText.equals(MenuBotHandler.BTN_SUPPORT_EN) || messageText.equals("📞 Liên hệ Admin")
                || messageText.equals(MenuBotHandler.BTN_LANGUAGE) || messageText.equals(MenuBotHandler.BTN_LANGUAGE_EN);

        if (isCommandOrMenu) {
            sessionService.clearSession(chatId);
        } else {
            UserSession session = sessionService.getSession(chatId);
            if (session.getState() == SessionState.AWAITING_QUANTITY) {
                orderBotHandler.handleQuantityInput(this, chatId, messageText, session, update);
                return;
            } else if (session.getState() == SessionState.AWAITING_INVITE_EMAILS) {
                orderBotHandler.handleInviteEmailsInput(this, chatId, messageText, session);
                return;
            } else if (session.getState() == SessionState.AWAITING_RENEW_EMAIL && quangTrucRenewalBotHandler != null) {
                quangTrucRenewalBotHandler.handleRenewEmailInput(this, chatId, messageText, session);
                return;
            } else if (session.getState() == SessionState.AWAITING_DEPOSIT_AMOUNT) {
                walletBotHandler.handleDepositInput(this, chatId, messageText, session, update);
                return;
            } else if (session.getState() == SessionState.AWAITING_USDT_DEPOSIT_AMOUNT && usdtBotHandler != null) {
                usdtBotHandler.handleDepositUsdtAmountInput(this, chatId, messageText, session, update);
                return;
            } else if (session.getState() == SessionState.AWAITING_VOUCHER_CODE) {
                orderBotHandler.handleVoucherCodeInput(this, chatId, messageText, session, update);
                return;
            } else if (session.getState() == SessionState.AWAITING_BUFF_INPUT && buffTokenBotHandler != null) {
                buffTokenBotHandler.handleBuffTextInput(this, chatId, messageText, session);
                return;
            }
        }

        String normalizedCommand = normalizeSlashCommand(messageText);

        if (normalizedCommand.equals("/start")) {
            sessionService.clearSession(chatId);
            menuBotHandler.sendWelcomeWithKeyboard(this, chatId, update.getMessage().getFrom());
        } else if (normalizedCommand.equals("/lang") || normalizedCommand.equals("/language")
                || messageText.equals(MenuBotHandler.BTN_LANGUAGE)
                || messageText.equals(MenuBotHandler.BTN_LANGUAGE_EN)) {
            sessionService.clearSession(chatId);
            menuBotHandler.sendLanguagePicker(this, chatId);
        } else if (normalizedCommand.equals("/menu")
                || messageText.equals(MenuBotHandler.BTN_CATEGORY)
                || messageText.equals(MenuBotHandler.BTN_CATEGORY_EN)
                || messageText.equals("🛒 Xem sản phẩm")) {
            sessionService.clearSession(chatId);
            productBotHandler.sendMenu(this, chatId);
        } else if (normalizedCommand.equals("/wallet")
                || messageText.equals(MenuBotHandler.BTN_WALLET)
                || messageText.equals(MenuBotHandler.BTN_WALLET_EN)
                || messageText.equals("💳 Ví của tôi")) {
            sessionService.clearSession(chatId);
            walletBotHandler.sendWalletInfo(this, chatId);
        } else if (messageText.equals(MenuBotHandler.BTN_DEPOSIT)
                || messageText.equals(MenuBotHandler.BTN_DEPOSIT_EN)) {
            sessionService.clearSession(chatId);
            walletBotHandler.handleDepositRequest(this, chatId);
        } else if (normalizedCommand.equals("/orders")
                || messageText.equals(MenuBotHandler.BTN_HISTORY)
                || messageText.equals(MenuBotHandler.BTN_HISTORY_EN)
                || messageText.equals(MenuBotHandler.MY_ORDERS_BUTTON)) {
            Long fromId = update.getMessage().getFrom() != null ? update.getMessage().getFrom().getId() : null;
            orderHistoryBotHandler.sendOrderList(this, chatId, fromId != null ? fromId : chatId, 0, null);
        } else if ((normalizedCommand.equals("/buff")
                || messageText.equals(MenuBotHandler.BTN_BUFF_TOKEN)
                || messageText.equals(MenuBotHandler.BUFF_TOKEN_BUTTON))
                && buffTokenBotHandler != null) {
            sessionService.clearSession(chatId);
            buffTokenBotHandler.handleBuffRequest(this, chatId);
        } else if (normalizedCommand.equals("/renew") && quangTrucRenewalBotHandler != null) {
            sessionService.clearSession(chatId);
            quangTrucRenewalBotHandler.handleRenewStartCommand(this, chatId);
        } else if (messageText.equals(MenuBotHandler.BTN_GUIDE)
                || messageText.equals(MenuBotHandler.BTN_GUIDE_EN)
                || messageText.equals("ℹ️ Hướng dẫn")
                || normalizedCommand.equals("/help")
                || normalizedCommand.equals("/")) {
            menuBotHandler.sendHelp(this, chatId);
        } else if (messageText.equals(MenuBotHandler.BTN_SUPPORT)
                || messageText.equals(MenuBotHandler.BTN_SUPPORT_EN)
                || messageText.equals("📞 Liên hệ Admin")
                || normalizedCommand.equals("/contact")) {
            menuBotHandler.handleContactAdmin(this, chatId);
        } else if (messageText.startsWith("/broadcast ")) {
            menuBotHandler.handleBroadcastCommand(this, chatId, messageText);
        } else if (("/chatid".equals(normalizedCommand) || "/id".equals(normalizedCommand))
                && update.getMessage().getFrom() != null
                && botConfig.isAdminUser(update.getMessage().getFrom().getId())) {
            sendChatIdReply(chatId, update.getMessage().getChat());
        } else if (adminGroupCommandHandler != null
                && update.getMessage().getFrom() != null
                && botConfig.isAdminUser(update.getMessage().getFrom().getId())
                && adminGroupCommandHandler.tryHandleMessage(this, chatId, messageText, false)) {
            return;
        } else {
            menuBotHandler.handleUnknownCommand(this, chatId);
        }
    }

    static String normalizeSlashCommand(String rawText) {
        if (rawText == null) {
            return "";
        }
        String trimmed = rawText.trim();
        if (!trimmed.startsWith("/")) {
            return trimmed;
        }
        if (trimmed.equals("/")) {
            return "/";
        }
        int spaceIdx = trimmed.indexOf(' ');
        String token = spaceIdx > 0 ? trimmed.substring(0, spaceIdx) : trimmed;
        int atIdx = token.indexOf('@');
        if (atIdx > 1) {
            token = token.substring(0, atIdx);
        }
        return token.toLowerCase(java.util.Locale.ROOT);
    }

    private void handleCallbackQuery(Update update) {
        String callData = update.getCallbackQuery().getData();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        long chatId = update.getCallbackQuery().getMessage().getChatId();

        try {
            org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery answer = new org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery();
            answer.setCallbackQueryId(update.getCallbackQuery().getId());
            if (callData != null && (callData.startsWith("P_") || callData.startsWith("PR_")
                    || callData.startsWith("C_") || callData.equals("ALL_PRODUCTS") || callData.equals("MENU"))) {
                answer.setText("🔄 Đã làm mới dữ liệu!");
            }
            this.execute(answer);
        } catch (Exception ignored) {
        }

        if (callData.equals(MenuBotHandler.START_MENU_CALLBACK)) {
            sessionService.clearSession(chatId);
            productBotHandler.sendMenu(this, chatId);
        } else if (callData.equals(MenuBotHandler.START_WALLET_CALLBACK)) {
            sessionService.clearSession(chatId);
            walletBotHandler.sendWalletInfo(this, chatId);
        } else if (callData.equals(MenuBotHandler.START_ORDERS_CALLBACK)) {
            sessionService.clearSession(chatId);
            Long fromId = update.getCallbackQuery().getFrom() != null ? update.getCallbackQuery().getFrom().getId()
                    : null;
            orderHistoryBotHandler.sendOrderList(this, chatId, fromId != null ? fromId : chatId, 0, null);
        } else if (callData.equals(MenuBotHandler.START_HELP_CALLBACK)) {
            sessionService.clearSession(chatId);
            menuBotHandler.sendHelp(this, chatId);
        } else if (callData.equals(MenuBotHandler.START_CONTACT_CALLBACK)) {
            sessionService.clearSession(chatId);
            menuBotHandler.handleContactAdmin(this, chatId);
        } else if (callData.equals(MenuBotHandler.START_LANGUAGE_CALLBACK)) {
            sessionService.clearSession(chatId);
            menuBotHandler.sendLanguagePicker(this, chatId);
        } else if (callData.startsWith(MenuBotHandler.SET_LANG_PREFIX)) {
            sessionService.clearSession(chatId);
            String langCode = callData.substring(MenuBotHandler.SET_LANG_PREFIX.length());
            menuBotHandler.handleLanguageSelection(this, chatId, messageId, langCode, update.getCallbackQuery().getFrom());
        } else if (callData.equals("MENU") || callData.equals("ALL_PRODUCTS") || callData.startsWith("C_")) {
            sessionService.clearSession(chatId);
            productBotHandler.handleCategorySelection(this, chatId, messageId, callData);
        } else if (callData.startsWith("P_") || callData.startsWith("PR_")) {
            sessionService.clearSession(chatId);
            productBotHandler.handleProductSelection(this, chatId, messageId, callData);
        } else if (callData.startsWith("BUY_")) {
            boolean canEditInPlace = update.getCallbackQuery()
                    .getMessage() instanceof org.telegram.telegrambots.meta.api.objects.Message callbackMessage
                    && !callbackMessage.hasPhoto()
                    && (sessionService.isTrackedBrowseMessage(chatId, messageId)
                            || hasInlineCallbackPrefix(callbackMessage, "PR_"));
            productBotHandler.handleBuyProduct(this, chatId, canEditInPlace ? messageId : null, callData);
        } else if (callData.startsWith(ProductBotHandler.QTY_CUSTOM_PREFIX)) {
            productBotHandler.handleCustomQuantityPrompt(this, chatId, messageId, callData);
        } else if (callData.startsWith(ProductBotHandler.QTY_SELECT_PREFIX)) {
            handleQuickQuantityCallback(update, chatId, messageId, callData);
        } else if (callData.startsWith(OrderBotHandler.PAY_BANK_PREFIX)) {
            orderBotHandler.processBankPayment(this, update);
        } else if (callData.startsWith(OrderBotHandler.PAY_WALLET_PREFIX)
                || callData.startsWith(OrderBotHandler.PAY_FREE_PREFIX)) {
            orderBotHandler.processWalletPayment(this, update);
        } else if (callData.equals(MenuBuilder.BUFF_TOKEN_CALLBACK) && buffTokenBotHandler != null) {
            buffTokenBotHandler.handleBuffRequest(this, chatId);
        } else if (callData.startsWith(BuffTokenBotHandler.BUFF_BANK_PREFIX) && buffTokenBotHandler != null) {
            buffTokenBotHandler.processBuffBankPayment(this, update);
        } else if (callData.startsWith(BuffTokenBotHandler.BUFF_WALLET_PREFIX) && buffTokenBotHandler != null) {
            buffTokenBotHandler.processBuffWalletPayment(this, update);
        } else if (callData.startsWith(QuangTrucRenewalBotHandler.RENEW_START_PREFIX)
                && quangTrucRenewalBotHandler != null) {
            try {
                long productId = Long
                        .parseLong(callData.substring(QuangTrucRenewalBotHandler.RENEW_START_PREFIX.length()));
                quangTrucRenewalBotHandler.handleRenewStart(this, chatId, productId, messageId);
            } catch (NumberFormatException ignored) {
            }
        } else if (callData.startsWith(QuangTrucRenewalBotHandler.RENEW_SEAT_PREFIX)
                && quangTrucRenewalBotHandler != null) {
            quangTrucRenewalBotHandler.handleSeatSelected(this, chatId, messageId, callData);
        } else if (callData.startsWith(QuangTrucRenewalBotHandler.RENEW_INPUT_PREFIX)
                && quangTrucRenewalBotHandler != null) {
            quangTrucRenewalBotHandler.handleManualEmailPrompt(this, chatId, messageId, callData);
        } else if (callData.startsWith(QuangTrucRenewalBotHandler.RENEW_MONTHS_PREFIX)
                && quangTrucRenewalBotHandler != null) {
            quangTrucRenewalBotHandler.handleMonthsSelected(this, chatId, messageId, callData);
        } else if (callData.startsWith(QuangTrucRenewalBotHandler.RENEW_WALLET_PREFIX)
                && quangTrucRenewalBotHandler != null) {
            quangTrucRenewalBotHandler.processRenewWalletPayment(this, update);
        } else if (callData.startsWith(QuangTrucRenewalBotHandler.RENEW_BANK_PREFIX)
                && quangTrucRenewalBotHandler != null) {
            quangTrucRenewalBotHandler.processRenewBankPayment(this, update);
        } else if (callData.equals("PAY_CANCEL")) {
            sessionService.clearSession(chatId);
            sessionService.untrackBrowseMessageIfMatches(chatId, messageId);
            try {
                this.execute(new org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage(
                        String.valueOf(chatId), (int) messageId));
            } catch (Exception ignored) {
            }
            try {
                org.telegram.telegrambots.meta.api.methods.send.SendMessage message = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
                message.setChatId(String.valueOf(chatId));
                message.setText("❌ Đã hủy thao tác.");
                this.execute(message);
            } catch (Exception ignored) {
            }
        } else if (callData.equals("WALLET_DEPOSIT")) {
            walletBotHandler.handleDepositRequest(this, chatId);
        } else if (callData.equals(UsdtBotHandler.DEPOSIT_METHOD_BANK)) {
            walletBotHandler.handleBankDepositRequest(this, chatId);
        } else if (callData.equals(UsdtBotHandler.DEPOSIT_METHOD_USDT) && usdtBotHandler != null) {
            usdtBotHandler.sendDepositUsdtNetworkMenu(this, chatId, messageId);
        } else if (callData.startsWith(UsdtBotHandler.USDT_DEP_NET_PREFIX) && usdtBotHandler != null) {
            usdtBotHandler.handleDepositNetworkSelected(this, chatId, messageId, callData);
        } else if (callData.startsWith(UsdtBotHandler.USDT_DEP_AMT_PREFIX) && usdtBotHandler != null) {
            usdtBotHandler.handleQuickDepositAmountCallback(this, update);
        } else if (callData.startsWith(UsdtBotHandler.USDT_DEP_CANCEL_PREFIX) && usdtBotHandler != null) {
            usdtBotHandler.handleCancelUsdtDeposit(this, chatId, messageId, callData);
        } else if (callData.startsWith(UsdtBotHandler.PAY_USDT_MENU_PREFIX) && usdtBotHandler != null) {
            usdtBotHandler.sendOrderUsdtNetworkMenu(this, update);
        } else if (callData.startsWith(UsdtBotHandler.PAY_USDT_PREFIX) && usdtBotHandler != null) {
            usdtBotHandler.processOrderUsdtPayment(this, update);
        } else if (callData.startsWith(OrderBotHandler.VOUCHER_INPUT_PREFIX)) {
            orderBotHandler.handleVoucherRequest(this, chatId, callData);
        } else if (callData.startsWith("CANCEL_ORD_")) {
            orderBotHandler.handleOrderCancellation(this, update, callData);
        } else if (callData.startsWith(OrderHistoryBotHandler.CALLBACK_PAGE_PREFIX)
                || callData.startsWith(OrderHistoryBotHandler.CALLBACK_VIEW_PREFIX)) {
            handleOrderHistoryCallback(update, callData, chatId, messageId);
        } else if (callData.startsWith(AdminGroupCommandHandler.CALLBACK_PREFIX)
                && adminGroupCommandHandler != null
                && update.getCallbackQuery().getFrom() != null
                && botConfig.isAdminUser(update.getCallbackQuery().getFrom().getId())) {
            adminGroupCommandHandler.handleCallback(this, update.getCallbackQuery());
        }
    }

    private void handleQuickQuantityCallback(Update update, long chatId, long messageId, String callData) {
        String payload = callData.substring(ProductBotHandler.QTY_SELECT_PREFIX.length());
        int sepIdx = payload.lastIndexOf('_');
        if (sepIdx <= 0 || sepIdx >= payload.length() - 1) {
            return;
        }
        try {
            long productId = Long.parseLong(payload.substring(0, sepIdx));
            int quantity = Integer.parseInt(payload.substring(sepIdx + 1));
            UserSession session = sessionService.getSession(chatId);
            session.setState(SessionState.AWAITING_QUANTITY);
            session.setProductId(productId);
            session.setQuantity(null);
            session.setVoucherCode(null);
            session.setInviteEmails(null);
            session.setCheckoutNonce(null);
            sessionService.updateSession(chatId, session);
            orderBotHandler.handleQuantityInput(this, chatId, String.valueOf(quantity), session, update, messageId);
        } catch (NumberFormatException ignored) {
            // Callback data không hợp lệ -> bỏ qua
        }
    }

    private static boolean hasInlineCallbackPrefix(org.telegram.telegrambots.meta.api.objects.Message message,
            String prefix) {
        if (message == null || message.getReplyMarkup() == null || message.getReplyMarkup().getKeyboard() == null) {
            return false;
        }
        for (var row : message.getReplyMarkup().getKeyboard()) {
            if (row == null)
                continue;
            for (var btn : row) {
                if (btn != null && btn.getCallbackData() != null && btn.getCallbackData().startsWith(prefix)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void handleOrderHistoryCallback(Update update, String callData, long chatId, long messageId) {
        long telegramUserId = update.getCallbackQuery().getFrom().getId();
        try {
            if (callData.startsWith(OrderHistoryBotHandler.CALLBACK_PAGE_PREFIX)) {
                int page = Integer.parseInt(callData.substring(OrderHistoryBotHandler.CALLBACK_PAGE_PREFIX.length()));
                orderHistoryBotHandler.sendOrderList(this, chatId, telegramUserId, page, (int) messageId);
            } else {
                long orderId = Long.parseLong(callData.substring(OrderHistoryBotHandler.CALLBACK_VIEW_PREFIX.length()));
                orderHistoryBotHandler.sendOrderDetail(chatId, telegramUserId, orderId);
            }
        } catch (NumberFormatException ignored) {
            // Callback data không hợp lệ -> bỏ qua
        }
    }
}
