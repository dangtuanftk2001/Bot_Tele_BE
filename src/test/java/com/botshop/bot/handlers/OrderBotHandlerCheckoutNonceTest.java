package com.botshop.bot.handlers;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.bot.UserSession;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.CheckoutFacade;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.order.service.OrderService;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.product.service.ProductService;
import com.botshop.voucher.service.VoucherService;
import com.botshop.wallet.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderBotHandlerCheckoutNonceTest {

    private static final long CHAT_ID = 111L;

    @Mock private ProductRepository productRepository;
    @Mock private ProductService productService;
    @Mock private WalletService walletService;
    @Mock private TelegramCustomerRepository customerRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private OrderService orderService;
    @Mock private PaymentConfigRepository paymentConfigRepository;
    @Mock private NotificationService notificationService;
    @Mock private BotMessageSender messageSender;
    @Mock private BotConfig botConfig;
    @Mock private CheckoutFacade checkoutFacade;
    @Mock private OrderCancellationService cancellationService;
    @Mock private VoucherService voucherService;
    @Mock private AbsSender sender;

    private BotSessionService sessionService;
    private OrderBotHandler handler;
    private Product product;

    @BeforeEach
    void setUp() {
        sessionService = new BotSessionService();
        handler = new OrderBotHandler(productRepository, productService, sessionService, walletService,
                customerRepository, orderRepository, orderItemRepository, orderService, paymentConfigRepository,
                notificationService, messageSender, botConfig, checkoutFacade, cancellationService, voucherService);
        product = Product.builder().id(1L).name("Canva").price(new BigDecimal("50000")).isActive(true).build();
    }

    private Update callback(String data) {
        Chat chat = new Chat();
        chat.setId(CHAT_ID);
        chat.setType("private");
        User from = new User();
        from.setId(CHAT_ID);
        from.setFirstName("Khach");
        Message message = new Message();
        message.setMessageId(10);
        message.setChat(chat);
        CallbackQuery callback = new CallbackQuery();
        callback.setId("cb-" + System.nanoTime());
        callback.setFrom(from);
        callback.setMessage(message);
        callback.setData(data);
        Update update = new Update();
        update.setCallbackQuery(callback);
        return update;
    }

    private void sessionWithNonce(String nonce) {
        UserSession session = sessionService.getSession(CHAT_ID);
        session.setProductId(1L);
        session.setQuantity(5);
        session.setCheckoutNonce(nonce);
    }

    private void stubProductAndCustomer() {
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        when(productService.getAvailableStock(product)).thenReturn(10);
        when(customerRepository.findByTelegramId(CHAT_ID))
                .thenReturn(Optional.of(TelegramCustomer.builder().id(5L).telegramId(CHAT_ID).build()));
    }

    @Test
    @DisplayName("Nút ví ở tin xác nhận cũ (nonce khác session): không checkout, không sửa tin, báo tin cũ")
    void walletPayment_staleNonce_shouldNotCheckout() {
        sessionWithNonce("currentnonce");

        handler.processWalletPayment(sender, callback(OrderBotHandler.PAY_WALLET_PREFIX + "oldnonce0000"));

        verifyNoInteractions(checkoutFacade);
        verify(messageSender, never()).editMessage(any(), anyLong(), anyLong(), anyString(), any());
        verify(messageSender).sendMessageToUser(any(), eq(CHAT_ID), eq(OrderBotHandler.STALE_CHECKOUT_MESSAGE));
    }

    @Test
    @DisplayName("Callback kiểu cũ không có nonce: bị từ chối")
    void bankPayment_callbackWithoutNonce_shouldBeRejected() {
        sessionWithNonce("currentnonce");

        handler.processBankPayment(sender, callback("PAY_BANK"));

        verifyNoInteractions(checkoutFacade);
        verify(messageSender).sendMessageToUser(any(), eq(CHAT_ID), eq(OrderBotHandler.STALE_CHECKOUT_MESSAGE));
    }

    @Test
    @DisplayName("Nonce hợp lệ: checkoutRequestId suy ra từ nonce, không phụ thuộc callbackQuery id")
    void walletPayment_freshNonce_shouldUseDeterministicCheckoutRequestId() {
        sessionWithNonce("abc123def456");
        stubProductAndCustomer();
        OrderTable order = OrderTable.builder().orderCode("ORD_11112222").totalAmount(new BigDecimal("250000")).build();
        when(checkoutFacade.checkoutOnce(eq(CHAT_ID), eq(1L), eq(5), eq("WALLET"), anyString(), any()))
                .thenReturn(new CheckoutFacade.CheckoutResult(order, false));

        handler.processWalletPayment(sender, callback(OrderBotHandler.PAY_WALLET_PREFIX + "abc123def456"));

        verify(checkoutFacade).checkoutOnce(CHAT_ID, 1L, 5, "WALLET", "CHK_111_abc123def456", null);
        verify(notificationService).createNotification(anyString(), anyString(), eq("ORDER"), eq("ORD_11112222"));
    }

    @Test
    @DisplayName("Thanh toán bằng ví gỡ theo dõi tin duyệt để biên lai xác nhận không bao giờ bị xóa khi mở lại Danh mục")
    void walletPayment_untracksBrowseMessageSoReceiptIsProtected() {
        sessionWithNonce("abc123def456");
        sessionService.trackBrowseMessage(CHAT_ID, 10);
        stubProductAndCustomer();
        OrderTable order = OrderTable.builder().orderCode("ORD_99998888").totalAmount(new BigDecimal("100000")).build();
        when(checkoutFacade.checkoutOnce(eq(CHAT_ID), eq(1L), eq(5), eq("WALLET"), anyString(), any()))
                .thenReturn(new CheckoutFacade.CheckoutResult(order, false));

        handler.processWalletPayment(sender, callback(OrderBotHandler.PAY_WALLET_PREFIX + "abc123def456"));

        assertFalse(sessionService.isTrackedBrowseMessage(CHAT_ID, 10L));
    }

    @Test
    @DisplayName("Double-tap: lượt trùng (duplicate) không báo lại, không tạo notification lần 2")
    void walletPayment_duplicate_shouldStaySilent() {
        sessionWithNonce("abc123def456");
        stubProductAndCustomer();
        OrderTable order = OrderTable.builder().orderCode("ORD_11112222").totalAmount(new BigDecimal("250000")).build();
        when(checkoutFacade.checkoutOnce(anyLong(), anyLong(), anyInt(), anyString(), anyString(), any()))
                .thenReturn(new CheckoutFacade.CheckoutResult(order, true));

        handler.processWalletPayment(sender, callback(OrderBotHandler.PAY_WALLET_PREFIX + "abc123def456"));

        verifyNoInteractions(notificationService);
    }

    @Test
    @DisplayName("Tin đang tạo QR chỉ bị xóa sau khi Telegram đã nhận tin QR")
    void bankPayment_shouldDeleteProgressMessageAfterQrWasSent() {
        sessionWithNonce("abc123def456");
        stubProductAndCustomer();
        OrderTable order = OrderTable.builder()
                .orderCode("ORD_11112222")
                .subtotalAmount(new BigDecimal("250000"))
                .feeAmount(BigDecimal.ZERO)
                .totalAmount(new BigDecimal("250000"))
                .build();
        PaymentConfig config = PaymentConfig.builder()
                .bankName("MBBank")
                .bankCode("MB")
                .accountNumber("0123456789")
                .accountHolder("NGUYEN VAN A")
                .paymentTimeoutMinutes(5)
                .build();
        when(checkoutFacade.checkoutOnce(anyLong(), anyLong(), anyInt(), anyString(), anyString(), any()))
                .thenReturn(new CheckoutFacade.CheckoutResult(order, false));
        when(paymentConfigRepository.findByIsDefaultTrue()).thenReturn(Optional.of(config));
        when(messageSender.sendVietQR(any(), anyLong(), anyString(), anyString(), anyString(), anyString(),
                any(BigDecimal.class), anyString(), anyString(), any(InlineKeyboardMarkup.class))).thenReturn(77);

        handler.processBankPayment(sender, callback(OrderBotHandler.PAY_BANK_PREFIX + "abc123def456"));

        var ordered = inOrder(messageSender);
        ordered.verify(messageSender).sendVietQR(any(), eq(CHAT_ID), anyString(), anyString(), anyString(), anyString(),
                any(BigDecimal.class), anyString(), anyString(), any(InlineKeyboardMarkup.class));
        ordered.verify(messageSender).deleteMessage(sender, CHAT_ID, 10);
        assertEquals(77, order.getTelegramMessageId());
    }

    @Test
    @DisplayName("Nếu không gửi được QR hoặc fallback thì giữ lại tin đang xử lý")
    void bankPayment_shouldKeepProgressMessageWhenNothingWasSent() {
        sessionWithNonce("abc123def456");
        stubProductAndCustomer();
        OrderTable order = OrderTable.builder()
                .orderCode("ORD_11112222")
                .subtotalAmount(new BigDecimal("250000"))
                .feeAmount(BigDecimal.ZERO)
                .totalAmount(new BigDecimal("250000"))
                .build();
        PaymentConfig config = PaymentConfig.builder()
                .bankName("MBBank")
                .bankCode("MB")
                .accountNumber("0123456789")
                .accountHolder("NGUYEN VAN A")
                .build();
        when(checkoutFacade.checkoutOnce(anyLong(), anyLong(), anyInt(), anyString(), anyString(), any()))
                .thenReturn(new CheckoutFacade.CheckoutResult(order, false));
        when(paymentConfigRepository.findByIsDefaultTrue()).thenReturn(Optional.of(config));
        when(messageSender.sendVietQR(any(), anyLong(), anyString(), anyString(), anyString(), anyString(),
                any(BigDecimal.class), anyString(), anyString(), any(InlineKeyboardMarkup.class))).thenReturn(null);

        handler.processBankPayment(sender, callback(OrderBotHandler.PAY_BANK_PREFIX + "abc123def456"));

        verify(messageSender, never()).deleteMessage(any(), anyLong(), anyInt());
    }

    @Test
    @DisplayName("Nhập số lượng: sinh nonce mới và gắn vào mọi nút thanh toán")
    void quantityInput_shouldIssueNonceOnPaymentButtons() throws Exception {
        UserSession session = sessionService.getSession(CHAT_ID);
        session.setProductId(1L);
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        when(productService.getAvailableStock(product)).thenReturn(10);
        when(walletService.getBalance(CHAT_ID)).thenReturn(BigDecimal.ZERO);

        handler.handleQuantityInput(sender, CHAT_ID, "2", session, new Update());

        String nonce = sessionService.getSession(CHAT_ID).getCheckoutNonce();
        assertNotNull(nonce);
        ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<InlineKeyboardMarkup> markupCaptor = ArgumentCaptor.forClass(InlineKeyboardMarkup.class);
        verify(messageSender).sendMessageWithMarkup(eq(sender), eq(CHAT_ID), textCaptor.capture(), markupCaptor.capture());
        String msgText = textCaptor.getValue();
        assertTrue(msgText.contains("[e:5823319287883896508] **Chọn phương thức thanh toán:**"));
        assertTrue(msgText.contains("không đủ để thanh toán bằng ví"));

        List<InlineKeyboardButton> buttons = markupCaptor.getValue().getKeyboard().stream()
                .flatMap(List::stream).toList();
        assertEquals(List.of("Thanh toán bằng số dư ví", "Chuyển khoản ngân hàng", "Áp dụng Voucher", "Hủy chọn"),
                buttons.stream().map(InlineKeyboardButton::getText).toList());
        List<String> callbacks = buttons.stream().map(InlineKeyboardButton::getCallbackData).toList();
        assertEquals(List.of(
                OrderBotHandler.PAY_WALLET_PREFIX + nonce,
                OrderBotHandler.PAY_BANK_PREFIX + nonce,
                OrderBotHandler.VOUCHER_INPUT_PREFIX + nonce,
                "PAY_CANCEL"), callbacks);
    }
}
