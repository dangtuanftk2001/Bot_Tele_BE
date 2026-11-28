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
    @DisplayName("MenuBuilder tự kế thừa emoji của Danh mục cho nút sản phẩm nếu SP không set riêng, và cho phép SP ghi đè")
    void menuBuilder_inheritsCategoryEmojiUnlessProductOverrides() {
        Category customCat = new Category();
        customCat.setId(1L);
        customCat.setIconCustomEmojiId("5368324170671202286");

        Category unicodeCat = new Category();
        unicodeCat.setId(2L);
        unicodeCat.setIconCustomEmojiId("🎵");

        Product inheritCustom = Product.builder()
                .id(10L)
                .name("ChatGPT Plus")
                .price(new BigDecimal("100000"))
                .category(customCat)
                .build();
        Product overrideCustom = Product.builder()
                .id(11L)
                .name("ChatGPT Pro")
                .price(new BigDecimal("200000"))
                .iconCustomEmojiId("5240228673738527951")
                .category(customCat)
                .build();
        Product inheritUnicode = Product.builder()
                .id(12L)
                .name("Muse AI Pro")
                .price(new BigDecimal("60000"))
                .category(unicodeCat)
                .build();
        Product fallbackFromParam = Product.builder()
                .id(13L)
                .name("ChatGPT Team")
                .price(new BigDecimal("150000"))
                .build();

        InlineKeyboardMarkup markup = MenuBuilder.buildProductMenu(
                List.of(inheritCustom, overrideCustom, inheritUnicode, fallbackFromParam),
                1L, p -> 5, false, null, customCat);

        CustomInlineKeyboardButton btnInheritCustom = (CustomInlineKeyboardButton) markup.getKeyboard().get(0).get(0);
        CustomInlineKeyboardButton btnOverride = (CustomInlineKeyboardButton) markup.getKeyboard().get(1).get(0);
        CustomInlineKeyboardButton btnInheritUnicode = (CustomInlineKeyboardButton) markup.getKeyboard().get(2).get(0);
        CustomInlineKeyboardButton btnFallbackParam = (CustomInlineKeyboardButton) markup.getKeyboard().get(3).get(0);

        assertEquals("5368324170671202286", btnInheritCustom.getIconCustomEmojiId());
        assertEquals("5240228673738527951", btnOverride.getIconCustomEmojiId());
        assertNull(btnInheritUnicode.getIconCustomEmojiId());
        assertTrue(btnInheritUnicode.getText().startsWith("🎵 Muse AI Pro"));
        assertEquals("5368324170671202286", btnFallbackParam.getIconCustomEmojiId());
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

    @Test
    @DisplayName("BroadcastService mẫu mặc định hiển thị gọn đúng 5 dòng và 1 nút Mua ngay màu xanh lá")
    void broadcastService_defaultTemplateMatchesCompactLayoutWithGreenBuyButton() {
        BroadcastService broadcastService = new BroadcastService(customerRepository, telegramGateway);
        when(customerRepository.findAllTelegramIds()).thenReturn(List.of(111L));
        when(telegramGateway.sendMessage(any(SendMessage.class))).thenReturn(TelegramSendResult.ok(null));

        Product muse = Product.builder()
                .id(20L)
                .name("MUSE AI 31B TOKEN (NW)")
                .deliveryMode("EXTERNAL_API")
                .price(new BigDecimal("19900"))
                .stockCount(193)
                .iconCustomEmojiId("5368324170671202286")
                .build();

        broadcastService.sendProductStockNotification(muse, 80, null);

        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramGateway).sendMessage(captor.capture());
        String text = captor.getValue().getText();

        assertTrue(text.contains("[e:5864125355551364392] *THÔNG BÁO CÓ HÀNG MỚI!*"));
        assertTrue(text.contains("[e:5368324170671202286] *MUSE AI 31B TOKEN (NW)*"));
        assertTrue(text.contains("[e:5197434882321567830] Giá bán: *19,900 VNĐ*"));
        assertTrue(text.contains("[e:5443127283898405358] Thêm: *+80* sản phẩm"));
        assertTrue(text.contains("[e:5229064374403998351] Tổng còn: *193* sản phẩm"));

        InlineKeyboardMarkup markup = (InlineKeyboardMarkup) captor.getValue().getReplyMarkup();
        assertEquals(1, markup.getKeyboard().size());
        assertEquals(1, markup.getKeyboard().get(0).size());
        CustomInlineKeyboardButton buyBtn = (CustomInlineKeyboardButton) markup.getKeyboard().get(0).get(0);
        assertEquals("Mua ngay", buyBtn.getText());
        assertEquals("BUY_20", buyBtn.getCallbackData());
        assertEquals("success", buyBtn.getStyle());
        assertEquals("5240228673738527951", buyBtn.getIconCustomEmojiId());
    }

    @Test
    @DisplayName("formatRichDescription giữ nguyên [e:ID] và *Markdown*, tính mỗi [e:ID] là 1 ký tự hiển thị khi cắt gọn")
    void formatRichDescription_countsEmojiAsSingleVisibleCharAndNeverSlicesTag() {
        String raw = "[e:6226629052124367333] *Seat*: 1M";
        // Visible chars: [e:...] (1) + " *Seat*: 1M" (11) = 12 chars -> không cắt nếu limit = 12
        assertEquals(raw, BotEmojiUtil.formatRichDescription(raw, 12));

        // Cắt ở 1 ký tự hiển thị -> giữ nguyên nguyên vẹn thẻ [e:...] chứ không cắt đứt thành "[..."
        assertEquals("[e:6226629052124367333]...", BotEmojiUtil.formatRichDescription(raw, 1));
    }
}
