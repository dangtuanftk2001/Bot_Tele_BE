package com.botshop.bot;

import com.botshop.bot.handlers.MenuBotHandler;
import com.botshop.bot.handlers.OrderBotHandler;
import com.botshop.bot.handlers.OrderHistoryBotHandler;
import com.botshop.bot.handlers.ProductBotHandler;
import com.botshop.bot.handlers.WalletBotHandler;
import com.botshop.customer.service.CustomerService;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.telegram.telegrambots.meta.api.methods.BotApiMethod;
import org.telegram.telegrambots.meta.api.methods.ParseMode;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

import java.io.Serializable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EmojiAwareBotInstanceFactoryTest {

    private static final String EMOJI_ID = "5368324170671202286";
    private static final String SECOND_EMOJI_ID = "5368324170671202287";
    private static final String EMOJI_HTML =
            "<tg-emoji emoji-id=\"" + EMOJI_ID + "\">⭐</tg-emoji>";

    @Test
    void plainTextEscapesHtmlAndKeepsInvalidShortcode() throws Exception {
        RecordingBot bot = new RecordingBot();
        SendMessage request = message("A < B & \"C\" [e:" + EMOJI_ID + "] [e:123]", null);

        bot.execute(request);

        assertThat(bot.attempts()).containsExactly(new Attempt(
                SendMessage.class,
                "A &lt; B &amp; &quot;C&quot; " + EMOJI_HTML + " [e:123]",
                ParseMode.HTML));
        assertThat(request.getText()).isEqualTo("A < B & \"C\" [e:" + EMOJI_ID + "] [e:123]");
        assertThat(request.getParseMode()).isNull();
    }

    @Test
    void messageWithoutValidShortcodePassesThroughUnchanged() throws Exception {
        RecordingBot bot = new RecordingBot();
        SendMessage request = message("Giữ nguyên [e:123] <tag>", "Markdown");

        bot.execute(request);

        assertThat(bot.attempts()).containsExactly(new Attempt(
                SendMessage.class, "Giữ nguyên [e:123] <tag>", "Markdown"));
        assertThat(request.getText()).isEqualTo("Giữ nguyên [e:123] <tag>");
        assertThat(request.getParseMode()).isEqualTo("Markdown");
    }

    @Test
    void legacyMarkdownKeepsFormattingAndProtectsCodeSpans() throws Exception {
        RecordingBot bot = new RecordingBot();
        String source = "**Sale [e:" + EMOJI_ID + "]** _now_ `key [e:"
                + SECOND_EMOJI_ID + "]` ~~150,000đ~~ and *bold*";
        SendMessage request = message(source, "Markdown");

        bot.execute(request);

        assertThat(bot.attempts()).containsExactly(new Attempt(
                SendMessage.class,
                "<b>Sale " + EMOJI_HTML + "</b> <i>now</i> <code>key [e:"
                        + SECOND_EMOJI_ID + "]</code> <s>150,000đ</s> and <b>bold</b>",
                ParseMode.HTML));
        assertThat(request.getText()).isEqualTo(source);
        assertThat(request.getParseMode()).isEqualTo("Markdown");
    }

    @Test
    void intrawordUnderscoresInTelegramUsernameAreNotConvertedToItalic() throws Exception {
        RecordingBot bot = new RecordingBot();
        String source = "[e:" + EMOJI_ID + "] *Hỗ trợ:* @dt_shop_admin và _chữ nghiêng_";
        SendMessage request = message(source, "Markdown");

        bot.execute(request);

        assertThat(bot.attempts()).containsExactly(new Attempt(
                SendMessage.class,
                EMOJI_HTML + " <b>Hỗ trợ:</b> @dt_shop_admin và <i>chữ nghiêng</i>",
                ParseMode.HTML));
    }

    @Test
    void unbalancedMarkdownDelimiterIsRenderedAsOrdinaryText() throws Exception {
        RecordingBot bot = new RecordingBot();
        SendMessage request = message("*Sale [e:" + EMOJI_ID + "]", "Markdown");

        bot.execute(request);

        assertThat(bot.attempts().get(0).text()).isEqualTo("*Sale " + EMOJI_HTML);
    }

    @Test
    void htmlIsNotDoubleEscapedAndCodePreAndAttributesAreProtected() throws Exception {
        RecordingBot bot = new RecordingBot();
        String source = "<b title=\"[e:" + SECOND_EMOJI_ID + "]\">[e:" + EMOJI_ID
                + "] &amp;</b><code>[e:" + SECOND_EMOJI_ID + "]</code>"
                + "<pre>[e:" + SECOND_EMOJI_ID + "]</pre>";
        SendMessage request = message(source, "HTML");

        bot.execute(request);

        assertThat(bot.attempts()).containsExactly(new Attempt(
                SendMessage.class,
                "<b title=\"[e:" + SECOND_EMOJI_ID + "]\">" + EMOJI_HTML
                        + " &amp;</b><code>[e:" + SECOND_EMOJI_ID + "]</code>"
                        + "<pre>[e:" + SECOND_EMOJI_ID + "]</pre>",
                ParseMode.HTML));
        assertThat(request.getText()).isEqualTo(source);
    }

    @Test
    void editMessageTextUsesTheSameCentralInterceptor() throws Exception {
        RecordingBot bot = new RecordingBot();
        EditMessageText request = new EditMessageText();
        request.setChatId("1");
        request.setMessageId(2);
        request.setText("Edit [e:" + EMOJI_ID + "]");
        request.setParseMode(null);

        bot.execute(request);

        assertThat(bot.attempts()).containsExactly(new Attempt(
                EditMessageText.class, "Edit " + EMOJI_HTML, ParseMode.HTML));
        assertThat(request.getText()).isEqualTo("Edit [e:" + EMOJI_ID + "]");
        assertThat(request.getParseMode()).isNull();
    }

    @Test
    void telegram400EntityRejectionRetriesOnceWithUnicodeAndOriginalParseMode() throws Exception {
        RecordingBot bot = new RecordingBot();
        bot.failNext(requestFailure(400, "Bad Request: can't parse entities: unsupported start tag tg-emoji"));
        String source = "**Sale [e:" + EMOJI_ID + "]** `keep [e:" + SECOND_EMOJI_ID + "]`";
        SendMessage request = message(source, "Markdown");

        bot.execute(request);

        assertThat(bot.attempts()).containsExactly(
                new Attempt(SendMessage.class,
                        "<b>Sale " + EMOJI_HTML + "</b> <code>keep [e:"
                                + SECOND_EMOJI_ID + "]</code>", ParseMode.HTML),
                new Attempt(SendMessage.class,
                        "**Sale ⭐** `keep [e:" + SECOND_EMOJI_ID + "]`", "Markdown"));
        assertThat(request.getText()).isEqualTo(source);
        assertThat(request.getParseMode()).isEqualTo("Markdown");
    }

    @Test
    void timeoutRateLimitAndServerErrorsAreNeverRetried() {
        List<TelegramApiException> failures = List.of(
                new TelegramApiException("Read timed out"),
                requestFailure(429, "Too Many Requests: retry after 30"),
                requestFailure(500, "Internal Server Error"));

        for (TelegramApiException failure : failures) {
            RecordingBot bot = new RecordingBot();
            bot.failNext(failure);
            SendMessage request = message("A [e:" + EMOJI_ID + "]", "HTML");

            assertThatThrownBy(() -> bot.execute(request)).isSameAs(failure);
            assertThat(bot.attempts()).hasSize(1);
            assertThat(request.getText()).isEqualTo("A [e:" + EMOJI_ID + "]");
            assertThat(request.getParseMode()).isEqualTo("HTML");
        }
    }

    @Test
    void buttonCustomEmojiRejectionRetriesOnceWithoutIconCustomEmojiIdAndRestoresMarkup() throws Exception {
        RecordingBot bot = new RecordingBot();
        bot.failNext(requestFailure(400, "Bad Request: BUTTON_ICON_INVALID"));

        org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup markup =
                new org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup();
        CustomInlineKeyboardButton btn = MenuBuilder.emojiButton("Danh mục", "START_MENU", "5312361253610475399");
        btn.setStyle("success");
        markup.setKeyboard(List.of(List.of(btn)));

        SendMessage request = message("Chào mừng!", "Markdown");
        request.setReplyMarkup(markup);

        bot.execute(request);

        assertThat(bot.attempts()).hasSize(2);
        assertThat(bot.buttonEmojiIds()).containsExactly("5312361253610475399", null);
        // Markup gốc vẫn được phục hồi nguyên vẹn sau khi gửi
        CustomInlineKeyboardButton restored = (CustomInlineKeyboardButton)
                ((org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup) request.getReplyMarkup())
                        .getKeyboard().get(0).get(0);
        assertThat(restored.getIconCustomEmojiId()).isEqualTo("5312361253610475399");
        assertThat(restored.getStyle()).isEqualTo("success");
    }

    @Test
    void replyKeyboardCustomEmojiRejectionRetriesOnceWithoutIconCustomEmojiIdAndRestoresMarkup() throws Exception {
        RecordingBot bot = new RecordingBot();
        bot.failNext(requestFailure(400, "Bad Request: BUTTON_ICON_INVALID"));

        org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup markup =
                new org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup();
        org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow row =
                new org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow();
        CustomKeyboardButton btn = new CustomKeyboardButton("Danh mục");
        btn.setIconCustomEmojiId("5312361253610475399");
        row.add(btn);
        markup.setKeyboard(List.of(row));

        SendMessage request = message("Menu thao tác nhanh", "Markdown");
        request.setReplyMarkup(markup);

        bot.execute(request);

        assertThat(bot.attempts()).hasSize(2);
        assertThat(bot.buttonEmojiIds()).containsExactly("5312361253610475399", null);
        CustomKeyboardButton restored = (CustomKeyboardButton)
                ((org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup) request.getReplyMarkup())
                        .getKeyboard().get(0).get(0);
        assertThat(restored.getIconCustomEmojiId()).isEqualTo("5312361253610475399");
    }

    @Test
    void unrelatedTelegram400IsNotRetried() {
        TelegramApiRequestException failure = requestFailure(400, "Bad Request: chat not found");
        RecordingBot bot = new RecordingBot();
        bot.failNext(failure);
        SendMessage request = message("A [e:" + EMOJI_ID + "]", null);

        assertThatThrownBy(() -> bot.execute(request)).isSameAs(failure);

        assertThat(bot.attempts()).hasSize(1);
        assertThat(request.getText()).isEqualTo("A [e:" + EMOJI_ID + "]");
        assertThat(request.getParseMode()).isNull();
    }

    @Test
    void springResolvesTheEmojiAwareFactoryAsPrimaryWithoutAmbiguity() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            registerDependencies(context);
            context.register(BotInstanceFactory.class, EmojiAwareBotInstanceFactory.class);
            context.refresh();

            assertThat(context.getBeansOfType(BotInstanceFactory.class)).hasSize(2);
            BotInstanceFactory selected = context.getBean(BotInstanceFactory.class);
            assertThat(selected).isInstanceOf(EmojiAwareBotInstanceFactory.class);
            assertThat(selected.createBot("123:TEST", "test_bot"))
                    .isInstanceOf(EmojiAwareBotInstanceFactory.EmojiAwareBot.class);
        }
    }

    @Test
    void sendPhotoKeepsTheLibraryFinalOverloadOutsideTheInterceptor() throws Exception {
        assertThat(EmojiAwareBotInstanceFactory.EmojiAwareBot.class
                .getMethod("execute", SendPhoto.class)
                .getDeclaringClass())
                .isNotEqualTo(EmojiAwareBotInstanceFactory.EmojiAwareBot.class);
    }

    private static SendMessage message(String text, String parseMode) {
        SendMessage request = new SendMessage();
        request.setChatId("1");
        request.setText(text);
        request.setParseMode(parseMode);
        return request;
    }

    private static TelegramApiRequestException requestFailure(int code, String response) {
        TelegramApiRequestException failure = mock(TelegramApiRequestException.class);
        when(failure.getErrorCode()).thenReturn(code);
        when(failure.getApiResponse()).thenReturn(response);
        return failure;
    }

    private static void registerDependencies(AnnotationConfigApplicationContext context) {
        context.getBeanFactory().registerSingleton("botConfigDependency", mock(BotConfig.class));
        context.getBeanFactory().registerSingleton("sessionServiceDependency", mock(BotSessionService.class));
        context.getBeanFactory().registerSingleton("menuHandlerDependency", mock(MenuBotHandler.class));
        context.getBeanFactory().registerSingleton("productHandlerDependency", mock(ProductBotHandler.class));
        context.getBeanFactory().registerSingleton("orderHandlerDependency", mock(OrderBotHandler.class));
        context.getBeanFactory().registerSingleton("walletHandlerDependency", mock(WalletBotHandler.class));
        context.getBeanFactory().registerSingleton(
                "orderHistoryHandlerDependency", mock(OrderHistoryBotHandler.class));
        context.getBeanFactory().registerSingleton("customerServiceDependency", mock(CustomerService.class));
    }

    private record Attempt(Class<?> methodType, String text, String parseMode) {
    }

    private static final class RecordingBot extends EmojiAwareBotInstanceFactory.EmojiAwareBot {

        private final List<Attempt> attempts = new ArrayList<>();
        private final List<String> buttonEmojiIds = new ArrayList<>();
        private final Deque<TelegramApiException> failures = new ArrayDeque<>();

        private RecordingBot() {
            super(BotInstanceFactory.botOptions(), "123:TEST", "test_bot",
                    null, null, null, null, null, null, null, null);
        }

        private List<Attempt> attempts() {
            return attempts;
        }

        private List<String> buttonEmojiIds() {
            return buttonEmojiIds;
        }

        private void failNext(TelegramApiException failure) {
            failures.addLast(failure);
        }

        @Override
        protected <T extends Serializable, Method extends BotApiMethod<T>> T executeOnce(Method method)
                throws TelegramApiException {
            if (method instanceof SendMessage sendMessage) {
                attempts.add(new Attempt(method.getClass(), sendMessage.getText(), sendMessage.getParseMode()));
                if (sendMessage.getReplyMarkup() instanceof org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup m
                        && m.getKeyboard() != null && !m.getKeyboard().isEmpty() && !m.getKeyboard().get(0).isEmpty()
                        && m.getKeyboard().get(0).get(0) instanceof CustomInlineKeyboardButton custom) {
                    buttonEmojiIds.add(custom.getIconCustomEmojiId());
                } else if (sendMessage.getReplyMarkup() instanceof org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup r
                        && r.getKeyboard() != null && !r.getKeyboard().isEmpty() && !r.getKeyboard().get(0).isEmpty()
                        && r.getKeyboard().get(0).get(0) instanceof CustomKeyboardButton custom) {
                    buttonEmojiIds.add(custom.getIconCustomEmojiId());
                }
            } else if (method instanceof EditMessageText editMessageText) {
                attempts.add(new Attempt(method.getClass(), editMessageText.getText(), editMessageText.getParseMode()));
            }
            if (!failures.isEmpty()) {
                throw failures.removeFirst();
            }
            return null;
        }
    }
}
