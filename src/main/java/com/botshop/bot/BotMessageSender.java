package com.botshop.bot;

import java.math.BigDecimal;

import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.bots.AbsSender;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import java.util.ArrayList;
import java.util.List;
import com.botshop.order.entity.OrderTable;

@Component
public class BotMessageSender {

    private final BotConfig botConfig;

    public BotMessageSender(BotConfig botConfig) {
        this.botConfig = botConfig;
    }

    public Integer sendMessageToUser(AbsSender sender, long chatId, String textToSend) {
        return sendMessageWithMarkup(sender, chatId, textToSend, null);
    }

    public Integer sendMessageWithMarkup(AbsSender sender, long chatId, String textToSend, InlineKeyboardMarkup markup) {
        SendMessage message = new SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(textToSend);
        message.setParseMode("Markdown");
        if (markup != null) {
            message.setReplyMarkup(markup);
        }

        try {
            org.telegram.telegrambots.meta.api.objects.Message sent = sender.execute(message);
            return sent != null ? sent.getMessageId() : null;
        } catch (TelegramApiException e) {
            // Fallback: thử gửi lại không có Markdown nếu parse fail
            try {
                SendMessage fallback = new SendMessage();
                fallback.setChatId(String.valueOf(chatId));
                fallback.setText(textToSend.replaceAll("[*`_]", ""));
                if (markup != null) {
                    fallback.setReplyMarkup(markup);
                }
                org.telegram.telegrambots.meta.api.objects.Message fallbackSent = sender.execute(fallback);
                return fallbackSent != null ? fallbackSent.getMessageId() : null;
            } catch (TelegramApiException ex) {
                System.err.println("Lỗi khi gửi tin nhắn Telegram: " + ex.getMessage());
                return null;
            }
        }
    }

    public void editMessage(AbsSender sender, long chatId, long messageId, String text, InlineKeyboardMarkup markup) {
        EditMessageText message = new EditMessageText();
        message.setChatId(String.valueOf(chatId));
        message.setMessageId((int) messageId);
        message.setText(text);
        message.setParseMode("Markdown");
        if (markup != null) {
            message.setReplyMarkup(markup);
        }

        try {
            sender.execute(message);
        } catch (TelegramApiException e) {
            System.err.println("Lỗi sửa tin nhắn: " + e.getMessage());
        }
    }

    public void editMessageReplyMarkup(AbsSender sender, long chatId, int messageId, InlineKeyboardMarkup markup) {
        org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageReplyMarkup edit = 
            new org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageReplyMarkup();
        edit.setChatId(String.valueOf(chatId));
        edit.setMessageId(messageId);
        edit.setReplyMarkup(markup);

        try {
            sender.execute(edit);
        } catch (TelegramApiException e) {
            System.err.println("Lỗi sửa reply markup tin nhắn: " + e.getMessage());
        }
    }

    public void deleteMessage(AbsSender sender, long chatId, int messageId) {
        org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage deleteMessage = 
            new org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage(String.valueOf(chatId), messageId);
        try {
            sender.execute(deleteMessage);
        } catch (TelegramApiException e) {
            System.err.println("Lỗi xóa tin nhắn Telegram: " + e.getMessage());
        }
    }

    // Gửi ảnh QR Code (Sử dụng API miễn phí của vietqr.io)
    public Integer sendVietQR(AbsSender sender, long chatId, String bankName, String accNum, String accName, BigDecimal amount,
            String content, String caption, InlineKeyboardMarkup markup) {
        try {
            String encodedContent = java.net.URLEncoder.encode(content,
                    java.nio.charset.StandardCharsets.UTF_8.toString());
            String encodedAccName = java.net.URLEncoder.encode(accName,
                    java.nio.charset.StandardCharsets.UTF_8.toString());

            String qrUrl = "https://img.vietqr.io/image/" + bankName + "-" + accNum + "-compact2.png?amount="
                    + amount.toPlainString() + "&addInfo=" + encodedContent + "&accountName=" + encodedAccName;

            SendPhoto sendPhoto = new SendPhoto();
            sendPhoto.setChatId(String.valueOf(chatId));
            sendPhoto.setPhoto(new InputFile(qrUrl));
            sendPhoto.setCaption(caption);
            sendPhoto.setParseMode("Markdown");
            if (markup != null) {
                sendPhoto.setReplyMarkup(markup);
            }
            org.telegram.telegrambots.meta.api.objects.Message sent = sender.execute(sendPhoto);
            return sent != null ? sent.getMessageId() : null;
        } catch (Exception e) {
            System.err.println("Lỗi tạo/gửi ảnh QR, chuyển về gửi text: " + e.getMessage());
            return sendMessageToUser(sender, chatId, caption
                    + "\n\n_(⚠️ Không thể tải ảnh mã QR lúc này, bạn vui lòng copy thủ công số tài khoản ở trên nhé)_");
        }
    }

    public void notifyAdminNewOrder(AbsSender sender, OrderTable order) {
        Long adminId = botConfig.getAdminChatId();
        if (adminId != null && adminId != 0) {
            String adminMsg = "🔔 **ĐƠN HÀNG MỚI**\n\n" + "Mã đơn: `" + order.getOrderCode() + "`\n" + "Khách hàng: "
                    + order.getCustomer().getFirstName() + " (@" + order.getCustomer().getUsername() + ")\n"
                    + "Tổng tiền: **" + order.getTotalAmount() + "đ**\n" + "Phương thức: " + order.getPaymentMethod()
                    + "\n" + "Loại giao hàng: " + order.getDeliveryMode();

            InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
            List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();
            List<InlineKeyboardButton> row1 = new ArrayList<>();

            InlineKeyboardButton confirmBtn = new InlineKeyboardButton();
            confirmBtn.setText("✅ Xác nhận đã thanh toán");
            confirmBtn.setCallbackData("CONFIRM_ORD_" + order.getOrderCode());
            row1.add(confirmBtn);

            rowsInline.add(row1);
            markupInline.setKeyboard(rowsInline);

            SendMessage message = new SendMessage();
            message.setChatId(String.valueOf(botConfig.getAdminChatId()));
            message.setText(adminMsg);
            message.setParseMode("Markdown");
            message.setReplyMarkup(markupInline);

            try {
                sender.execute(message);
            } catch (TelegramApiException e) {
                System.err.println("Lỗi gửi thông báo cho admin: " + e.getMessage());
            }
        }
    }
}
