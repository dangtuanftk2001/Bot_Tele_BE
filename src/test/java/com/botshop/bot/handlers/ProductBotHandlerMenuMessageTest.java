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
import static org.junit.jupiter.api.Assertions.assertTrue;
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
    @DisplayName("handleCategorySelection MENU chèn tự động tele Admin ngay sau tiêu đề DTPREMIUM")
    void handleMenuCallback_fallsBackToDefaultText() {
        Category cat = new Category();
        cat.setId(1L);
        cat.setName("Muse AI");
        cat.setSlug("muse-ai");

        when(productService.getStockByCategory()).thenReturn(Map.of(1L, 5));
        when(categoryRepository.findByIsActiveTrueOrderBySortOrderAsc()).thenReturn(List.of(cat));
        when(botConfig.getCategoryMenuMessage()).thenReturn(null);
        when(messageSender.resolveSupportTelegramDisplay()).thenReturn("@shop_owner");

        handler.handleCategorySelection(sender, 12345L, 99L, "MENU");

        ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
        verify(messageSender).editMessage(eq(sender), eq(12345L), eq(99L), textCaptor.capture(), any());
        assertTrue(textCaptor.getValue().startsWith(
                "[e:6075364830854783181] *DTPREMIUM - THẾ GIỚI AI SIÊU TIẾT KIỆM* @shop_owner\n\n"));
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

    @Test
    @DisplayName("Nút Buff Token trong danh mục tự hiển thị đơn giá = giá nguồn + lãi đã set (VD: 1500 + 5000 = 6,500đ/1B)")
    void handleCategoryCallback_showsAutoCalculatedBuffButtonPrice() {
        com.botshop.supplier.repository.SupplierConfigRepository supplierRepo =
                mock(com.botshop.supplier.repository.SupplierConfigRepository.class);
        com.botshop.supplier.service.SupplierPricingService pricingService =
                new com.botshop.supplier.service.SupplierPricingService();

        ProductBotHandler buffHandler = new ProductBotHandler(
                categoryRepository,
                productRepository,
                productService,
                messageSender,
                sessionService,
                null,
                supplierRepo,
                botConfig,
                pricingService
        );

        com.botshop.supplier.entity.SupplierConfig supplier = com.botshop.supplier.entity.SupplierConfig.builder()
                .id(1L)
                .isActive(true)
                .apiKeyEncrypted("enc")
                .buffEnabled(true)
                .buffCategoryId(5L)
                .buffUnitCostVnd(new BigDecimal("1500"))
                .buffPricingMode("PER_BILLION")
                .buffMarkupValue(new BigDecimal("5000"))
                .build();

        when(productRepository.findByCategoryIdAndIsActiveTrue(5L)).thenReturn(List.of());
        when(supplierRepo.findFirstByIsActiveTrueOrderByIdAsc()).thenReturn(Optional.of(supplier));

        buffHandler.handleCategorySelection(sender, 12345L, 200L, "C_5");

        ArgumentCaptor<org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup> markupCaptor =
                ArgumentCaptor.forClass(org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup.class);
        verify(messageSender).editMessage(eq(sender), eq(12345L), eq(200L), any(), markupCaptor.capture());

        var firstBtn = (com.botshop.bot.CustomInlineKeyboardButton) markupCaptor.getValue().getKeyboard().get(0).get(0);
        assertEquals("Buff Token Muse AI - 6,500đ/1B", firstBtn.getText());
        assertEquals("5199785165735367039", firstBtn.getIconCustomEmojiId());
    }

    @Test
    @DisplayName("Bấm vào 1 danh mục mặc định hiển thị Emoji/Tên danh mục + Chính sách bảo hành NW/W/FW")
    void handleCategoryCallback_defaultShowsCategoryInfoAndWarrantyPolicy() {
        Category cat = new Category();
        cat.setId(9L);
        cat.setName("ChatGPT");
        cat.setSlug("chatgpt");
        cat.setIconCustomEmojiId("5368324170671202286");
        cat.setDescription("Tài khoản AI chính hãng giá tốt");

        Product product = Product.builder().id(10L).name("ChatGPT Plus").price(BigDecimal.valueOf(100000)).build();
        when(productRepository.findByCategoryIdAndIsActiveTrue(9L)).thenReturn(List.of(product));
        when(productService.getAvailableStock(product)).thenReturn(5);
        when(categoryRepository.findById(9L)).thenReturn(Optional.of(cat));
        when(botConfig.getCategoryProductsMessage()).thenReturn(null);
        when(messageSender.resolveSupportTelegramDisplay()).thenReturn("@shop_support_admin");

        handler.handleCategorySelection(sender, 12345L, 150L, "C_9");

        ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup> markupCaptor =
                ArgumentCaptor.forClass(org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup.class);
        verify(messageSender).editMessage(eq(sender), eq(12345L), eq(150L), textCaptor.capture(), markupCaptor.capture());
        String text = textCaptor.getValue();
        assertTrue(text.contains("[e:5368324170671202286] *ChatGPT*"));
        assertTrue(text.contains("[e:5864125355551364392] *CHÍNH SÁCH BẢO HÀNH & ĐỊNH DẠNG*"));
        assertTrue(text.contains("[e:5197269100878907942] Tài khoản AI chính hãng giá tốt"));
        assertTrue(text.contains("[e:5296265790654264117] *Hệ thống phân loại gói cước:*"));
        assertTrue(text.contains("[e:4956337889593000947] *NW: No Warranty*"));
        assertTrue(text.contains("[e:5348236797606379943] *W(Số): Warranty Days*"));
        assertTrue(text.contains("[e:5197288647275071607] *FW: Full Warranty*"));
        assertTrue(text.contains("[e:6257917132961483195] *Support:* @shop_support_admin"));
        assertTrue(text.contains("[e:5463392464314315076] _Chọn sản phẩm bên dưới để xem giá & mua ngay:_"));

        // Sản phẩm không set icon riêng phải tự kế thừa emoji của danh mục trên nút sản phẩm
        var prodBtn = (com.botshop.bot.CustomInlineKeyboardButton) markupCaptor.getValue().getKeyboard().get(0).get(0);
        assertEquals("5368324170671202286", prodBtn.getIconCustomEmojiId());
    }

    @Test
    @DisplayName("Bấm vào sản phẩm không set icon riêng -> tự dùng chung emoji của danh mục")
    void handleProductSelection_inheritsCategoryEmojiWhenProductIconBlank() {
        Category cat = new Category();
        cat.setId(9L);
        cat.setName("ChatGPT");
        cat.setIconCustomEmojiId("5368324170671202286");

        Product product = Product.builder()
                .id(43L)
                .name("ChatGPT Plus 1M")
                .price(new BigDecimal("120000"))
                .category(cat)
                .build();
        when(productRepository.findById(43L)).thenReturn(Optional.of(product));
        when(productService.getAvailableStock(product)).thenReturn(7);
        when(sessionService.getSession(12345L)).thenReturn(new com.botshop.bot.UserSession());

        handler.handleProductSelection(sender, 12345L, 301L, "P_43");

        ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
        verify(messageSender).editMessage(eq(sender), eq(12345L), eq(301L), textCaptor.capture(), any());
        assertTrue(textCaptor.getValue().contains("[e:5368324170671202286] **ChatGPT Plus 1M**"));
    }

    @Test
    @DisplayName("Bấm vào sản phẩm (P_) mở thẳng màn hình chọn số lượng & mô tả, bỏ qua bước trung gian")
    void handleProductSelection_opensQuickQuantityPickerDirectly() {
        Category cat = new Category();
        cat.setId(5L);
        cat.setName("AI");

        Product product = Product.builder()
                .id(42L)
                .name("ChatGPT Plus")
                .price(new BigDecimal("120000"))
                .description("Tài khoản chính chủ bảo hành 30 ngày")
                .accountFormat("Email|Mật khẩu")
                .iconCustomEmojiId("5368324170671202286")
                .category(cat)
                .build();
        when(productRepository.findById(42L)).thenReturn(Optional.of(product));
        when(productService.getAvailableStock(product)).thenReturn(12);
        when(sessionService.getSession(12345L)).thenReturn(new com.botshop.bot.UserSession());

        handler.handleProductSelection(sender, 12345L, 300L, "P_42");

        ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup> markupCaptor =
                ArgumentCaptor.forClass(org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup.class);
        verify(messageSender).editMessage(eq(sender), eq(12345L), eq(300L), textCaptor.capture(), markupCaptor.capture());

        String text = textCaptor.getValue();
        assertTrue(text.contains("[e:5368324170671202286] **ChatGPT Plus**"));
        assertTrue(text.contains("[e:5229064374403998351] ┌ Còn lại: **12**"));
        assertTrue(text.contains("[e:5197434882321567830] └ Giá: **120,000đ** / tài khoản"));
        assertTrue(text.contains("Tài khoản chính chủ bảo hành 30 ngày"));

        var rows = markupCaptor.getValue().getKeyboard();
        assertEquals(List.of("1", "2", "3"), rows.get(0).stream().map(b -> b.getText()).toList());
        assertEquals("C_5", rows.get(rows.size() - 1).get(0).getCallbackData());
    }

    @Test
    @DisplayName("Bấm Mua ngay hiển thị chọn nhanh số lượng 1/2/3, 5/10, Nhập số khác, Quay lại và Đóng")
    void handleBuyProduct_buildsQuickQuantityPickerKeyboard() throws Exception {
        Product product = Product.builder()
                .id(42L)
                .name("CHATGPT PLUS 1M [W1DAY] - CARD")
                .price(new BigDecimal("100000"))
                .description("Hạn sử dụng 1 tháng")
                .iconCustomEmojiId("5368324170671202286")
                .build();
        when(productRepository.findById(42L)).thenReturn(Optional.of(product));
        when(productService.getAvailableStock(product)).thenReturn(12);
        when(sessionService.getSession(12345L)).thenReturn(new com.botshop.bot.UserSession());

        handler.handleBuyProduct(sender, 12345L, "BUY_42");

        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(sender).execute(captor.capture());

        String text = captor.getValue().getText();
        assertTrue(text.contains("[e:5229064374403998351] ┌ Còn lại: **12**"));
        assertTrue(text.contains("[e:5197434882321567830] └ Giá: **100,000đ** / tài khoản"));
        assertTrue(text.contains("[e:5197269100878907942] **Mô tả:**"));

        var markup = (org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup)
                captor.getValue().getReplyMarkup();
        assertEquals(4, markup.getKeyboard().size());
        assertEquals(List.of("1", "2", "3"),
                markup.getKeyboard().get(0).stream().map(b -> b.getText()).toList());
        assertEquals(List.of("5", "10"),
                markup.getKeyboard().get(1).stream().map(b -> b.getText()).toList());
        assertEquals("Nhập số khác", markup.getKeyboard().get(2).get(0).getText());
        assertEquals(List.of("Quay lại", "Đóng"),
                markup.getKeyboard().get(3).stream().map(b -> b.getText()).toList());
    }

    @Test
    @DisplayName("Mở lại Danh mục sau khi xem sản phẩm tự xóa tin sản phẩm vừa xem và theo dõi tin menu mới")
    void sendMenu_deletesPreviousProductBrowseMessageAndTracksNewMenu() throws Exception {
        BotSessionService realSessionService = new BotSessionService();
        ProductBotHandler realSessionHandler = new ProductBotHandler(
                categoryRepository, productRepository, productService, messageSender, realSessionService,
                null, null, botConfig);

        Product product = Product.builder().id(42L).name("ChatGPT Plus").price(new BigDecimal("100000")).build();
        when(productRepository.findById(42L)).thenReturn(Optional.of(product));
        when(productService.getAvailableStock(product)).thenReturn(5);

        realSessionHandler.handleProductSelection(sender, 12345L, 500L, "P_42");
        // Giả lập khách bấm nút "Danh mục" ở bàn phím dưới (gọi clearSession rồi sendMenu)
        realSessionService.clearSession(12345L);

        Category cat = new Category();
        cat.setId(1L);
        cat.setName("AI");
        cat.setSlug("ai");
        when(productService.getStockByCategory()).thenReturn(Map.of(1L, 5));
        when(categoryRepository.findByIsActiveTrueOrderBySortOrderAsc()).thenReturn(List.of(cat));

        org.telegram.telegrambots.meta.api.objects.Message sentMenu = new org.telegram.telegrambots.meta.api.objects.Message();
        sentMenu.setMessageId(501);
        when(sender.execute(any(SendMessage.class))).thenReturn(sentMenu);

        realSessionHandler.sendMenu(sender, 12345L);

        verify(messageSender).deleteMessage(sender, 12345L, 500);
        assertTrue(realSessionService.isTrackedBrowseMessage(12345L, 501L));
    }

    @Test
    @DisplayName("Bấm Mua ngay từ khung chi tiết sản phẩm sửa tại chỗ thay vì gửi tin mới gây trùng lặp")
    void handleBuyProduct_withEditMessageId_editsInPlaceWithoutSendingNewMessage() {
        BotSessionService realSessionService = new BotSessionService();
        ProductBotHandler realSessionHandler = new ProductBotHandler(
                categoryRepository, productRepository, productService, messageSender, realSessionService,
                null, null, botConfig);

        Product product = Product.builder()
                .id(42L)
                .name("ChatGPT Plus")
                .price(new BigDecimal("100000"))
                .build();
        when(productRepository.findById(42L)).thenReturn(Optional.of(product));
        when(productService.getAvailableStock(product)).thenReturn(8);

        realSessionHandler.handleBuyProduct(sender, 12345L, 500L, "BUY_42");

        verify(messageSender).editMessage(eq(sender), eq(12345L), eq(500L), anyString(), any());
        verifyNoInteractions(sender);
        assertTrue(realSessionService.isTrackedBrowseMessage(12345L, 500L));
    }

    @Test
    @DisplayName("Mô tả sản phẩm chứa [e:ID] và *in đậm* được giữ nguyên trọn vẹn, không bị xóa ngoặc hay cắt cụt ở 350 ký tự")
    void handleBuyProduct_preservesCustomEmojiShortcodesAndMarkdownInLongDescription() throws Exception {
        String richDesc = "[e:6226629052124367333] *Seat Type*: Standard Seat\n"
                + "[e:5956332612564815461] *Thời hạn sử dụng*: 1 tháng\n"
                + "[e:6271396003056718047] *Bảo hành toàn bộ thời gian sử dụng*\n"
                + "[e:6282685788450721937] *Nếu sản phẩm gặp sự cố và không thể khắc phục hoặc thay thế, số ngày chưa sử dụng sẽ được hoàn tiền.*\n"
                + " [e:6084814192697675020] *LƯU Ý:*\n"
                + "[e:5352599427817151172] *Vui lòng gia hạn trước khi hết hạn để tránh bị xóa khỏi Team và mất dữ liệu.*\n"
                + "[e:5424934695785745846] *Mua nhiều slot?*\n"
                + "Nhập mỗi email 1 dòng (hoặc dấu phẩy):\n"
                + "user1@example.com\n"
                + "user2@example.com\n"
                + "[e:5956491874247118304]  *Tài khoản đang còn hạn?*\n"
                + "BOT sẽ tự động nhận diện và cộng dồn thêm thời gian sử dụng.";

        Product product = Product.builder()
                .id(88L)
                .name("ChatGPT Business 1M")
                .price(new BigDecimal("150000"))
                .description(richDesc)
                .iconCustomEmojiId("5368324170671202286")
                .build();
        when(productRepository.findById(88L)).thenReturn(Optional.of(product));
        when(productService.getAvailableStock(product)).thenReturn(10);
        when(sessionService.getSession(12345L)).thenReturn(new com.botshop.bot.UserSession());

        handler.handleBuyProduct(sender, 12345L, "BUY_88");

        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(sender).execute(captor.capture());

        String text = captor.getValue().getText();
        assertTrue(text.contains("[e:6226629052124367333] *Seat Type*: Standard Seat"));
        assertTrue(text.contains("[e:5956491874247118304]  *Tài khoản đang còn hạn?*"));
        assertTrue(text.contains("BOT sẽ tự động nhận diện và cộng dồn thêm thời gian sử dụng."));
        assertTrue(!text.contains("..."));
    }
}
