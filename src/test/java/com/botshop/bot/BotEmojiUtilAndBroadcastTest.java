package com.botshop.bot;

import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.category.entity.Category;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.product.entity.Product;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BotEmojiUtilAndBroadcastTest {

    @Mock
    private TelegramCustomerRepository customerRepository;
    @Mock
    private TelegramMessageGateway telegramGateway;

    @Test
    @DisplayName("BotEmojiUtil chuẩn hóa đúng cả Custom Emoji ID, [e:ID], Emoji thường và kế thừa từ Danh mục")
    void resolveProductMessageEmoji_handlesCustomIdUnicodeAndCategoryFallback() {
        assertEquals("5368324170671202286", BotEmojiUtil.normalizeStoredIcon("[e:5368324170671202286]"));
        assertEquals("🤖", BotEmojiUtil.normalizeStoredIcon("  🤖  "));
        assertTrue(BotEmojiUtil.isCustomEmojiId("5368324170671202286"));
        assertFalse(BotEmojiUtil.isCustomEmojiId("🤖"));

        Category museCat = new Category();
        museCat.setIconCustomEmojiId("🎵");

        Product chatGpt = Product.builder()
                .name("ChatGPT Plus")
                .iconCustomEmojiId("5368324170671202286")
                .category(museCat)
                .build();
        assertEquals("[e:5368324170671202286]", BotEmojiUtil.resolveProductMessageEmoji(chatGpt, "📦"));

        // Không đặt icon riêng trên SP -> tự kế thừa icon của danh mục Muse AI
        Product museProd = Product.builder()
                .name("Muse AI Pro")
                .category(museCat)
                .build();
        assertEquals("🎵", BotEmojiUtil.resolveProductMessageEmoji(museProd, "📦"));

        // Cả SP và danh mục đều không có -> fallback mặc định 📦
        Product plainProd = Product.builder().name("Khác").build();
        assertEquals("📦", BotEmojiUtil.resolveProductMessageEmoji(plainProd, "📦"));
    }

    @Test
    @DisplayName("MenuBuilder xử lý đúng cả Custom Emoji ID (iconCustomEmojiId) lẫn Emoji Unicode thường (ghép đầu chữ)")
    void menuBuilder_handlesUnicodeAndCustomEmojiSafely() {
        Product customProd = Product.builder()
                .id(1L)
                .name("ChatGPT Plus")
                .price(new BigDecimal("50000"))
                .iconCustomEmojiId("5368324170671202286")
                .build();
        Product unicodeProd = Product.builder()
                .id(2L)
                .name("Muse AI Pro")
                .price(new BigDecimal("60000"))
                .iconCustomEmojiId("🎵")
                .build();

        InlineKeyboardMarkup markup = MenuBuilder.buildProductMenu(List.of(customProd, unicodeProd), 1L, p -> 5);
        CustomInlineKeyboardButton btn1 = (CustomInlineKeyboardButton) markup.getKeyboard().get(0).get(0);
        CustomInlineKeyboardButton btn2 = (CustomInlineKeyboardButton) markup.getKeyboard().get(1).get(0);

        assertEquals("5368324170671202286", btn1.getIconCustomEmojiId());
        assertFalse(btn1.getText().startsWith("5368324"));

        assertNull(btn2.getIconCustomEmojiId());
        assertTrue(btn2.getText().startsWith("🎵 Muse AI Pro"));
    }

    @Test
    @DisplayName("BroadcastService tự chèn đúng emoji riêng của từng sản phẩm vào {product_emoji} và mẫu mặc định")
    void broadcastService_insertsProductSpecificEmoji() {
        BroadcastService broadcastService = new BroadcastService(customerRepository, telegramGateway);
        when(customerRepository.findAllTelegramIds()).thenReturn(List.of(111L));
        when(telegramGateway.sendMessage(any(SendMessage.class))).thenReturn(TelegramSendResult.ok(null));

        Product chatGpt = Product.builder()
                .id(10L)
                .name("ChatGPT Plus")
                .price(new BigDecimal("120000"))
                .stockCount(15)
                .iconCustomEmojiId("5368324170671202286")
                .build();

        broadcastService.sendProductStockNotification(
                chatGpt, 10, "{product_emoji} *{product_name}* về thêm +{stock_count} — Giá {price}đ");

        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramGateway).sendMessage(captor.capture());
        assertEquals("[e:5368324170671202286] *ChatGPT Plus* về thêm +10 — Giá 120,000đ", captor.getValue().getText());
    }
}
