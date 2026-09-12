package com.botshop.bot;

import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.objects.Update;

import com.botshop.bot.handlers.MenuBotHandler;
import com.botshop.bot.handlers.OrderBotHandler;
import com.botshop.bot.handlers.ProductBotHandler;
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
    private final CustomerService customerService;

    public BotShopTelegramBot(String botToken, String botUsername,
            BotConfig botConfig, BotSessionService sessionService,
            MenuBotHandler menuBotHandler, ProductBotHandler productBotHandler,
            OrderBotHandler orderBotHandler, WalletBotHandler walletBotHandler,
            CustomerService customerService) {
        super(botToken);
        this.botUsername = botUsername;
        this.botConfig = botConfig;
        this.sessionService = sessionService;
        this.menuBotHandler = menuBotHandler;
        this.productBotHandler = productBotHandler;
        this.orderBotHandler = orderBotHandler;
        this.walletBotHandler = walletBotHandler;
        this.customerService = customerService;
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
        try {
            if (update.hasMessage() && update.getMessage().getFrom() != null) {
                var from = update.getMessage().getFrom();
                customerService.saveOrUpdateCustomer(from.getId(), from.getUserName(), from.getFirstName(), from.getLastName());
            } else if (update.hasCallbackQuery() && update.getCallbackQuery().getFrom() != null) {
                var from = update.getCallbackQuery().getFrom();
                customerService.saveOrUpdateCustomer(from.getId(), from.getUserName(), from.getFirstName(), from.getLastName());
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

    private void handleTextMessage(Update update) {
        String messageText = update.getMessage().getText();
        long chatId = update.getMessage().getChatId();
        String firstName = update.getMessage().getChat().getFirstName();

        // Admin gửi custom emoji -> bot trả lại ID để dán vào ô "Icon Custom Emoji ID" bên trang quản trị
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
                org.telegram.telegrambots.meta.api.methods.send.SendMessage reply =
                        new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
                reply.setChatId(String.valueOf(chatId));
                reply.setText("🆔 Custom Emoji ID: `" + foundId
                        + "`\n\nDán ID này vào ô \"Icon Custom Emoji ID\" khi sửa sản phẩm trong trang quản trị.");
                reply.setParseMode("Markdown");
                try {
                    this.execute(reply);
                } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
                    System.err.println("Lỗi trả custom emoji ID: " + e.getMessage());
                }
                return;
            }
        }

        boolean isCommandOrMenu = messageText.startsWith("/") || messageText.equals("🛒 Xem sản phẩm")
                || messageText.equals("💳 Ví của tôi") || messageText.equals("ℹ️ Hướng dẫn")
                || messageText.equals("📞 Liên hệ Admin");

        if (isCommandOrMenu) {
            sessionService.clearSession(chatId);
        } else {
            UserSession session = sessionService.getSession(chatId);
            if (session.getState() == SessionState.AWAITING_QUANTITY) {
                orderBotHandler.handleQuantityInput(this, chatId, messageText, session, update);
                return;
            } else if (session.getState() == SessionState.AWAITING_DEPOSIT_AMOUNT) {
                walletBotHandler.handleDepositInput(this, chatId, messageText, session, update);
                return;
            } else if (session.getState() == SessionState.AWAITING_VOUCHER_CODE) {
                orderBotHandler.handleVoucherCodeInput(this, chatId, messageText, session, update);
                return;
            }
        }

        if (messageText.equals("/start")) {
            sessionService.clearSession(chatId);
            menuBotHandler.sendWelcomeWithKeyboard(this, chatId, firstName);
        } else if (messageText.equals("/menu") || messageText.equals("🛒 Xem sản phẩm")) {
            sessionService.clearSession(chatId);
            productBotHandler.sendMenu(this, chatId);
        } else if (messageText.equals("/wallet") || messageText.equals("💳 Ví của tôi")) {
            sessionService.clearSession(chatId);
            walletBotHandler.sendWalletInfo(this, chatId);
        } else if (messageText.equals("ℹ️ Hướng dẫn") || messageText.equals("/help")) {
            menuBotHandler.sendHelp(this, chatId);
        } else if (messageText.equals("📞 Liên hệ Admin")) {
            menuBotHandler.handleContactAdmin(this, chatId);
        } else if (messageText.startsWith("/broadcast ")) {
            menuBotHandler.handleBroadcastCommand(this, chatId, messageText);
        } else {
            menuBotHandler.handleUnknownCommand(this, chatId);
        }
    }

    private void handleCallbackQuery(Update update) {
        String callData = update.getCallbackQuery().getData();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        long chatId = update.getCallbackQuery().getMessage().getChatId();

        try {
            org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery answer = 
                new org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery();
            answer.setCallbackQueryId(update.getCallbackQuery().getId());
            if (callData != null && (callData.startsWith("P_") || callData.startsWith("C_") || callData.equals("ALL_PRODUCTS") || callData.equals("MENU"))) {
                answer.setText("🔄 Đã làm mới dữ liệu!");
            }
            this.execute(answer);
        } catch (Exception ignored) {}

        if (callData.equals("MENU") || callData.equals("ALL_PRODUCTS") || callData.startsWith("C_")) {
            productBotHandler.handleCategorySelection(this, chatId, messageId, callData);
        } else if (callData.startsWith("P_")) {
            productBotHandler.handleProductSelection(this, chatId, messageId, callData);
        } else if (callData.startsWith("BUY_")) {
            productBotHandler.handleBuyProduct(this, chatId, callData);
        } else if (callData.equals("PAY_BANK")) {
            orderBotHandler.processBankPayment(this, update);
        } else if (callData.equals("PAY_WALLET") || callData.equals("PAY_FREE")) {
            orderBotHandler.processWalletPayment(this, update);
        } else if (callData.equals("PAY_CANCEL")) {
            sessionService.clearSession(chatId);
            try {
                this.execute(new org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage(String.valueOf(chatId), (int) messageId));
            } catch (Exception ignored) {}
            try {
                org.telegram.telegrambots.meta.api.methods.send.SendMessage message = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
                message.setChatId(String.valueOf(chatId));
                message.setText("❌ Đã hủy thao tác.");
                this.execute(message);
            } catch (Exception ignored) {}
        } else if (callData.equals("WALLET_DEPOSIT")) {
            walletBotHandler.handleDepositRequest(this, chatId);
        } else if (callData.equals("VOUCHER_INPUT")) {
            orderBotHandler.handleVoucherRequest(this, chatId);
        } else if (callData.startsWith("CONFIRM_ORD_")) {
            orderBotHandler.handleOrderConfirmation(this, update, callData);
        } else if (callData.startsWith("CANCEL_ORD_")) {
            orderBotHandler.handleOrderCancellation(this, update, callData);
        }
    }
}
