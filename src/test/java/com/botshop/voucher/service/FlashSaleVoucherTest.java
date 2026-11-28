package com.botshop.voucher.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.bot.BroadcastService;
import com.botshop.bot.CustomInlineKeyboardButton;
import com.botshop.bot.UserSession;
import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.bot.handlers.OrderBotHandler;
import com.botshop.bot.handlers.ProductBotHandler;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.product.service.ProductService;
import com.botshop.voucher.entity.Voucher;
import com.botshop.voucher.repository.VoucherRepository;
import com.botshop.voucher.repository.VoucherUsageRepository;
import com.botshop.wallet.service.WalletService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.bots.AbsSender;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FlashSaleVoucherTest {

    @Mock private VoucherRepository voucherRepository;
    @Mock private VoucherUsageRepository voucherUsageRepository;
    @Mock private ProductRepository productRepository;
    @Mock private TelegramCustomerRepository customerRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private ProductService productService;
    @Mock private BotMessageSender messageSender;
    @Mock private BotSessionService sessionService;
    @Mock private WalletService walletService;
    @Mock private TelegramMessageGateway telegramGateway;
    @Mock private AbsSender sender;

    @Test
    @DisplayName("Flash Sale 2h giảm 20% tối đa 50k cho ChatGPT tự khớp sản phẩm và bỏ qua voucher hết hạn/khác sản phẩm")
    void findBestFlashSaleForProduct_matchesActiveCapAndSkipsExpiredOrOtherProduct() {
        VoucherService service = new VoucherService(
                voucherRepository, voucherUsageRepository, productRepository, customerRepository, orderRepository);

        LocalDateTime nowVn = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        Product chatGpt = Product.builder().id(88L).name("ChatGPT Business 1M").price(new BigDecimal("300000")).build();
        Product otherProd = Product.builder().id(99L).name("Canva Pro").price(new BigDecimal("50000")).build();

        Voucher activeFlash = Voucher.builder()
                .id(1L)
                .code("FLASH_GPT_2H")
                .discountType("PERCENT")
                .discountValue(new BigDecimal("20"))
                .maxDiscountAmount(new BigDecimal("50000"))
                .minOrderAmount(BigDecimal.ZERO)
                .scope("PRODUCTS")
                .target("PUBLIC")
                .totalQuantity(20)
                .usedCount(5)
                .maxUsagePerCustomer(1)
                .startDate(nowVn.minusMinutes(15))
                .endDate(nowVn.plusHours(2))
                .isActive(true)
                .isDeleted(false)
                .autoApply(true)
                .applicableProducts(Set.of(chatGpt))
                .build();

        Voucher expiredFlash = Voucher.builder()
                .id(2L)
                .code("EXPIRED_50")
                .discountType("PERCENT")
                .discountValue(new BigDecimal("50"))
                .scope("ALL")
                .target("PUBLIC")
                .startDate(nowVn.minusHours(5))
                .endDate(nowVn.minusMinutes(1))
                .isActive(true)
                .isDeleted(false)
                .autoApply(true)
                .build();

        Voucher otherProductFlash = Voucher.builder()
                .id(3L)
                .code("CANVA_ONLY")
                .discountType("FIXED")
                .discountValue(new BigDecimal("40000"))
                .scope("PRODUCTS")
                .target("PUBLIC")
                .startDate(nowVn.minusMinutes(10))
                .endDate(nowVn.plusHours(24))
                .isActive(true)
                .isDeleted(false)
                .autoApply(true)
                .applicableProducts(Set.of(otherProd))
                .build();

        when(voucherRepository.findActiveAutoApplyVouchers())
                .thenReturn(List.of(expiredFlash, otherProductFlash, activeFlash));
        when(customerRepository.findByTelegramId(12345L))
                .thenReturn(Optional.of(TelegramCustomer.builder().id(7L).telegramId(12345L).build()));
        when(orderRepository.countByVoucherIdAndStatus(1L, "PENDING")).thenReturn(1L);
        when(voucherUsageRepository.countByVoucherIdAndCustomerId(1L, 7L)).thenReturn(0L);
        when(orderRepository.countByVoucherIdAndCustomerTelegramIdAndStatus(1L, 12345L, "PENDING")).thenReturn(0L);

        Optional<VoucherService.FlashSaleOffer> offerOpt =
                service.findBestFlashSaleForProduct(88L, 12345L, new BigDecimal("300000"));

        assertTrue(offerOpt.isPresent());
        VoucherService.FlashSaleOffer offer = offerOpt.get();
        assertEquals("FLASH_GPT_2H", offer.code());
        // 20% của 300,000 = 60,000 nhưng bị giới hạn trần tối đa 50,000đ
        assertEquals(new BigDecimal("50000"), offer.discountAmount());
        assertEquals(new BigDecimal("250000"), offer.finalTotal());
        assertEquals(14, offer.remainingQuantity()); // 20 - 5 used - 1 pending
        assertEquals("-20%", offer.formatShortBadge());
        assertTrue(offer.formatDiscountSummary().contains("Giảm 20% (tối đa 50,000đ)"));
    }

    @Test
    @DisplayName("Thẻ sản phẩm Telegram hiện banner Flash Sale, giá ưu đãi và nút xanh Mua ngay (-20%)")
    void productBotHandler_showsFlashSaleBannerAndDiscountedBuyButton() {
        VoucherService voucherServiceMock = mock(VoucherService.class);
        ProductBotHandler handler = new ProductBotHandler(
                null, productRepository, productService, messageSender, sessionService,
                null, null, null, null, voucherServiceMock);

        Product chatGpt = Product.builder()
                .id(88L)
                .name("ChatGPT Business 1M")
                .price(new BigDecimal("150000"))
                .build();
        VoucherService.FlashSaleOffer offer = new VoucherService.FlashSaleOffer(
                1L, "FLASH20", "Ưu đãi 2h", "PERCENT", new BigDecimal("20"),
                new BigDecimal("50000"), BigDecimal.ZERO, new BigDecimal("30000"),
                new BigDecimal("120000"),
                LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusHours(2),
                10, true);

        when(productRepository.findById(88L)).thenReturn(Optional.of(chatGpt));
        when(productService.getAvailableStock(chatGpt)).thenReturn(15);
        when(voucherServiceMock.findActiveFlashSalePreviewForProduct(88L, 12345L, new BigDecimal("150000")))
                .thenReturn(Optional.of(offer));

        handler.handleProductSelection(sender, 12345L, 500L, "P_88");

        ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<InlineKeyboardMarkup> markupCaptor = ArgumentCaptor.forClass(InlineKeyboardMarkup.class);
        verify(messageSender).editMessage(eq(sender), eq(12345L), eq(500L), textCaptor.capture(), markupCaptor.capture());

        String text = textCaptor.getValue();
        assertTrue(text.contains("FLASH SALE:"));
        assertTrue(text.contains("Giảm 20% (tối đa 50,000đ)"));
        assertTrue(text.contains("120,000đ"));
        assertTrue(text.contains("Còn **10 suất**"));

        CustomInlineKeyboardButton buyBtn = (CustomInlineKeyboardButton) markupCaptor.getValue().getKeyboard().get(0).get(0);
        assertEquals("Mua ngay (-20%)", buyBtn.getText());
        assertEquals("BUY_88", buyBtn.getCallbackData());
        assertEquals("success", buyBtn.getStyle());
    }

    @Test
    @DisplayName("Khi khách chọn số lượng, OrderBotHandler tự động gán mã Flash Sale vào session và trừ tiền ngay")
    void orderBotHandler_autoAppliesFlashSaleOnPaymentScreen() {
        VoucherService voucherServiceMock = mock(VoucherService.class);
        OrderBotHandler handler = new OrderBotHandler(
                productRepository, productService, sessionService, walletService, customerRepository,
                orderRepository, null, null, null, null, messageSender, null, null, null,
                voucherServiceMock, null, null);

        Product chatGpt = Product.builder()
                .id(88L)
                .name("ChatGPT Business 1M")
                .price(new BigDecimal("150000"))
                .deliveryMode("AUTO")
                .build();
        UserSession session = new UserSession();
        session.setProductId(88L);

        VoucherService.FlashSaleOffer offer = new VoucherService.FlashSaleOffer(
                1L, "FLASH20", null, "PERCENT", new BigDecimal("20"),
                new BigDecimal("50000"), BigDecimal.ZERO, new BigDecimal("30000"),
                new BigDecimal("120000"),
                LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusHours(2),
                10, true);

        when(productRepository.findById(88L)).thenReturn(Optional.of(chatGpt));
        when(productService.getAvailableStock(chatGpt)).thenReturn(10);
        when(walletService.getBalance(12345L)).thenReturn(new BigDecimal("200000"));
        when(voucherServiceMock.findBestFlashSaleForProduct(88L, 12345L, new BigDecimal("150000")))
                .thenReturn(Optional.of(offer));

        handler.handleQuantityInput(sender, 12345L, "1", session, null, 700L);

        assertEquals("FLASH20", session.getVoucherCode());
        ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
        verify(messageSender).editMessage(eq(sender), eq(12345L), eq(700L), textCaptor.capture(), any());

        String text = textCaptor.getValue();
        assertTrue(text.contains("Flash Sale (-20% tự động): **-30,000đ**"));
        assertTrue(text.contains("Tổng thanh toán: **120,000đ**"));
    }

    @Test
    @DisplayName("BroadcastService.sendFlashSaleBroadcast gửi nút xanh Mua ngay trỏ thẳng BUY_{productId}")
    void broadcastService_attachesGreenBuyNowButtonForFlashSale() {
        BroadcastService broadcastService = new BroadcastService(customerRepository, telegramGateway);
        when(telegramGateway.sendMessage(any(SendMessage.class))).thenReturn(TelegramSendResult.ok(null));

        broadcastService.sendFlashSaleBroadcast(
                List.of(111L, 222L),
                "🔥 *FLASH SALE 2H ChatGPT -20%*",
                null,
                88L,
                "Mua ngay (-20%)");

        ArgumentCaptor<SendMessage> captor = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegramGateway, times(2)).sendMessage(captor.capture());

        InlineKeyboardMarkup markup = (InlineKeyboardMarkup) captor.getValue().getReplyMarkup();
        assertNotNull(markup);
        CustomInlineKeyboardButton btn = (CustomInlineKeyboardButton) markup.getKeyboard().get(0).get(0);
        assertEquals("Mua ngay (-20%)", btn.getText());
        assertEquals("BUY_88", btn.getCallbackData());
        assertEquals("success", btn.getStyle());
    }

    @Test
    @DisplayName("Mẫu phát sóng Flash Sale dựng đúng 3 emoji tùy chỉnh + emoji sản phẩm + thời gian sale + % ưu đãi")
    void buildFlashSaleBroadcastPlan_usesExactCustomEmojiTemplate() {
        VoucherService service = new VoucherService(
                voucherRepository, voucherUsageRepository, productRepository, customerRepository, orderRepository);

        LocalDateTime start = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        LocalDateTime end = start.plusHours(2);
        Product chatGpt = Product.builder()
                .id(88L)
                .name("ChatGPT Business 1M")
                .price(new BigDecimal("150000"))
                .iconCustomEmojiId("5368324170671202286")
                .isActive(true)
                .build();
        Voucher voucher = Voucher.builder()
                .id(10L)
                .code("FLASH20")
                .discountType("PERCENT")
                .discountValue(new BigDecimal("20"))
                .maxDiscountAmount(new BigDecimal("50000"))
                .scope("PRODUCTS")
                .target("PUBLIC")
                .startDate(start)
                .endDate(end)
                .isActive(true)
                .isDeleted(false)
                .autoApply(true)
                .applicableProducts(Set.of(chatGpt))
                .build();

        when(voucherRepository.findByIdAndIsDeletedFalse(10L)).thenReturn(Optional.of(voucher));

        VoucherService.FlashSaleBroadcastPlan plan = service.buildFlashSaleBroadcastPlan(10L, null);
        String msg = plan.defaultMessage();

        assertTrue(msg.contains("[e:5456140674028019486] *Flash Sale -20%*\n"));
        assertTrue(msg.contains("[e:5368324170671202286] *ChatGPT Business 1M* (2 giờ"));
        assertTrue(msg.contains("[e:6089193719309801680] *Ưu đãi:* Giảm *30,000đ* • Giá gốc: ~~150,000đ~~"));
        assertTrue(msg.contains("[e:5197434882321567830] *Giá ưu đãi (1sp):* *120,000đ* _(tiết kiệm 30,000đ)_"));
        assertTrue(msg.contains("\n\n[e:6181684276661066306] *Nhấn nút Mua Ngay*"));
        assertEquals(88L, plan.buyProductId());
    }
}
