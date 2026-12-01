package com.botshop.bot.handlers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.bot.CustomInlineKeyboardButton;
import com.botshop.bot.MenuBuilder;
import com.botshop.bot.SessionState;
import com.botshop.bot.UserSession;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.wallet.service.DepositCodeGenerationException;
import com.botshop.wallet.service.DepositRequestCoordinator;
import com.botshop.wallet.service.WalletService;

@Component
public class WalletBotHandler {

    private final WalletService walletService;
    private final DepositRequestCoordinator depositRequestCoordinator;
    private final BotSessionService sessionService;
    private final TelegramCustomerRepository customerRepository;
    private final PaymentConfigRepository paymentConfigRepository;
    private final BotMessageSender messageSender;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.botshop.crypto.service.UsdtPaymentService usdtPaymentService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.botshop.bot.i18n.BotLocaleService localeService;

    private boolean isEn(long chatId) {
        return localeService != null && localeService.isEnglish(chatId);
    }

    private String formatBalance(long chatId, BigDecimal balance) {
        if (localeService != null) {
            return localeService.formatBalance(chatId, balance);
        }
        return String.format("%,d", balance != null ? balance.longValue() : 0L) + "đ";
    }

    public WalletBotHandler(WalletService walletService, DepositRequestCoordinator depositRequestCoordinator,
            BotSessionService sessionService,
            TelegramCustomerRepository customerRepository, PaymentConfigRepository paymentConfigRepository,
            BotMessageSender messageSender) {
        this.walletService = walletService;
        this.depositRequestCoordinator = depositRequestCoordinator;
        this.sessionService = sessionService;
        this.customerRepository = customerRepository;
        this.paymentConfigRepository = paymentConfigRepository;
        this.messageSender = messageSender;
    }

    public void sendWalletInfo(AbsSender sender, long chatId) {
        boolean en = isEn(chatId);
        BigDecimal balance = walletService.getBalance(chatId);
        String formattedBalance = formatBalance(chatId, balance);

        String text = en
                ? MenuBuilder.emojiTag(MenuBuilder.EMOJI_WALLET) + " **YOUR WALLET**\n\n"
                        + "Current balance: **" + formattedBalance + "**\n\n"
                        + "Top up your wallet for faster instant checkout."
                : MenuBuilder.emojiTag(MenuBuilder.EMOJI_WALLET) + " **VÍ CỦA BẠN**\n\n"
                        + "Số dư hiện tại: **" + formattedBalance + "**\n\n"
                        + "Bạn có thể nạp thêm tiền vào ví để mua hàng nhanh chóng hơn.";

        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();
        List<InlineKeyboardButton> row1 = new ArrayList<>();
        CustomInlineKeyboardButton depositButton = new CustomInlineKeyboardButton();
        depositButton.setText(en ? "Deposit to Wallet" : "Nạp tiền vào ví");
        depositButton.setCallbackData("WALLET_DEPOSIT");
        depositButton.setIconCustomEmojiId(MenuBotHandler.EMOJI_DEPOSIT);
        row1.add(depositButton);
        rowsInline.add(row1);
        markupInline.setKeyboard(rowsInline);

        SendMessage message = new SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(text);
        message.setParseMode("Markdown");
        message.setReplyMarkup(markupInline);

        try {
            sender.execute(message);
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            System.err.println("Lỗi gửi thông tin ví: " + e.getMessage());
        }
    }

