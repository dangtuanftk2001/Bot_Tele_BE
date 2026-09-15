package com.botshop.bot.handlers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.bot.SessionState;
import com.botshop.bot.UserSession;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.wallet.service.WalletService;

@Component
public class WalletBotHandler {

    private final WalletService walletService;
    private final BotSessionService sessionService;
    private final TelegramCustomerRepository customerRepository;
    private final PaymentConfigRepository paymentConfigRepository;
    private final BotMessageSender messageSender;

    public WalletBotHandler(WalletService walletService, BotSessionService sessionService,
            TelegramCustomerRepository customerRepository, PaymentConfigRepository paymentConfigRepository,
            BotMessageSender messageSender) {
        this.walletService = walletService;
        this.sessionService = sessionService;
        this.customerRepository = customerRepository;
        this.paymentConfigRepository = paymentConfigRepository;
        this.messageSender = messageSender;
    }

    public void sendWalletInfo(AbsSender sender, long chatId) {
        BigDecimal balance = walletService.getBalance(chatId);
        String formattedBalance = String.format("%,d", balance.longValue());

        String text = "💳 **VÍ CỦA BẠN**\n\n" + "Số dư hiện tại: **" + formattedBalance + "đ**\n\n"
                + "Bạn có thể nạp thêm tiền vào ví để mua hàng nhanh chóng hơn.";

        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();
        List<InlineKeyboardButton> row1 = new ArrayList<>();
        InlineKeyboardButton depositButton = new InlineKeyboardButton();
        depositButton.setText("💵 Nạp tiền vào ví");
        depositButton.setCallbackData("WALLET_DEPOSIT");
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
        UserSession session = sessionService.getSession(chatId);
        session.setState(SessionState.AWAITING_DEPOSIT_AMOUNT);
        sessionService.updateSession(chatId, session);
        messageSender.sendMessageToUser(sender, chatId, "Vui lòng nhập số tiền bạn muốn nạp (Ví dụ: 50000):");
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

            sessionService.clearSession(chatId);

            String depositCode;
            do {
                // 12 hex (2^48): mã trùng = tiền vào ví người tạo trước, xem WalletService.referenceCodeExists
                depositCode = "NAP_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
            } while (walletService.referenceCodeExists(depositCode));

            TelegramCustomer customer = customerRepository.findByTelegramId(chatId).orElseGet(() -> {
                TelegramCustomer newCustomer = new TelegramCustomer();
                newCustomer.setTelegramId(chatId);
                newCustomer.setFirstName(update.getMessage().getFrom().getFirstName());
                newCustomer.setLastName(update.getMessage().getFrom().getLastName());
                newCustomer.setUsername(update.getMessage().getFrom().getUserName());
                return customerRepository.save(newCustomer);
            });
            walletService.createDepositRequest(chatId, amount, depositCode);

            com.botshop.payment.entity.PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
            String bankName = config != null ? config.getBankName() : "Chưa cấu hình";
            String accNum = config != null ? config.getAccountNumber() : "Chưa cấu hình";
            String accName = config != null ? config.getAccountHolder() : "Chưa cấu hình";

            String formattedAmount = String.format("%,d", amount.longValue());

            String bankInfo = "💳 **YÊU CẦU NẠP TIỀN VÀO VÍ**\n\n" + "Số tiền cần nạp: **" + formattedAmount + "đ**\n"
                    + "Mã nạp tiền: `" + depositCode + "`\n\n" + "🏦 **THÔNG TIN CHUYỂN KHOẢN:**\n" + "- Ngân hàng: "
                    + bankName + "\n" + "- Số TK: " + accNum + "\n" + "- Chủ TK: " + accName + "\n" + "- Nội dung CK: `"
                    + depositCode + "`\n\n" + "⚠️ **LƯU Ý:** Bạn BẮT BUỘC phải ghi đúng nội dung chuyển khoản là `"
                    + depositCode + "` để hệ thống tự động cộng tiền vào ví trong 1-3 phút.";

            messageSender.deleteMessage(sender, chatId, update.getMessage().getMessageId() - 1);

            messageSender.sendVietQR(sender, chatId, bankName, accNum, accName, amount, depositCode, bankInfo, null);

        } catch (NumberFormatException e) {
            messageSender.sendMessageToUser(sender, chatId, "Vui lòng chỉ nhập số hợp lệ (VD: 50000).");
        }
    }
}
