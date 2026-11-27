package com.botshop.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;

import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.payment.qr.PaymentQrImageProvider;
import com.botshop.payment.qr.QrImage;
import com.botshop.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.objects.Message;

class BotMessageSenderVietQrTest {

    private TelegramMessageGateway gateway;
    private PaymentQrImageProvider imageProvider;
    private BotMessageSender sender;

    @BeforeEach
    void setUp() {
        gateway = mock(TelegramMessageGateway.class);
        imageProvider = mock(PaymentQrImageProvider.class);
        sender = new BotMessageSender(mock(BotConfig.class), mock(UserRepository.class), gateway, imageProvider);
    }

    @Test
    void sendsUploadedImageUsingBankCode() {
        when(imageProvider.generate("MB", "0123456789", "NGUYEN VAN A",
                new BigDecimal("50000"), "ORD123"))
                .thenReturn(new QrImage(new byte[] { 1, 2, 3 }, "vietqr.png"));
        Message telegramMessage = message(77);
        when(gateway.sendPhoto(any(SendPhoto.class))).thenReturn(TelegramSendResult.ok(telegramMessage));

        Integer result = sender.sendVietQR(null, 123L, "MBBank", "MB", "0123456789",
                "NGUYEN VAN A", new BigDecimal("50000"), "ORD123", "caption", null);

        assertEquals(77, result);
        verify(imageProvider).generate("MB", "0123456789", "NGUYEN VAN A",
                new BigDecimal("50000"), "ORD123");
        ArgumentCaptor<SendPhoto> photo = ArgumentCaptor.forClass(SendPhoto.class);
        verify(gateway).sendPhoto(photo.capture());
        assertEquals("vietqr.png", photo.getValue().getPhoto().getMediaName());
    }

    @Test
    void fallsBackToTextWhenGatewayRejectsImage() {
        when(imageProvider.generate(any(), any(), any(), any(), any()))
                .thenReturn(new QrImage(new byte[] { 1 }, "vietqr.png"));
        when(gateway.sendPhoto(any(SendPhoto.class)))
                .thenReturn(TelegramSendResult.fail(400, "bad image"));
        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(TelegramSendResult.ok(message(88)));

        var markup = new org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup();
        markup.setKeyboard(java.util.List.of(java.util.List.of(
                MenuBuilder.emojiButton("Hủy đơn hàng này", "CANCEL_ORD_ORD123", MenuBuilder.EMOJI_CANCEL))));

        Integer result = sender.sendVietQR(null, 123L, "MBBank", "MB", "0123456789",
                "NGUYEN VAN A", new BigDecimal("50000"), "ORD123", "caption", markup);

        assertEquals(88, result);
        ArgumentCaptor<SendMessage> msgCaptor = ArgumentCaptor.forClass(SendMessage.class);
        verify(gateway).sendMessage(msgCaptor.capture());
        assertEquals(markup, msgCaptor.getValue().getReplyMarkup());
    }

    @Test
    void fallsBackToBankNameForLegacyConfigWithoutBankCode() {
        when(imageProvider.generate("MBBank", "0123456789", "A", new BigDecimal("1"), "DEP1"))
                .thenThrow(new IllegalStateException("download failed"));
        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(TelegramSendResult.ok(message(99)));

        Integer result = sender.sendVietQR(null, 123L, "MBBank", null, "0123456789", "A",
                new BigDecimal("1"), "DEP1", "caption", null);

        assertEquals(99, result);
        verify(imageProvider).generate("MBBank", "0123456789", "A", new BigDecimal("1"), "DEP1");
    }

    private static Message message(int id) {
        Message message = new Message();
        message.setMessageId(id);
        return message;
    }
}