    public void handleDepositRequest(AbsSender sender, long chatId) {
        boolean en = isEn(chatId);
        if (usdtPaymentService != null && usdtPaymentService.getActiveConfig().hasAnyReadyNetwork()) {
            BigDecimal balance = walletService.getBalance(chatId);
            if (balance == null) balance = BigDecimal.ZERO;
            String balStr = formatBalance(chatId, balance);
            String text = en
                    ? MenuBuilder.emojiTag(MenuBuilder.EMOJI_DEPOSIT) + " **DEPOSIT TO WALLET**\n\n"
                            + "💰 Current balance: **" + balStr + "**\n\n"
                            + "Choose a deposit method:"
                    : MenuBuilder.emojiTag(MenuBuilder.EMOJI_DEPOSIT) + " **NẠP TIỀN VÀO VÍ**\n\n"
                            + "💰 Số dư hiện tại: **" + balStr + "**\n\n"
                            + "Chọn phương thức nạp tiền:";

            InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
            List<List<InlineKeyboardButton>> rows = new ArrayList<>();
            InlineKeyboardButton usdtBtn = new InlineKeyboardButton();
            usdtBtn.setText(en ? "💎 Deposit USDT (BEP20 / TRON / Binance)" : "💎 Nạp USDT (BEP20 / TRON / Binance)");
            usdtBtn.setCallbackData(UsdtBotHandler.DEPOSIT_METHOD_USDT);

            InlineKeyboardButton bankBtn = MenuBuilder.emojiButton(
                    en ? "Bank Transfer (VND QR)" : "Chuyển khoản ngân hàng (VietQR)",
                    UsdtBotHandler.DEPOSIT_METHOD_BANK,
                    MenuBuilder.EMOJI_BANK_TRANSFER);

            if (en) {
                rows.add(List.of(usdtBtn));
                rows.add(List.of(bankBtn));
            } else {
                rows.add(List.of(bankBtn));
                rows.add(List.of(usdtBtn));
            }
            rows.add(List.of(MenuBuilder.emojiButton(en ? "Cancel" : "Hủy", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));
            markup.setKeyboard(rows);

            messageSender.sendMessageWithMarkup(sender, chatId, text, markup);
            return;
        }
        handleBankDepositRequest(sender, chatId);
    }

    public void handleBankDepositRequest(AbsSender sender, long chatId) {
        boolean en = isEn(chatId);
        UserSession session = sessionService.getSession(chatId);
        session.setState(SessionState.AWAITING_DEPOSIT_AMOUNT);
        sessionService.updateSession(chatId, session);

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(List.of(List.of(
                MenuBuilder.emojiButton(en ? "Cancel" : "Hủy", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)
        )));
        messageSender.sendMessageWithMarkup(sender, chatId, en
                ? "Please enter the VND amount to deposit (e.g. `50000`):"
                : "Vui lòng nhập số tiền bạn muốn nạp (Ví dụ: `50000`):", markup);
    }

    public void handleDepositInput(AbsSender sender, long chatId, String messageText, UserSession session, Update update) {
        try {
            BigDecimal amount = new BigDecimal(messageText.trim());
            if (amount.stripTrailingZeros().scale() > 0) {
                messageSender.sendMessageToUser(sender, chatId, "Số tiền nạp phải là số đồng nguyên (VD: 50000).");
                return;
            }
            if (amount.compareTo(BigDecimal.valueOf(10000)) < 0) {
                messageSender.sendMessageToUser(sender, chatId, "Số tiền nạp tối thiểu là 10,000đ.");
                return;
            }

            customerRepository.findByTelegramId(chatId).orElseGet(() -> {
                TelegramCustomer newCustomer = new TelegramCustomer();
                newCustomer.setTelegramId(chatId);
                newCustomer.setFirstName(update.getMessage().getFrom().getFirstName());
                newCustomer.setLastName(update.getMessage().getFrom().getLastName());
                newCustomer.setUsername(update.getMessage().getFrom().getUserName());
                return customerRepository.save(newCustomer);
            });

            // Mã duy nhất được bảo đảm bởi uk_wallet_tx_deposit_request_code, không phải bởi kiểm tra
            // trước khi insert (kiểm tra trước vẫn có khe hở giữa lúc đọc và lúc ghi).
            String depositCode;
            try {
                depositCode = depositRequestCoordinator.createDepositRequestWithNewCode(chatId, amount);
            } catch (DepositCodeGenerationException e) {
                messageSender.sendMessageToUser(sender, chatId,
                        "Hệ thống đang bận, chưa tạo được mã nạp tiền. Vui lòng thử lại sau ít phút.");
                return;
            }

            // Chỉ xóa session sau khi yêu cầu nạp đã commit: xóa trước thì mọi lỗi database đều làm
            // khách mất trạng thái nhập tiền và phải bắt đầu lại từ đầu.
            sessionService.clearSession(chatId);

            com.botshop.payment.entity.PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
            String bankName = config != null ? config.getBankName() : "Chưa cấu hình";
            String bankCode = config != null ? config.getBankCode() : null;
            String accNum = config != null ? config.getAccountNumber() : "Chưa cấu hình";
            String accName = config != null ? config.getAccountHolder() : "Chưa cấu hình";

            String formattedAmount = String.format("%,d", amount.longValue());

            String safeBankName = bankName != null ? bankName.replace("_", " ").replaceAll("[*`\\[\\]]", "").trim() : "Chưa cấu hình";
            String safeAccName = accName != null ? accName.replace("_", " ").replaceAll("[*`\\[\\]]", "").trim() : "Chưa cấu hình";

            String bankInfo = MenuBuilder.emojiTag(MenuBuilder.EMOJI_PAYMENT) + " **YÊU CẦU NẠP TIỀN VÀO VÍ**\n\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_DEPOSIT) + " Số tiền cần nạp: **" + formattedAmount + "đ**\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_HISTORY) + " Mã nạp tiền: `" + depositCode + "`\n\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_BANK_TRANSFER) + " **THÔNG TIN CHUYỂN KHOẢN:**\n"
                    + "• Ngân hàng: **" + safeBankName + "**\n"
                    + "• Số TK: `" + accNum + "`\n"
                    + "• Chủ TK: **" + safeAccName + "**\n"
                    + "• Số tiền: `" + amount.longValue() + "`\n"
                    + "• Nội dung CK: `" + depositCode + "`\n\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_NOTIFY) + " **LƯU Ý:** Bạn BẮT BUỘC phải ghi đúng nội dung chuyển khoản là `"
                    + depositCode + "` để hệ thống tự động cộng tiền vào ví trong 1-3 phút.";

            messageSender.deleteMessage(sender, chatId, update.getMessage().getMessageId() - 1);

            messageSender.sendVietQR(sender, chatId, bankName, bankCode, accNum, accName, amount, depositCode, bankInfo, null);

        } catch (NumberFormatException e) {
            messageSender.sendMessageToUser(sender, chatId, "Vui lòng chỉ nhập số hợp lệ (VD: 50000).");
        }
    }
}
