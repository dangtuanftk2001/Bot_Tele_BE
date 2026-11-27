package com.botshop.bot;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.payment.qr.PaymentQrImageProvider;
import com.botshop.payment.qr.QrImage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import com.botshop.user.User;
import com.botshop.user.UserRepository;

@Component
@Slf4j
public class BotMessageSender {

    private final BotConfig botConfig;
    private final UserRepository userRepository;
    private final TelegramMessageGateway telegramGateway;
    private final PaymentQrImageProvider paymentQrImageProvider;

    public BotMessageSender(BotConfig botConfig, UserRepository userRepository,
            @Lazy TelegramMessageGateway telegramGateway,
            PaymentQrImageProvider paymentQrImageProvider) {
        this.botConfig = botConfig;
        this.userRepository = userRepository;
        this.telegramGateway = telegramGateway;
        this.paymentQrImageProvider = paymentQrImageProvider;
    }

    public InlineKeyboardMarkup buildAdminContactKeyboard() {
        if (userRepository == null) {
            return null;
        }
        List<User> supportAdmins = userRepository.findByIsActiveTrueAndIsSupportContactTrueOrderByIdAsc();
        if (supportAdmins == null || supportAdmins.isEmpty()) {
            return null;
        }

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();

        for (User admin : supportAdmins) {
            String name = (admin.getFullName() != null && !admin.getFullName().isBlank()) ? admin.getFullName()
                    : admin.getUsername();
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
                String zaloUrl = zaloVal.startsWith("http") ? zaloVal
                        : "https://zalo.me/" + zaloVal.replaceAll("[^0-9]", "");
                InlineKeyboardButton zaloBtn = new InlineKeyboardButton();
                zaloBtn.setText("💬 Zalo " + name);
                zaloBtn.setUrl(zaloUrl);
                row.add(zaloBtn);
            }

            if (!row.isEmpty()) {
                rows.add(row);
            }
        }

