package com.botshop.bot;

import com.botshop.bot.handlers.AdminGroupCommandHandler;
import com.botshop.bot.handlers.BuffTokenBotHandler;
import com.botshop.bot.handlers.MenuBotHandler;
import com.botshop.bot.handlers.OrderBotHandler;
import com.botshop.bot.handlers.OrderHistoryBotHandler;
import com.botshop.bot.handlers.ProductBotHandler;
import com.botshop.bot.handlers.QuangTrucRenewalBotHandler;
import com.botshop.bot.handlers.WalletBotHandler;
import com.botshop.customer.service.CustomerService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.bots.DefaultBotOptions;
import org.telegram.telegrambots.meta.api.methods.BotApiMethod;
import org.telegram.telegrambots.meta.api.methods.ParseMode;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Factory chính cho bot runtime, bổ sung việc render custom emoji ở một biên duy nhất.
 */
@Component
@Primary
public class EmojiAwareBotInstanceFactory extends BotInstanceFactory {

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

    @Autowired(required = false)
    private com.botshop.bot.handlers.UsdtBotHandler usdtBotHandler;

    public EmojiAwareBotInstanceFactory(
            BotConfig botConfig,
            BotSessionService sessionService,
            MenuBotHandler menuBotHandler,
            ProductBotHandler productBotHandler,
            OrderBotHandler orderBotHandler,
            WalletBotHandler walletBotHandler,
            OrderHistoryBotHandler orderHistoryBotHandler,
            CustomerService customerService) {
        this(botConfig, sessionService, menuBotHandler, productBotHandler, orderBotHandler,
                walletBotHandler, orderHistoryBotHandler, customerService, null, null, null);
    }

    public EmojiAwareBotInstanceFactory(
            BotConfig botConfig,
            BotSessionService sessionService,
            MenuBotHandler menuBotHandler,
            ProductBotHandler productBotHandler,
            OrderBotHandler orderBotHandler,
            WalletBotHandler walletBotHandler,
            OrderHistoryBotHandler orderHistoryBotHandler,
            CustomerService customerService,
            BuffTokenBotHandler buffTokenBotHandler) {
        this(botConfig, sessionService, menuBotHandler, productBotHandler, orderBotHandler,
                walletBotHandler, orderHistoryBotHandler, customerService, buffTokenBotHandler, null, null);
    }

