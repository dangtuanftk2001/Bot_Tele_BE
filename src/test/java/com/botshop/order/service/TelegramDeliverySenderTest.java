package com.botshop.order.service;

import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Message;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TelegramDeliverySenderTest {

    @Mock
    private TelegramMessageGateway gateway;

    private TelegramSendResult ok(int messageId) {
        Message message = new Message();
        message.setMessageId(messageId);
        return TelegramSendResult.ok(message);
    }

    @Test
    @DisplayName("Nội dung ngắn: gửi 1 tin HTML kèm header/footer")
    void sendDelivery_shortContent_shouldSendSingleHtmlMessage() {
        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(ok(10));
        TelegramDeliverySender sender = new TelegramDeliverySender(gateway);

        TelegramDeliverySender.Result result = sender.sendDelivery(123L, "<code>abc</code>");

        assertTrue(result.success());
        assertEquals(10L, result.lastMessageId());
        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(gateway, times(1)).sendMessage(captor.capture());
        assertEquals("HTML", captor.getValue().getParseMode());
        assertTrue(captor.getValue().getText().startsWith(TelegramDeliverySender.HEADER));
    }

    @Test
    @DisplayName("Giao hàng thành công kèm dòng cuối: emoji + Support + tele admin + zalo đã cấu hình")
    void sendDelivery_withSupportContacts_shouldAppendSupportTeleAndZaloFooter() {
        com.botshop.bot.BotMessageSender messageSender = mock(com.botshop.bot.BotMessageSender.class);
        when(messageSender.resolveSupportTelegramDisplay()).thenReturn("@my_admin");
        when(messageSender.resolveSupportZaloDisplay()).thenReturn("0912345678");
        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(ok(12));

        TelegramDeliverySender sender = new TelegramDeliverySender(gateway, messageSender);
        TelegramDeliverySender.Result result = sender.sendDelivery(123L, "<code>user|pass</code>");

        assertTrue(result.success());
        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(gateway, times(1)).sendMessage(captor.capture());
        String sentText = captor.getValue().getText();
        assertTrue(sentText.endsWith(
                "\n<i>Cảm ơn bạn đã mua hàng tại Shop!</i>\n"
                        + "[e:6257917132961483195] <b>Support:</b> @my_admin • [e:6075384682193626639] Zalo: 0912345678"));
    }

    @Test
    @DisplayName("Telegram báo can't parse entities: tự gửi lại dạng plain text đã bỏ tag và unescape")
    void sendDelivery_parseError_shouldFallbackToPlainText() {
        when(gateway.sendMessage(any(SendMessage.class)))
                .thenReturn(TelegramSendResult.fail(400, "Bad Request: can't parse entities: unsupported start tag"))
                .thenReturn(ok(11));
        TelegramDeliverySender sender = new TelegramDeliverySender(gateway);

        TelegramDeliverySender.Result result = sender.sendDelivery(123L, "<code>Pass&lt;xyz&gt;&amp;1</code>");

        assertTrue(result.success());
        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(gateway, times(2)).sendMessage(captor.capture());
        SendMessage plain = captor.getAllValues().get(1);
        assertNull(plain.getParseMode());
        assertTrue(plain.getText().contains("Pass<xyz>&1"));
        assertFalse(plain.getText().contains("<code>"));
    }

    @Test
    @DisplayName("Lỗi không phải định dạng (bot bị chặn): trả thất bại để Outbox retry, không fallback")
    void sendDelivery_nonFormatError_shouldFailWithoutFallback() {
        when(gateway.sendMessage(any(SendMessage.class)))
                .thenReturn(TelegramSendResult.fail(403, "Forbidden: bot was blocked by the user"));
        TelegramDeliverySender sender = new TelegramDeliverySender(gateway);

        TelegramDeliverySender.Result result = sender.sendDelivery(123L, "abc");

        assertFalse(result.success());
        assertTrue(result.error().contains("blocked"));
        assertFalse(result.uncertain(), "403 là chắc chắn chưa gửi");
        verify(gateway, times(1)).sendMessage(any(SendMessage.class));
    }

    @Test
    @DisplayName("Lỗi mạng/timeout hoặc 5xx: đánh dấu uncertain (Telegram có thể đã giao tin)")
    void sendDelivery_networkOrServerError_shouldBeUncertain() {
        TelegramDeliverySender sender = new TelegramDeliverySender(gateway);

        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(TelegramSendResult.fail(null, "Read timed out"));
        TelegramDeliverySender.Result timeout = sender.sendDelivery(123L, "abc");

        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(TelegramSendResult.fail(502, "Bad Gateway"));
        TelegramDeliverySender.Result serverError = sender.sendDelivery(123L, "abc");

        assertFalse(timeout.success());
        assertTrue(timeout.uncertain());
        assertTrue(serverError.uncertain());
    }

    @Test
    @DisplayName("429 và bot chưa chạy: chắc chắn chưa gửi, không uncertain")
    void sendDelivery_rateLimitedOrBotDown_shouldNotBeUncertain() {
        TelegramDeliverySender sender = new TelegramDeliverySender(gateway);

        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(TelegramSendResult.fail(429, "Too Many Requests"));
        assertFalse(sender.sendDelivery(123L, "abc").uncertain());

        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(TelegramSendResult.botNotAvailable("down"));
        assertFalse(sender.sendDelivery(123L, "abc").uncertain());
    }

    @Test
    @DisplayName("Dòng đơn dài hơn giới hạn: tách thành phần plain text, mọi tin đều <= 4096 ký tự")
    void buildParts_veryLongLine_shouldBeSentAsPlainChunks() {
        TelegramDeliverySender sender = new TelegramDeliverySender(gateway);
        String longCookie = "<code>" + "x".repeat(9000) + "</code>";
        String content = "📦 <b>Cookie</b>\n" + longCookie + "\n• <b>Ghi chú:</b> ok";

        List<TelegramDeliverySender.Part> parts = sender.buildParts(TelegramDeliverySender.HEADER, content, TelegramDeliverySender.FOOTER);

        assertTrue(parts.stream().anyMatch(p -> !p.html()));
        parts.stream().filter(TelegramDeliverySender.Part::html)
                .forEach(p -> assertTrue(p.text().length() <= 4096));

        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(ok(1));
        assertTrue(sender.sendDelivery(1L, content).success());
        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(gateway, atLeast(3)).sendMessage(captor.capture());
        captor.getAllValues().forEach(m -> assertTrue(m.getText().length() <= 4096));
    }

    @Test
    @DisplayName("Guard được hỏi trước MỖI phần nội dung (lease luôn còn hiệu lực khi gửi)")
    void sendDelivery_shouldCheckGuardBeforeEveryPart() {
        TelegramDeliverySender sender = new TelegramDeliverySender(gateway);
        String content = "📦 <b>Cookie</b>\n" + "x".repeat(9000) + "\n• <b>Ghi chú:</b> ok";
        int partCount = sender.buildParts(TelegramDeliverySender.HEADER, content, TelegramDeliverySender.FOOTER).size();
        assertTrue(partCount > 1, "Kịch bản phải có nhiều phần mới kiểm được heartbeat");

        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(ok(1));
        java.util.concurrent.atomic.AtomicInteger guardCalls = new java.util.concurrent.atomic.AtomicInteger();

        TelegramDeliverySender.Result result = sender.sendDelivery(1L, content, () -> {
            guardCalls.incrementAndGet();
            return true;
        });

        assertTrue(result.success());
        assertEquals(partCount, guardCalls.get());
    }

    @Test
    @DisplayName("Mất lease giữa chừng: dừng gửi ngay, báo uncertain, không gửi thêm tin nào")
    void sendDelivery_whenLeaseLost_shouldStopAndReportUncertain() {
        TelegramDeliverySender sender = new TelegramDeliverySender(gateway);
        String content = "📦 <b>Cookie</b>\n" + "x".repeat(9000) + "\n• <b>Ghi chú:</b> ok";
        when(gateway.sendMessage(any(SendMessage.class))).thenReturn(ok(1));

        // Còn quyền ở phần đầu, mất quyền từ phần thứ hai
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        TelegramDeliverySender.Result result = sender.sendDelivery(1L, content,
                () -> calls.incrementAndGet() == 1);

        assertFalse(result.success());
        assertTrue(result.uncertain(), "Mất lease = không biết phần còn lại có tới khách không");
        verify(gateway, times(1)).sendMessage(any(SendMessage.class));
    }

    @Test
    @DisplayName("Mất lease ngay từ phần đầu: không gửi tin nào cho khách")
    void sendDelivery_whenLeaseLostUpfront_shouldSendNothing() {
        TelegramDeliverySender sender = new TelegramDeliverySender(gateway);

        TelegramDeliverySender.Result result = sender.sendDelivery(1L, "<code>abc</code>", () -> false);

        assertFalse(result.success());
        assertTrue(result.uncertain());
        assertNull(result.lastMessageId());
        verifyNoInteractions(gateway);
    }
}
