package com.botshop.order.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.MenuBuilder;
import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Gửi nội dung bàn giao (Telegram HTML) cho khách, chịu được nội dung dài và lỗi parse entities:
 * - Chia nhỏ theo dòng để không vượt giới hạn 4096 ký tự của Telegram.
 * - Dòng đơn quá dài (cookie, token...) được gửi dạng plain text thay vì nhồi vào chunk HTML.
 * - Nếu Telegram từ chối HTML (parse entities / message too long) thì tự gửi lại dạng plain text.
 */
@Slf4j
@Component
public class TelegramDeliverySender {

    // uncertain=true: lỗi mạng/timeout/5xx, Telegram có thể đã giao tin dù không trả messageId
    public record Result(boolean success, Long lastMessageId, String error, boolean uncertain) {
        public Result(boolean success, Long lastMessageId, String error) {
            this(success, lastMessageId, error, false);
        }
    }

    record Part(String text, boolean html) {}

    static final String HEADER = "🎉 <b>GIAO HÀNG THÀNH CÔNG!</b>\n\n";
    static final String FOOTER = "\n<i>Cảm ơn bạn đã mua hàng tại Shop!</i>";
    static final int SINGLE_MESSAGE_LIMIT = 3900;
    static final int HTML_CHUNK_LIMIT = 3800;
    static final int PLAIN_CHUNK_LIMIT = 4000;

    private final TelegramMessageGateway telegramGateway;
    private final BotMessageSender messageSender;

    public TelegramDeliverySender(TelegramMessageGateway telegramGateway) {
        this(telegramGateway, null);
    }

    // @Lazy: Gateway -> BotRuntimeManager -> BotInstanceFactory -> OrderHistoryBotHandler -> sender (tránh vòng phụ thuộc)
    @Autowired
    public TelegramDeliverySender(
            @Lazy TelegramMessageGateway telegramGateway,
            @Autowired(required = false) @Lazy BotMessageSender messageSender) {
        this.telegramGateway = telegramGateway;
        this.messageSender = messageSender;
    }

    /**
     * Được gọi trước mỗi phần nội dung để giữ quyền gửi. Trả false = bản ghi đã bị worker khác cướp,
     * phải dừng gửi ngay lập tức.
     */
    @FunctionalInterface
    public interface SendGuard {
        boolean stillOwned();

        SendGuard ALWAYS = () -> true;
    }

    /** Gửi nội dung bàn giao kèm header/footer mặc định. */
    public Result sendDelivery(Long chatId, String credentialContent) {
        return sendDelivery(chatId, credentialContent, SendGuard.ALWAYS);
    }

    /** Gửi nội dung bàn giao, kiểm tra quyền sở hữu trước từng phần (dùng bởi DeliveryOutboxWorker). */
    public Result sendDelivery(Long chatId, String credentialContent, SendGuard guard) {
        return send(chatId, HEADER, credentialContent, buildFooter(), guard);
    }

