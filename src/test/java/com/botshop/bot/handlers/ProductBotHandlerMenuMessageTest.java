package com.botshop.bot.handlers;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.product.service.ProductService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.bots.AbsSender;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProductBotHandlerMenuMessageTest {

    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private ProductService productService;
    @Mock
    private BotMessageSender messageSender;
    @Mock
    private BotSessionService sessionService;
    @Mock
    private BotConfig botConfig;
    @Mock
    private AbsSender sender;

    private ProductBotHandler handler;

    @BeforeEach
    void setUp() {
        handler = new ProductBotHandler(
                categoryRepository,
                productRepository,
                productService,
                messageSender,
                sessionService,
                null,
                null,
                botConfig
        );
    }

    @Test
    @DisplayName("sendMenu dùng lời dẫn tùy chỉnh từ BotConfig khi đã cấu hình")
    void sendMenu_usesCustomCategoryMenuMessage() throws Exception {
        Category cat = new Category();
        cat.setId(1L);
        cat.setName("Muse AI");
        cat.setSlug("muse-ai");

        when(productService.getStockByCategory()).thenReturn(Map.of(1L, 5));
        when(categoryRepository.findByIsActiveTrueOrderBySortOrderAsc()).thenReturn(List.of(cat));
        when(botConfig.getCategoryMenuMessage()).thenReturn("✨ *Mời bạn chọn danh mục sản phẩm:*");

        handler.sendMenu(sender, 12345L);

        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(sender).execute(captor.capture());
        assertEquals("✨ *Mời bạn chọn danh mục sản phẩm:*", captor.getValue().getText());
        assertEquals("Markdown", captor.getValue().getParseMode());
    }

    @Test
    @DisplayName("handleCategorySelection MENU dùng mặc định khi BotConfig chưa cấu hình")
    void handleMenuCallback_fallsBackToDefaultText() {
        Category cat = new Category();
        cat.setId(1L);
        cat.setName("Muse AI");
        cat.setSlug("muse-ai");

        when(productService.getStockByCategory()).thenReturn(Map.of(1L, 5));
        when(categoryRepository.findByIsActiveTrueOrderBySortOrderAsc()).thenReturn(List.of(cat));
        when(botConfig.getCategoryMenuMessage()).thenReturn(null);

        handler.handleCategorySelection(sender, 12345L, 99L, "MENU");

        verify(messageSender).editMessage(eq(sender), eq(12345L), eq(99L),
                eq(ProductBotHandler.DEFAULT_CATEGORY_MENU_TEXT), any());
    }

    @Test
    @DisplayName("handleCategorySelection C_ hỗ trợ biến {categoryName} và lọc ký tự Markdown nguy hiểm")
    void handleCategoryCallback_replacesCategoryNameVariableSafely() {
        Category cat = new Category();
        cat.setId(2L);
        cat.setName("Muse_AI *Pro*");
        cat.setSlug("muse-ai");

        Product product = new Product();
        product.setId(10L);
        product.setName("Gói 1 tháng");
        product.setPrice(BigDecimal.valueOf(50000));

        when(productRepository.findByCategoryIdAndIsActiveTrue(2L)).thenReturn(List.of(product));
        when(productService.getAvailableStock(product)).thenReturn(3);
        when(categoryRepository.findById(2L)).thenReturn(Optional.of(cat));
        when(botConfig.getCategoryProductsMessage()).thenReturn("📦 Sản phẩm thuộc *{categoryName}*:");

        handler.handleCategorySelection(sender, 12345L, 100L, "C_2");

        verify(messageSender).editMessage(eq(sender), eq(12345L), eq(100L),
                eq("📦 Sản phẩm thuộc *MuseAI Pro*:"), any());
    }
}