        if (rows.isEmpty()) {
            return null;
        }
        markup.setKeyboard(rows);
        return markup;
    }

    public Integer sendMessageToUser(long chatId, String textToSend) {
        return sendMessageWithMarkup(chatId, textToSend, null);
    }

    public Integer sendMessageToUser(AbsSender sender, long chatId, String textToSend) {
        return sendMessageWithMarkup(sender, chatId, textToSend, null);
    }

    public Integer sendMessageWithMarkup(long chatId, String textToSend, InlineKeyboardMarkup markup) {
        SendMessage message = new SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(textToSend);
        message.setParseMode("Markdown");
        if (markup != null) {
            message.setReplyMarkup(markup);
        }

        TelegramSendResult result = telegramGateway.sendMessage(message);
        if (result.isSuccess() && result.getMessage() != null) {
            return result.getMessage().getMessageId();
        }

        // Fallback: retry without Markdown
        SendMessage fallback = new SendMessage();
        fallback.setChatId(String.valueOf(chatId));
        fallback.setText(textToSend.replaceAll("[*`_]", ""));
        if (markup != null) {
            fallback.setReplyMarkup(markup);
        }
        TelegramSendResult fallbackResult = telegramGateway.sendMessage(fallback);
        return (fallbackResult.isSuccess() && fallbackResult.getMessage() != null)
                ? fallbackResult.getMessage().getMessageId()
                : null;
    }

    public Integer sendMessageWithMarkup(AbsSender sender, long chatId, String textToSend,
            InlineKeyboardMarkup markup) {
        if (sender == null) {
            return sendMessageWithMarkup(chatId, textToSend, markup);
        }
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
            if (sender != null) {
                sender.execute(message);
            } else {
                telegramGateway.editMessageText(message);
            }
        } catch (TelegramApiException e) {
            String errMsg = e.getMessage() != null ? e.getMessage().toLowerCase() : "";
            if (sender != null && !errMsg.contains("message is not modified")) {
                log.warn("Sửa tin nhắn Markdown bị Telegram từ chối (chatId={}, messageId={}): {}. Fallback plain text.",
                        chatId, messageId, e.getMessage());
                message.setParseMode(null);
                try {
                    sender.execute(message);
                    return;
                } catch (TelegramApiException e2) {
                    System.err.println("Lỗi sửa tin nhắn (fallback): " + e2.getMessage());
                    return;
                }
            }
            System.err.println("Lỗi sửa tin nhắn: " + e.getMessage());
        }
    }

    public void editMessageReplyMarkup(AbsSender sender, long chatId, int messageId, InlineKeyboardMarkup markup) {
        org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageReplyMarkup edit = new org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageReplyMarkup();
        edit.setChatId(String.valueOf(chatId));
        edit.setMessageId(messageId);
        edit.setReplyMarkup(markup);

        try {
            if (sender != null) {
                sender.execute(edit);
            } else {
                telegramGateway.execute(edit);
            }
        } catch (Exception e) {
            System.err.println("Lỗi sửa reply markup tin nhắn: " + e.getMessage());
        }
    }

    public void deleteMessage(AbsSender sender, long chatId, int messageId) {
        org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage deleteMessage = new org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage(
                String.valueOf(chatId), messageId);
        try {
            if (sender != null) {
                sender.execute(deleteMessage);
            } else {
                telegramGateway.deleteMessage(deleteMessage);
            }
        } catch (Exception e) {
            System.err.println("Lỗi xóa tin nhắn Telegram: " + e.getMessage());
        }
    }

    public Integer sendVietQR(AbsSender sender, long chatId, String bankName, String bankCode,
            String accNum, String accName,
            BigDecimal amount,
            String content, String caption, InlineKeyboardMarkup markup) {
        long totalStartedAt = System.nanoTime();
        long imageReadyAt = 0L;
        String bankId = bankCode != null && !bankCode.isBlank() ? bankCode : bankName;
        try {
            QrImage qrImage = paymentQrImageProvider.generate(bankId, accNum, accName, amount, content);
            imageReadyAt = System.nanoTime();

            SendPhoto sendPhoto = new SendPhoto();
            sendPhoto.setChatId(String.valueOf(chatId));
            sendPhoto.setPhoto(new InputFile(new ByteArrayInputStream(qrImage.content()), qrImage.fileName()));
            sendPhoto.setCaption(caption);
            sendPhoto.setParseMode("Markdown");
            if (markup != null) {
                sendPhoto.setReplyMarkup(markup);
            }
            if (sender != null) {
                org.telegram.telegrambots.meta.api.objects.Message sent = sender.execute(sendPhoto);
                logQrSuccess(bankId, totalStartedAt, imageReadyAt);
                return sent != null ? sent.getMessageId() : null;
            } else {
                TelegramSendResult result = telegramGateway.sendPhoto(sendPhoto);
                if (!result.isSuccess()) {
                    throw new IllegalStateException("Telegram rejected VietQR image: " + result.getStatus());
                }
                logQrSuccess(bankId, totalStartedAt, imageReadyAt);
                return result.getMessage() != null ? result.getMessage().getMessageId() : null;
            }
        } catch (Exception e) {
            log.warn("Unable to create/send VietQR image for bank {}; totalDurationMs={}; falling back to text: {}",
                    bankId, elapsedMillis(totalStartedAt), e.getMessage());
            return sendMessageToUser(sender, chatId, caption
                    + "\n\n_(⚠️ Không thể tải ảnh mã QR lúc này, bạn vui lòng copy thủ công số tài khoản ở trên nhé)_");
        }
    }

    private void logQrSuccess(String bankId, long totalStartedAt, long imageReadyAt) {
        long completedAt = System.nanoTime();
        log.info("VietQR photo sent: bankId={}, prepareMs={}, telegramUploadMs={}, totalMs={}",
                bankId,
                java.time.Duration.ofNanos(imageReadyAt - totalStartedAt).toMillis(),
                java.time.Duration.ofNanos(completedAt - imageReadyAt).toMillis(),
                java.time.Duration.ofNanos(completedAt - totalStartedAt).toMillis());
    }

    private static long elapsedMillis(long startedAt) {
        return java.time.Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
    }

}