    @Autowired
    public EmojiAwareBotInstanceFactory(
            BotConfig botConfig,
            BotSessionService sessionService,
            MenuBotHandler menuBotHandler,
            ProductBotHandler productBotHandler,
            OrderBotHandler orderBotHandler,
            WalletBotHandler walletBotHandler,
            OrderHistoryBotHandler orderHistoryBotHandler,
            CustomerService customerService,
            @Autowired(required = false) BuffTokenBotHandler buffTokenBotHandler,
            @Autowired(required = false) QuangTrucRenewalBotHandler quangTrucRenewalBotHandler,
            @Autowired(required = false) AdminGroupCommandHandler adminGroupCommandHandler) {
        super(botConfig, sessionService, menuBotHandler, productBotHandler, orderBotHandler,
                walletBotHandler, orderHistoryBotHandler, customerService, buffTokenBotHandler,
                quangTrucRenewalBotHandler, adminGroupCommandHandler);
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
    public BotShopTelegramBot createBot(String plainToken, String botUsername) {
        EmojiAwareBot bot = new EmojiAwareBot(
                BotInstanceFactory.botOptions(),
                plainToken,
                botUsername,
                botConfig,
                sessionService,
                menuBotHandler,
                productBotHandler,
                orderBotHandler,
                walletBotHandler,
                orderHistoryBotHandler,
                customerService,
                buffTokenBotHandler,
                quangTrucRenewalBotHandler,
                adminGroupCommandHandler
        );
        bot.setUsdtBotHandler(usdtBotHandler);
        return bot;
    }

    public static org.telegram.telegrambots.meta.api.objects.Message executePhoto(
            BotShopTelegramBot bot,
            org.telegram.telegrambots.meta.api.methods.send.SendPhoto sendPhoto)
            throws TelegramApiException {
        if (bot instanceof EmojiAwareBot emojiAwareBot) {
            return emojiAwareBot.executePhotoWithEmoji(sendPhoto);
        }
        return bot.execute(sendPhoto);
    }

    static class EmojiAwareBot extends BotShopTelegramBot {

        EmojiAwareBot(
                DefaultBotOptions options,
                String botToken,
                String botUsername,
                BotConfig botConfig,
                BotSessionService sessionService,
                MenuBotHandler menuBotHandler,
                ProductBotHandler productBotHandler,
                OrderBotHandler orderBotHandler,
                WalletBotHandler walletBotHandler,
                OrderHistoryBotHandler orderHistoryBotHandler,
                CustomerService customerService) {
            this(options, botToken, botUsername, botConfig, sessionService, menuBotHandler,
                    productBotHandler, orderBotHandler, walletBotHandler, orderHistoryBotHandler,
                    customerService, null, null, null);
        }

        EmojiAwareBot(
                DefaultBotOptions options,
                String botToken,
                String botUsername,
                BotConfig botConfig,
                BotSessionService sessionService,
                MenuBotHandler menuBotHandler,
                ProductBotHandler productBotHandler,
                OrderBotHandler orderBotHandler,
                WalletBotHandler walletBotHandler,
                OrderHistoryBotHandler orderHistoryBotHandler,
                CustomerService customerService,
                BuffTokenBotHandler buffTokenBotHandler,
                QuangTrucRenewalBotHandler quangTrucRenewalBotHandler,
                AdminGroupCommandHandler adminGroupCommandHandler) {
            super(options, botToken, botUsername, botConfig, sessionService, menuBotHandler,
                    productBotHandler, orderBotHandler, walletBotHandler, orderHistoryBotHandler,
                    customerService, buffTokenBotHandler, quangTrucRenewalBotHandler, adminGroupCommandHandler);
        }

        @Override
        public <T extends Serializable, Method extends BotApiMethod<T>> T execute(Method method)
                throws TelegramApiException {
            TextRequest textRequest = TextRequest.from(method);
            if (textRequest == null) {
                return executeOnce(method);
            }

            String originalText = textRequest.text();
            String originalParseMode = textRequest.parseMode();
            EmojiRenderer.RenderedText rendered = EmojiRenderer.render(originalText, originalParseMode);
            if (rendered == null) {
                return executeWithButtonEmojiFallback(method);
            }

            textRequest.setText(rendered.html());
            textRequest.setParseMode(ParseMode.HTML);
            try {
                try {
                    return executeWithButtonEmojiFallback(method);
                } catch (TelegramApiException firstFailure) {
                    if (!isEmojiEntityRejection(firstFailure)) {
                        throw firstFailure;
                    }
                    textRequest.setText(rendered.unicodeFallback());
                    textRequest.setParseMode(originalParseMode);
                    return executeWithButtonEmojiFallback(method);
                }
            } finally {
                // Handler có thể tái sử dụng request; tuyệt đối không để lộ payload tạm thời.
                textRequest.setText(originalText);
                textRequest.setParseMode(originalParseMode);
            }
        }

        private <T extends Serializable, Method extends BotApiMethod<T>> T executeWithButtonEmojiFallback(Method method)
                throws TelegramApiException {
            try {
                return executeOnce(method);
            } catch (TelegramApiException failure) {
                if (!isButtonIconRejection(failure)) {
                    throw failure;
                }
                InlineKeyboardMarkup originalInline = extractInlineMarkup(method);
                if (hasButtonCustomEmoji(originalInline)) {
                    setInlineMarkup(method, stripButtonCustomEmojis(originalInline));
                    try {
                        return executeOnce(method);
                    } finally {
                        setInlineMarkup(method, originalInline);
                    }
                }
                ReplyKeyboardMarkup originalReply = extractReplyMarkup(method);
                if (hasReplyButtonCustomEmoji(originalReply)) {
                    SendMessage sendMessage = (SendMessage) method;
                    sendMessage.setReplyMarkup(stripReplyButtonCustomEmojis(originalReply));
                    try {
                        return executeOnce(method);
                    } finally {
                        sendMessage.setReplyMarkup(originalReply);
                    }
                }
                throw failure;
            }
        }

        protected <T extends Serializable, Method extends BotApiMethod<T>> T executeOnce(Method method)
                throws TelegramApiException {
            return super.execute(method);
        }

        /**
         * DefaultAbsSender.execute(SendPhoto) là final nên không override trực tiếp được;
         * gọi helper này ở biên gateway để caption chứa [e:ID] cũng được render custom emoji.
         */
        public org.telegram.telegrambots.meta.api.objects.Message executePhotoWithEmoji(
                org.telegram.telegrambots.meta.api.methods.send.SendPhoto sendPhoto)
                throws TelegramApiException {
            if (sendPhoto == null || sendPhoto.getCaption() == null) {
                return executePhotoWithButtonEmojiFallback(sendPhoto);
            }
            String originalCaption = sendPhoto.getCaption();
            String originalParseMode = sendPhoto.getParseMode();
            EmojiRenderer.RenderedText rendered = EmojiRenderer.render(originalCaption, originalParseMode);
            if (rendered == null) {
                return executePhotoWithButtonEmojiFallback(sendPhoto);
            }

            sendPhoto.setCaption(rendered.html());
            sendPhoto.setParseMode(ParseMode.HTML);
            try {
                try {
                    return executePhotoWithButtonEmojiFallback(sendPhoto);
                } catch (TelegramApiException firstFailure) {
                    if (!isEmojiEntityRejection(firstFailure)) {
                        throw firstFailure;
                    }
                    sendPhoto.setCaption(rendered.unicodeFallback());
                    sendPhoto.setParseMode(originalParseMode);
                    return executePhotoWithButtonEmojiFallback(sendPhoto);
                }
            } finally {
                sendPhoto.setCaption(originalCaption);
                sendPhoto.setParseMode(originalParseMode);
            }
        }

        private org.telegram.telegrambots.meta.api.objects.Message executePhotoWithButtonEmojiFallback(
                org.telegram.telegrambots.meta.api.methods.send.SendPhoto sendPhoto)
                throws TelegramApiException {
            try {
                return super.execute(sendPhoto);
            } catch (TelegramApiException failure) {
                InlineKeyboardMarkup originalMarkup = (sendPhoto != null && sendPhoto.getReplyMarkup() instanceof InlineKeyboardMarkup m)
                        ? m : null;
                if (!isButtonIconRejection(failure) || !hasButtonCustomEmoji(originalMarkup)) {
                    throw failure;
                }
                sendPhoto.setReplyMarkup(stripButtonCustomEmojis(originalMarkup));
                try {
                    return super.execute(sendPhoto);
                } finally {
                    sendPhoto.setReplyMarkup(originalMarkup);
                }
            }
        }

        static boolean isButtonIconRejection(TelegramApiException failure) {
            if (!(failure instanceof TelegramApiRequestException requestFailure)
                    || !Integer.valueOf(400).equals(requestFailure.getErrorCode())) {
                return false;
            }
            String detail = requestFailure.getApiResponse();
            if (detail == null) {
                detail = requestFailure.getMessage();
            }
            if (detail == null) {
                return false;
            }
            String normalized = detail.toLowerCase(Locale.ROOT);
            return normalized.contains("custom emoji")
                    || normalized.contains("custom_emoji")
                    || normalized.contains("emoji")
                    || normalized.contains("button_icon")
                    || normalized.contains("icon_custom_emoji")
                    || normalized.contains("document_invalid")
                    || normalized.contains("document invalid")
                    || normalized.contains("reply markup");
        }

        private static ReplyKeyboardMarkup extractReplyMarkup(BotApiMethod<?> method) {
            if (method instanceof SendMessage sendMessage
                    && sendMessage.getReplyMarkup() instanceof ReplyKeyboardMarkup reply) {
                return reply;
            }
            return null;
        }

        private static boolean hasReplyButtonCustomEmoji(ReplyKeyboardMarkup markup) {
            if (markup == null || markup.getKeyboard() == null) {
                return false;
            }
            for (KeyboardRow row : markup.getKeyboard()) {
                if (row == null) continue;
                for (KeyboardButton btn : row) {
                    if (btn instanceof CustomKeyboardButton custom
                            && custom.getIconCustomEmojiId() != null
                            && !custom.getIconCustomEmojiId().isBlank()) {
                        return true;
                    }
                }
            }
            return false;
        }

        private static ReplyKeyboardMarkup stripReplyButtonCustomEmojis(ReplyKeyboardMarkup original) {
            List<KeyboardRow> clonedRows = new ArrayList<>();
            for (KeyboardRow row : original.getKeyboard()) {
                KeyboardRow clonedRow = new KeyboardRow();
                for (KeyboardButton btn : row) {
                    if (btn instanceof CustomKeyboardButton custom) {
                        CustomKeyboardButton copy = new CustomKeyboardButton(custom.getText());
                        copy.setStyle(custom.getStyle());
                        copy.setIconCustomEmojiId(null);
                        clonedRow.add(copy);
                    } else {
                        clonedRow.add(btn);
                    }
                }
                clonedRows.add(clonedRow);
            }
            ReplyKeyboardMarkup stripped = new ReplyKeyboardMarkup();
            stripped.setResizeKeyboard(original.getResizeKeyboard());
            stripped.setOneTimeKeyboard(original.getOneTimeKeyboard());
            stripped.setSelective(original.getSelective());
            stripped.setKeyboard(clonedRows);
            return stripped;
        }

        private static InlineKeyboardMarkup extractInlineMarkup(BotApiMethod<?> method) {
            if (method instanceof SendMessage sendMessage) {
                ReplyKeyboard markup = sendMessage.getReplyMarkup();
                return markup instanceof InlineKeyboardMarkup inline ? inline : null;
            }
            if (method instanceof EditMessageText editMessageText) {
                return editMessageText.getReplyMarkup();
            }
            return null;
        }

        private static void setInlineMarkup(BotApiMethod<?> method, InlineKeyboardMarkup markup) {
            if (method instanceof SendMessage sendMessage) {
                sendMessage.setReplyMarkup(markup);
            } else if (method instanceof EditMessageText editMessageText) {
                editMessageText.setReplyMarkup(markup);
            }
        }

        private static boolean hasButtonCustomEmoji(InlineKeyboardMarkup markup) {
            if (markup == null || markup.getKeyboard() == null) {
                return false;
            }
            for (List<InlineKeyboardButton> row : markup.getKeyboard()) {
                if (row == null) continue;
                for (InlineKeyboardButton btn : row) {
                    if (btn instanceof CustomInlineKeyboardButton custom
                            && custom.getIconCustomEmojiId() != null
                            && !custom.getIconCustomEmojiId().isBlank()) {
                        return true;
                    }
                }
            }
            return false;
        }

        private static InlineKeyboardMarkup stripButtonCustomEmojis(InlineKeyboardMarkup original) {
            List<List<InlineKeyboardButton>> clonedRows = new ArrayList<>();
            for (List<InlineKeyboardButton> row : original.getKeyboard()) {
                List<InlineKeyboardButton> clonedRow = new ArrayList<>();
                for (InlineKeyboardButton btn : row) {
                    if (btn instanceof CustomInlineKeyboardButton custom) {
                        CustomInlineKeyboardButton copy = new CustomInlineKeyboardButton();
                        copy.setText(custom.getText());
                        copy.setCallbackData(custom.getCallbackData());
                        copy.setUrl(custom.getUrl());
                        copy.setStyle(custom.getStyle());
                        copy.setIconCustomEmojiId(null);
                        clonedRow.add(copy);
                    } else {
                        clonedRow.add(btn);
                    }
                }
                clonedRows.add(clonedRow);
            }
            InlineKeyboardMarkup stripped = new InlineKeyboardMarkup();
            stripped.setKeyboard(clonedRows);
            return stripped;
        }

        static boolean isEmojiEntityRejection(TelegramApiException failure) {
            if (!(failure instanceof TelegramApiRequestException requestFailure)
                    || !Integer.valueOf(400).equals(requestFailure.getErrorCode())) {
                return false;
            }

            String detail = requestFailure.getApiResponse();
            if (detail == null) {
                detail = requestFailure.getMessage();
            }
            if (detail == null) {
                return false;
            }

            String normalized = detail.toLowerCase(Locale.ROOT);
            return normalized.contains("custom emoji")
                    || normalized.contains("custom_emoji")
                    || normalized.contains("emoji-id")
                    || normalized.contains("emoji id")
                    || normalized.contains("can't parse entities")
                    || normalized.contains("cannot parse entities")
                    || normalized.contains("unsupported start tag")
                    || normalized.contains("unsupported end tag")
                    || normalized.contains("can't find end tag")
                    || normalized.contains("cannot find end tag");
        }
    }

    private interface TextRequest {

        String text();

        String parseMode();

        void setText(String text);

        void setParseMode(String parseMode);

        static TextRequest from(BotApiMethod<?> method) {
            if (method instanceof SendMessage sendMessage) {
                return new TextRequest() {
                    @Override
                    public String text() {
                        return sendMessage.getText();
                    }

                    @Override
                    public String parseMode() {
                        return sendMessage.getParseMode();
                    }

                    @Override
                    public void setText(String text) {
                        sendMessage.setText(text);
                    }

                    @Override
                    public void setParseMode(String parseMode) {
                        sendMessage.setParseMode(parseMode);
                    }
                };
            }
            if (method instanceof EditMessageText editMessageText) {
                return new TextRequest() {
                    @Override
                    public String text() {
                        return editMessageText.getText();
                    }

                    @Override
                    public String parseMode() {
                        return editMessageText.getParseMode();
                    }

                    @Override
                    public void setText(String text) {
                        editMessageText.setText(text);
                    }

                    @Override
                    public void setParseMode(String parseMode) {
                        editMessageText.setParseMode(parseMode);
                    }
                };
            }
            return null;
        }
    }

    static final class EmojiRenderer {

        private static final Pattern SHORTCODE = Pattern.compile("\\[e:(\\d{10,25})]");
        private static final String FALLBACK_EMOJI = "⭐";

        private EmojiRenderer() {
        }

        static RenderedText render(String source, String parseMode) {
            if (source == null) {
                return null;
            }

            TransformResult transformed;
            String fallback;
            if (parseMode == null || parseMode.isBlank()) {
                transformed = renderPlain(source);
                fallback = replacePlainWithUnicode(source);
            } else if (ParseMode.MARKDOWN.equalsIgnoreCase(parseMode)) {
                RenderBuffer output = new RenderBuffer();
                renderMarkdownRange(source, 0, source.length(), output);
                transformed = new TransformResult(output.text.toString(), output.replaced);
                fallback = replaceMarkdownWithUnicode(source);
            } else if (ParseMode.HTML.equalsIgnoreCase(parseMode)) {
                transformed = transformHtml(source, true);
                fallback = transformHtml(source, false).text();
            } else {
                // Phạm vi đã duyệt chỉ gồm plain, legacy Markdown và HTML.
                return null;
            }

            if (!transformed.replaced()) {
                return null;
            }
            return new RenderedText(transformed.text(), fallback);
        }

        private static TransformResult renderPlain(String source) {
            RenderBuffer output = new RenderBuffer();
            appendEmojiText(source, 0, source.length(), output, true, true);
            return new TransformResult(output.text.toString(), output.replaced);
        }

        private static String replacePlainWithUnicode(String source) {
            RenderBuffer output = new RenderBuffer();
            appendEmojiText(source, 0, source.length(), output, false, false);
            return output.text.toString();
        }

        private static TransformResult transformHtml(String source, boolean customEmoji) {
            RenderBuffer output = new RenderBuffer();
            int protectedDepth = 0;
            int cursor = 0;
            while (cursor < source.length()) {
                if (source.charAt(cursor) == '<') {
                    int tagEnd = findHtmlTagEnd(source, cursor);
                    if (tagEnd >= 0) {
                        String tag = source.substring(cursor, tagEnd + 1);
                        output.text.append(tag);
                        protectedDepth = updateProtectedDepth(tag, protectedDepth);
                        cursor = tagEnd + 1;
                        continue;
                    }
                }

                int nextTag = source.indexOf('<', cursor + 1);
                int textEnd = nextTag >= 0 ? nextTag : source.length();
                if (protectedDepth > 0) {
                    output.text.append(source, cursor, textEnd);
                } else {
                    appendEmojiText(source, cursor, textEnd, output, false, customEmoji);
                }
                cursor = textEnd;
            }
            return new TransformResult(output.text.toString(), output.replaced);
        }

        private static int findHtmlTagEnd(String source, int tagStart) {
            char quote = 0;
            for (int i = tagStart + 1; i < source.length(); i++) {
                char current = source.charAt(i);
                if (quote != 0) {
                    if (current == quote) {
                        quote = 0;
                    }
                } else if (current == '\'' || current == '"') {
                    quote = current;
                } else if (current == '>') {
                    return i;
                }
            }
            return -1;
        }

        private static int updateProtectedDepth(String tag, int currentDepth) {
            String body = tag.substring(1, tag.length() - 1).trim();
            if (body.isEmpty() || body.startsWith("!") || body.startsWith("?")) {
                return currentDepth;
            }

            boolean closing = body.startsWith("/");
            if (closing) {
                body = body.substring(1).stripLeading();
            }
            int nameEnd = 0;
            while (nameEnd < body.length() && Character.isLetterOrDigit(body.charAt(nameEnd))) {
                nameEnd++;
            }
            if (nameEnd == 0) {
                return currentDepth;
            }

            String tagName = body.substring(0, nameEnd).toLowerCase(Locale.ROOT);
            if (!"code".equals(tagName) && !"pre".equals(tagName)) {
                return currentDepth;
            }
            if (closing) {
                return Math.max(0, currentDepth - 1);
            }
            if (body.endsWith("/")) {
                return currentDepth;
            }
            return currentDepth + 1;
        }

        private static void renderMarkdownRange(String source, int start, int end, RenderBuffer output) {
            int cursor = start;
            while (cursor < end) {
                if (source.startsWith("```", cursor)) {
                    int close = source.indexOf("```", cursor + 3);
                    if (close >= 0 && close < end) {
                        output.text.append("<pre>");
                        appendEscaped(output.text, source, cursor + 3, close);
                        output.text.append("</pre>");
                        cursor = close + 3;
                        continue;
                    }
                }
                if (source.charAt(cursor) == '`') {
                    int close = source.indexOf('`', cursor + 1);
                    if (close >= 0 && close < end) {
                        output.text.append("<code>");
                        appendEscaped(output.text, source, cursor + 1, close);
                        output.text.append("</code>");
                        cursor = close + 1;
                        continue;
                    }
                }

                String delimiter = markdownDelimiterAt(source, cursor, end);
                if (delimiter != null) {
                    int close = findMarkdownClose(source, cursor + delimiter.length(), end, delimiter);
                    if (close >= 0) {
                        String htmlTag = "_".equals(delimiter) ? "i"
                                : ("~".equals(delimiter) || "~~".equals(delimiter)) ? "s"
                                : "b";
                        output.text.append('<').append(htmlTag).append('>');
                        renderMarkdownRange(source, cursor + delimiter.length(), close, output);
                        output.text.append("</").append(htmlTag).append('>');
                        cursor = close + delimiter.length();
                        continue;
                    }
                    appendEscaped(output.text, delimiter, 0, delimiter.length());
                    cursor += delimiter.length();
                    continue;
                }

                Matcher shortcode = SHORTCODE.matcher(source);
                shortcode.region(cursor, end);
                if (shortcode.lookingAt()) {
                    appendCustomEmoji(output.text, shortcode.group(1));
                    output.replaced = true;
                    cursor = shortcode.end();
                    continue;
                }

                appendEscaped(output.text, source, cursor, cursor + 1);
                cursor++;
            }
        }

        private static boolean isAsciiWordChar(char c) {
            return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
        }

        private static boolean isIntrawordUnderscore(String source, int index) {
            return index > 0 && index + 1 < source.length()
                    && isAsciiWordChar(source.charAt(index - 1))
                    && isAsciiWordChar(source.charAt(index + 1));
        }

        private static String markdownDelimiterAt(String source, int index, int end) {
            if (source.startsWith("**", index) && index + 2 <= end) {
                return "**";
            }
            if (source.startsWith("~~", index) && index + 2 <= end) {
                return "~~";
            }
            char current = source.charAt(index);
            if (current == '*') {
                return "*";
            }
            if (current == '~') {
                return "~";
            }
            if (current == '_' && !isIntrawordUnderscore(source, index)) {
                return "_";
            }
            return null;
        }

        private static int findMarkdownClose(String source, int from, int end, String delimiter) {
            int candidate = source.indexOf(delimiter, from);
            while (candidate >= 0 && candidate < end) {
                if ("*".equals(delimiter) || "~".equals(delimiter)) {
                    char ch = delimiter.charAt(0);
                    boolean belongsToDouble = (candidate > 0 && source.charAt(candidate - 1) == ch)
                            || (candidate + 1 < source.length() && source.charAt(candidate + 1) == ch);
                    if (belongsToDouble) {
                        candidate = source.indexOf(delimiter, candidate + 1);
                        continue;
                    }
                } else if ("_".equals(delimiter) && isIntrawordUnderscore(source, candidate)) {
                    candidate = source.indexOf(delimiter, candidate + 1);
                    continue;
                }
                return candidate + delimiter.length() <= end ? candidate : -1;
            }
            return -1;
        }

        private static String replaceMarkdownWithUnicode(String source) {
            RenderBuffer output = new RenderBuffer();
            int cursor = 0;
            while (cursor < source.length()) {
                String codeDelimiter = source.startsWith("```", cursor) ? "```"
                        : source.charAt(cursor) == '`' ? "`" : null;
                if (codeDelimiter != null) {
                    int close = source.indexOf(codeDelimiter, cursor + codeDelimiter.length());
                    if (close >= 0) {
                        int codeEnd = close + codeDelimiter.length();
                        output.text.append(source, cursor, codeEnd);
                        cursor = codeEnd;
                        continue;
                    }
                    output.text.append(source.charAt(cursor));
                    cursor++;
                    continue;
                }

                int nextCode = source.indexOf('`', cursor);
                int textEnd = nextCode >= 0 ? nextCode : source.length();
                appendEmojiText(source, cursor, textEnd, output, false, false);
                cursor = textEnd;
            }
            return output.text.toString();
        }

        private static void appendEmojiText(
                String source,
                int start,
                int end,
                RenderBuffer output,
                boolean escapeText,
                boolean customEmoji) {
            Matcher matcher = SHORTCODE.matcher(source);
            matcher.region(start, end);
            int cursor = start;
            while (matcher.find()) {
                appendText(output.text, source, cursor, matcher.start(), escapeText);
                if (customEmoji) {
                    appendCustomEmoji(output.text, matcher.group(1));
                } else {
                    output.text.append(FALLBACK_EMOJI);
                }
                output.replaced = true;
                cursor = matcher.end();
            }
            appendText(output.text, source, cursor, end, escapeText);
        }

        private static void appendCustomEmoji(StringBuilder output, String emojiId) {
            output.append("<tg-emoji emoji-id=\"")
                    .append(emojiId)
                    .append("\">")
                    .append(FALLBACK_EMOJI)
                    .append("</tg-emoji>");
        }

        private static void appendText(
                StringBuilder output,
                String source,
                int start,
                int end,
                boolean escapeText) {
            if (escapeText) {
                appendEscaped(output, source, start, end);
            } else {
                output.append(source, start, end);
            }
        }

        private static void appendEscaped(StringBuilder output, String source, int start, int end) {
            for (int i = start; i < end; i++) {
                switch (source.charAt(i)) {
                    case '&' -> output.append("&amp;");
                    case '<' -> output.append("&lt;");
                    case '>' -> output.append("&gt;");
                    case '"' -> output.append("&quot;");
                    case '\'' -> output.append("&#39;");
                    default -> output.append(source.charAt(i));
                }
            }
        }

        record RenderedText(String html, String unicodeFallback) {
        }

        private record TransformResult(String text, boolean replaced) {
        }

        private static final class RenderBuffer {
            private final StringBuilder text = new StringBuilder();
            private boolean replaced;
        }
    }
}