    String buildFooter() {
        if (messageSender == null) {
            return FOOTER;
        }
        String tele = messageSender.resolveSupportTelegramDisplay();
        String zalo = messageSender.resolveSupportZaloDisplay();
        boolean hasTele = tele != null && !tele.isBlank();
        boolean hasZalo = zalo != null && !zalo.isBlank();
        if (!hasTele && !hasZalo) {
            return FOOTER;
        }
        StringBuilder sb = new StringBuilder(FOOTER).append("\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_SUPPORT)).append(" <b>Support:</b> ");
        if (hasTele) {
            sb.append(DeliveryContentBuilder.escapeHtml(tele));
        }
        if (hasZalo) {
            if (hasTele) {
                sb.append(" • ");
            }
            sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_ZALO)).append(" Zalo: ")
                    .append(DeliveryContentBuilder.escapeHtml(zalo));
        }
        return sb.toString();
    }

    /** Gửi nội dung HTML tùy ý (không kèm header/footer giao hàng). */
    public Result sendHtml(Long chatId, String html) {
        return send(chatId, "", html, "", SendGuard.ALWAYS);
    }

    private Result send(Long chatId, String header, String body, String footer, SendGuard guard) {
        Long lastMessageId = null;
        for (Part part : buildParts(header, body, footer)) {
            if (!guard.stillOwned()) {
                // Mất lease giữa chừng: không biết phần còn lại có tới khách không, và worker mới
                // có thể đang gửi song song -> dừng ngay, báo uncertain để chặn hoàn 100%.
                log.warn("Mất quyền gửi cho chat {} giữa chừng, dừng để tránh gửi trùng credential", chatId);
                return new Result(false, lastMessageId, "Mất lease khi đang gửi", true);
            }
            String plainText = part.text();
            if (part.html()) {
                TelegramSendResult result = sendMessage(chatId, part.text(), true);
                if (result.isSuccess()) {
                    lastMessageId = messageIdOf(result, lastMessageId);
                    continue;
                }
                if (!isFormatError(result)) {
                    return failure(lastMessageId, result);
                }
                log.warn("Telegram từ chối HTML cho chat {} ({}), chuyển sang gửi plain text", chatId, result.getErrorMessage());
                plainText = htmlToPlain(part.text());
            }

            for (String plain : splitPlain(plainText)) {
                TelegramSendResult result = sendMessage(chatId, plain, false);
                if (!result.isSuccess()) {
                    return failure(lastMessageId, result);
                }
                lastMessageId = messageIdOf(result, lastMessageId);
            }
        }
        return new Result(true, lastMessageId, null);
    }

    private Result failure(Long lastMessageId, TelegramSendResult result) {
        boolean uncertain = result.getStatus() == TelegramSendResult.Status.NETWORK_ERROR
                || result.getStatus() == TelegramSendResult.Status.SERVER_ERROR;
        return new Result(false, lastMessageId, "Telegram send error: " + result.getErrorMessage(), uncertain);
    }

    private TelegramSendResult sendMessage(Long chatId, String text, boolean html) {
        SendMessage.SendMessageBuilder builder = SendMessage.builder()
                .chatId(chatId.toString())
                .text(text);
        if (html) {
            builder.parseMode("HTML");
        }
        return telegramGateway.sendMessage(builder.build());
    }

    private Long messageIdOf(TelegramSendResult result, Long fallback) {
        return result.getMessage() != null ? Long.valueOf(result.getMessage().getMessageId()) : fallback;
    }

    private boolean isFormatError(TelegramSendResult result) {
        String msg = result.getErrorMessage() != null ? result.getErrorMessage().toLowerCase(Locale.ROOT) : "";
        return msg.contains("can't parse entities") || msg.contains("message is too long");
    }

    List<Part> buildParts(String header, String body, String footer) {
        String content = body != null ? body : "";
        String full = header + content + footer;
        if (full.isBlank()) {
            return List.of();
        }
        if (full.length() <= SINGLE_MESSAGE_LIMIT) {
            return List.of(new Part(full, true));
        }

        List<Part> parts = new ArrayList<>();
        StringBuilder chunk = new StringBuilder(header);

        for (String line : content.split("\n", -1)) {
            if (line.length() > HTML_CHUNK_LIMIT) {
                // Dòng quá dài: chốt chunk hiện tại rồi gửi dòng này dạng plain text
                if (!chunk.isEmpty()) {
                    parts.add(new Part(chunk.toString(), true));
                    chunk = new StringBuilder();
                }
                parts.add(new Part(htmlToPlain(line), false));
                continue;
            }
            if (chunk.length() + line.length() + 1 > HTML_CHUNK_LIMIT) {
                parts.add(new Part(chunk.toString(), true));
                chunk = new StringBuilder();
            }
            if (!chunk.isEmpty()) {
                chunk.append("\n");
            }
            chunk.append(line);
        }

        if (!chunk.isEmpty() && chunk.length() + footer.length() <= SINGLE_MESSAGE_LIMIT) {
            chunk.append(footer);
            parts.add(new Part(chunk.toString(), true));
        } else {
            if (!chunk.isEmpty()) {
                parts.add(new Part(chunk.toString(), true));
            }
            if (!footer.isBlank()) {
                parts.add(new Part(footer.trim(), true));
            }
        }
        // Loại bỏ phần rỗng (Telegram không cho gửi text trống)
        parts.removeIf(p -> p.text().isBlank());
        return parts;
    }

    static String htmlToPlain(String html) {
        if (html == null) return "";
        return html.replaceAll("</?(b|i|code|pre)>", "")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }

    static List<String> splitPlain(String text) {
        List<String> result = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + PLAIN_CHUNK_LIMIT, text.length());
            // Không cắt giữa cặp surrogate (emoji)
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) {
                end--;
            }
            String piece = text.substring(start, end);
            if (!piece.isBlank()) {
                result.add(piece);
            }
            start = end;
        }
        return result;
    }
}
