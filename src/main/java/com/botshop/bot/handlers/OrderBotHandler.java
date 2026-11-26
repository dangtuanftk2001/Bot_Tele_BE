package com.botshop.bot.handlers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.bot.SessionState;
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
import com.botshop.wallet.service.WalletService;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class OrderBotHandler {

    // Nút thanh toán mang nonce của tin xác nhận: bấm nút ở tin cũ (sản phẩm/số lượng khác) không được mua
    // theo session hiện tại, và double-tap cùng nút sinh cùng checkoutRequestId -> chỉ 1 đơn.
    public static final String PAY_BANK_PREFIX = "PAY_BANK:";
    public static final String PAY_WALLET_PREFIX = "PAY_WALLET:";
    public static final String PAY_FREE_PREFIX = "PAY_FREE:";
    public static final String VOUCHER_INPUT_PREFIX = "VOUCHER_INPUT:";

    static final String STALE_CHECKOUT_MESSAGE = "⚠️ Tin nhắn này đã cũ hoặc phiên giao dịch đã hết hạn. "
            + "Vui lòng chọn lại sản phẩm để đặt đơn mới.";

    private final ProductRepository productRepository;
    private final ProductService productService;
    private final BotSessionService sessionService;
    private final WalletService walletService;
    private final TelegramCustomerRepository customerRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderService orderService;
    private final PaymentConfigRepository paymentConfigRepository;
    private final NotificationService notificationService;
    private final BotMessageSender messageSender;
    private final BotConfig botConfig;
    private final CheckoutFacade checkoutFacade;
    private final OrderCancellationService cancellationService;
    private final com.botshop.voucher.service.VoucherService voucherService;
    private final com.botshop.supplier.service.SupplierSyncService supplierSyncService;

    public OrderBotHandler(ProductRepository productRepository,
            ProductService productService,
            BotSessionService sessionService,
            WalletService walletService,
            TelegramCustomerRepository customerRepository,
            OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            @Lazy OrderService orderService,
            PaymentConfigRepository paymentConfigRepository,
            NotificationService notificationService,
            BotMessageSender messageSender,
            BotConfig botConfig,
            CheckoutFacade checkoutFacade,
            OrderCancellationService cancellationService,
            com.botshop.voucher.service.VoucherService voucherService) {
        this(productRepository, productService, sessionService, walletService, customerRepository,
                orderRepository, orderItemRepository, orderService, paymentConfigRepository,
                notificationService, messageSender, botConfig, checkoutFacade, cancellationService,
                voucherService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OrderBotHandler(ProductRepository productRepository,
            ProductService productService,
            BotSessionService sessionService,
            WalletService walletService,
            TelegramCustomerRepository customerRepository,
            OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            @Lazy OrderService orderService,
            PaymentConfigRepository paymentConfigRepository,
            NotificationService notificationService,
            BotMessageSender messageSender,
            BotConfig botConfig,
            CheckoutFacade checkoutFacade,
            OrderCancellationService cancellationService,
            com.botshop.voucher.service.VoucherService voucherService,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            com.botshop.supplier.service.SupplierSyncService supplierSyncService) {
        this.productRepository = productRepository;
        this.productService = productService;
        this.sessionService = sessionService;
        this.walletService = walletService;
        this.customerRepository = customerRepository;
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.orderService = orderService;
        this.paymentConfigRepository = paymentConfigRepository;
        this.notificationService = notificationService;
        this.messageSender = messageSender;
        this.botConfig = botConfig;
        this.checkoutFacade = checkoutFacade;
        this.cancellationService = cancellationService;
        this.voucherService = voucherService;
        this.supplierSyncService = supplierSyncService;
    }

    public void handleQuantityInput(AbsSender sender, long chatId, String messageText, UserSession session,
            Update update) {
        try {
            int quantity = Integer.parseInt(messageText.trim());
            if (quantity <= 0) {
                messageSender.sendMessageToUser(sender, chatId, "Vui lòng nhập số lượng lớn hơn 0.");
                return;
            }

            Product product = productRepository.findById(session.getProductId()).orElse(null);
            if (product != null && supplierSyncService != null) {
                product = supplierSyncService.refreshProductLiveIfExternal(product, false);
            }
            if (product != null && "EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode()) && quantity > 100) {
                messageSender.sendMessageToUser(sender, chatId,
                        "⚠️ Mỗi đơn hàng cho sản phẩm này chỉ hỗ trợ tối đa **100** sản phẩm. Vui lòng nhập số lượng từ **1 đến 100**.");
                return;
            }
            if (product == null || productService.getAvailableStock(product) <= 0) {
                messageSender.sendMessageToUser(sender, chatId,
                        "❌ **SẢN PHẨM HIỆN ĐÃ HẾT HÀNG!**\n\nSản phẩm này trong kho đã được bán hết. Vui lòng quay lại sau khi shop nhập thêm hàng nhé!");
                sessionService.clearSession(chatId);
                return;
            }

            int availableStock = productService.getAvailableStock(product);
            if (availableStock <= 0) {
                String remainingTime = productService.getPendingRemainingTimeStr(product.getId());
                messageSender.sendMessageToUser(sender, chatId, "⏳ **SẢN PHẨM ĐANG ĐƯỢC GIỮ CHỖ THANH TOÁN!**\n\n"
                        + "Tất cả sản phẩm đang được khách hàng khác giữ chỗ thanh toán (còn khoảng **" + remainingTime
                        + "**).\n"
                        + "👉 Vui lòng quay lại kiểm tra sau **" + remainingTime + "** nhé!");
                sessionService.clearSession(chatId);
                return;
            }

            if (quantity > availableStock) {
                int reserved = productService.getReservedStock(product);
                String remainingTime = productService.getPendingRemainingTimeStr(product.getId());
                messageSender.sendMessageToUser(sender, chatId, "⚠️ **SỐ LƯỢNG KHẢ DỤNG KHÔNG ĐỦ!**\n\n"
                        + "- Số lượng bạn cần mua: " + quantity + "\n"
                        + "- Số lượng còn có thể mua ngay: **" + availableStock + "**\n"
                        + "- Số lượng đang bị giữ chỗ: " + reserved + " (còn khoảng " + remainingTime + ")\n\n"
                        + "👉 Vui lòng nhập số lượng từ **1 đến " + availableStock + "** hoặc quay lại sau nhé!");
                return;
            }

            BigDecimal totalAmount = product.getPrice().multiply(BigDecimal.valueOf(quantity));
            session.setQuantity(quantity);
            session.setVoucherCode(null);
            session.setState(SessionState.IDLE);
            String nonce = issueCheckoutNonce(session);
            sessionService.updateSession(chatId, session);

            String formattedTotal = String.format("%,d", totalAmount.longValue());
            String formattedBalance = String.format("%,d", walletService.getBalance(chatId).longValue());

            String text = "🧾 **XÁC NHẬN ĐƠN HÀNG**\n\n" + "Sản phẩm: " + product.getName() + "\n" + "Số lượng: "
                    + quantity + "\n" + "Tổng tiền: **" + formattedTotal + "đ**\n\n" + "Số dư ví hiện tại: **"
                    + formattedBalance + "đ**\n\n" + "Vui lòng chọn hình thức thanh toán bên dưới:";

            InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
            List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

            List<InlineKeyboardButton> row1 = new ArrayList<>();
            InlineKeyboardButton bankButton = new InlineKeyboardButton();
            bankButton.setText("🏦 Chuyển khoản Ngân hàng");
            bankButton.setCallbackData(PAY_BANK_PREFIX + nonce);
            row1.add(bankButton);

            List<InlineKeyboardButton> row2 = new ArrayList<>();
            InlineKeyboardButton walletButton = new InlineKeyboardButton();
            walletButton.setText("💳 Thanh toán qua Ví Bot");
            walletButton.setCallbackData(PAY_WALLET_PREFIX + nonce);
            row2.add(walletButton);

            List<InlineKeyboardButton> row3 = new ArrayList<>();
            InlineKeyboardButton voucherButton = new InlineKeyboardButton();
            voucherButton.setText("🎟️ Nhập mã giảm giá");
            voucherButton.setCallbackData(VOUCHER_INPUT_PREFIX + nonce);
            row3.add(voucherButton);

            List<InlineKeyboardButton> row4 = new ArrayList<>();
            InlineKeyboardButton cancelButton = new InlineKeyboardButton();
            cancelButton.setText("❌ Hủy đơn");
            cancelButton.setCallbackData("PAY_CANCEL");
            row4.add(cancelButton);

            rowsInline.add(row1);
            rowsInline.add(row2);
            rowsInline.add(row3);
            rowsInline.add(row4);
            markupInline.setKeyboard(rowsInline);

            SendMessage message = new SendMessage();
            message.setChatId(String.valueOf(chatId));
            message.setText(text);
            message.setParseMode("Markdown");
            message.setReplyMarkup(markupInline);

            try {
                sender.execute(message);
            } catch (Exception e) {
                System.err.println("Lỗi gửi tin nhắn: " + e.getMessage());
            }

        } catch (NumberFormatException e) {
            messageSender.sendMessageToUser(sender, chatId, "Vui lòng chỉ nhập số (VD: 2).");
        }
    }

    public void handleVoucherRequest(AbsSender sender, long chatId, String callData) {
        UserSession session = requireFreshSession(sender, chatId, callData);
        if (session == null) {
            return;
        }

        session.setState(SessionState.AWAITING_VOUCHER_CODE);
        sessionService.updateSession(chatId, session);

        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();
        List<InlineKeyboardButton> row1 = new ArrayList<>();
        InlineKeyboardButton cancelBtn = new InlineKeyboardButton();
        cancelBtn.setText("❌ Bỏ qua / Hủy");
        cancelBtn.setCallbackData("PAY_CANCEL");
        row1.add(cancelBtn);
        rowsInline.add(row1);
        markupInline.setKeyboard(rowsInline);

        SendMessage message = new SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText("🎟️ **NHẬP MÃ GIẢM GIÁ**\n\nVui lòng gửi mã giảm giá của bạn vào chat:");
        message.setParseMode("Markdown");
        message.setReplyMarkup(markupInline);

        try {
            sender.execute(message);
        } catch (Exception e) {
            System.err.println("Lỗi gửi tin nhắn: " + e.getMessage());
        }
    }

    public void handleVoucherCodeInput(AbsSender sender, long chatId, String messageText, UserSession session,
            Update update) {
        if (session.getProductId() == null || session.getQuantity() == null) {
            messageSender.sendMessageToUser(sender, chatId, "Phiên giao dịch đã hết hạn, vui lòng đặt lại đơn hàng.");
            return;
        }

        String code = messageText.trim().toUpperCase();
        Product product = productRepository.findById(session.getProductId()).orElse(null);
        if (product != null && supplierSyncService != null) {
            product = supplierSyncService.refreshProductLiveIfExternal(product, true);
        }
        if (product == null) {
            messageSender.sendMessageToUser(sender, chatId, "Sản phẩm không tồn tại hoặc đã bị xóa.");
            sessionService.clearSession(chatId);
            return;
        }

        TelegramCustomer customer = customerRepository.findByTelegramId(chatId).orElseGet(() -> {
            TelegramCustomer newCustomer = TelegramCustomer.builder()
                    .telegramId(chatId)
                    .isDeleted(false)
                    .totalOrders(0)
                    .totalSpent(BigDecimal.ZERO)
                    .build();
            if (update.hasMessage() && update.getMessage().getFrom() != null) {
                newCustomer.setFirstName(update.getMessage().getFrom().getFirstName());
                newCustomer.setLastName(update.getMessage().getFrom().getLastName());
                newCustomer.setUsername(update.getMessage().getFrom().getUserName());
            }
            return customerRepository.save(newCustomer);
        });

        BigDecimal subtotal = product.getPrice().multiply(BigDecimal.valueOf(session.getQuantity()));

        try {
            BigDecimal discount = voucherService.validateAndCalculateDiscount(code, customer.getId(), chatId,
                    product.getId(), subtotal);
            session.setVoucherCode(code);
            session.setState(SessionState.IDLE);
            // Nonce mới: nút ở tin xác nhận chưa áp mã trở thành tin cũ
            String nonce = issueCheckoutNonce(session);
            sessionService.updateSession(chatId, session);

            BigDecimal finalTotal = subtotal.subtract(discount);
            if (finalTotal.compareTo(BigDecimal.ZERO) < 0)
                finalTotal = BigDecimal.ZERO;

            String formattedSubtotal = String.format("%,d", subtotal.longValue());
            String formattedDiscount = String.format("%,d", discount.longValue());
            String formattedTotal = String.format("%,d", finalTotal.longValue());
            String formattedBalance = String.format("%,d", walletService.getBalance(chatId).longValue());

            String text = "🎉 **ÁP DỤNG MÃ GIẢM GIÁ THÀNH CÔNG!**\n\n"
                    + "Mã giảm giá: `" + code + "`\n"
                    + "Tiền hàng: " + formattedSubtotal + "đ\n"
                    + "Giảm giá: **-" + formattedDiscount + "đ**\n"
                    + "Tổng thanh toán: **" + formattedTotal + "đ**\n\n"
                    + "Số dư ví hiện tại: **" + formattedBalance + "đ**\n\n"
                    + "Vui lòng chọn hình thức thanh toán bên dưới:";

            InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
            List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

            if (finalTotal.compareTo(BigDecimal.ZERO) == 0) {
                List<InlineKeyboardButton> row1 = new ArrayList<>();
                InlineKeyboardButton freeButton = new InlineKeyboardButton();
                freeButton.setText("🎁 Nhận tài khoản ngay (0đ)");
                freeButton.setCallbackData(PAY_FREE_PREFIX + nonce);
                row1.add(freeButton);

                List<InlineKeyboardButton> row2 = new ArrayList<>();
                InlineKeyboardButton cancelButton = new InlineKeyboardButton();
                cancelButton.setText("❌ Hủy đơn");
                cancelButton.setCallbackData("PAY_CANCEL");
                row2.add(cancelButton);

                rowsInline.add(row1);
                rowsInline.add(row2);
            } else {
                List<InlineKeyboardButton> row1 = new ArrayList<>();
                InlineKeyboardButton bankButton = new InlineKeyboardButton();
                bankButton.setText("🏦 Chuyển khoản Ngân hàng");
                bankButton.setCallbackData(PAY_BANK_PREFIX + nonce);
                row1.add(bankButton);

                List<InlineKeyboardButton> row2 = new ArrayList<>();
                InlineKeyboardButton walletButton = new InlineKeyboardButton();
                walletButton.setText("💳 Thanh toán qua Ví Bot");
                walletButton.setCallbackData(PAY_WALLET_PREFIX + nonce);
                row2.add(walletButton);

                List<InlineKeyboardButton> row3 = new ArrayList<>();
                InlineKeyboardButton cancelButton = new InlineKeyboardButton();
                cancelButton.setText("❌ Hủy đơn");
                cancelButton.setCallbackData("PAY_CANCEL");
                row3.add(cancelButton);

                rowsInline.add(row1);
                rowsInline.add(row2);
                rowsInline.add(row3);
            }
            markupInline.setKeyboard(rowsInline);

            SendMessage message = new SendMessage();
            message.setChatId(String.valueOf(chatId));
            message.setText(text);
            message.setParseMode("Markdown");
            message.setReplyMarkup(markupInline);

            try {
                sender.execute(message);
            } catch (Exception e) {
                System.err.println("Lỗi gửi tin nhắn: " + e.getMessage());
            }

        } catch (Exception e) {
            session.setState(SessionState.IDLE);
            sessionService.updateSession(chatId, session);

            messageSender.sendMessageToUser(sender, chatId, "❌ " + e.getMessage()
                    + "\n👉 Vui lòng chọn phương thức thanh toán hoặc nhấn [❌ Hủy đơn] để đặt lại.");
        }
    }

    public void processBankPayment(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();

        // Kiểm tra trước khi sửa tin: tin cũ phải giữ nguyên để khách còn đọc được
        String callData = update.getCallbackQuery().getData();
        UserSession session = requireFreshSession(sender, chatId, callData);
        if (session == null) {
            return;
        }

        messageSender.editMessage(sender, chatId, messageId,
                "⏳ Đang tạo mã QR thanh toán, vui lòng chờ trong giây lát...", null);

        Product product = productRepository.findById(session.getProductId()).orElse(null);
        if (product != null && supplierSyncService != null) {
            product = supplierSyncService.refreshProductLiveIfExternal(product, true);
        }
        int availableStock = productService.getAvailableStock(product);
        if (product == null || availableStock < session.getQuantity()) {
            messageSender.sendMessageToUser(sender, chatId, "Xin lỗi, sản phẩm hiện chỉ còn " + availableStock
                    + " sản phẩm khả dụng. Vui lòng đặt lại đơn hàng.");
            return;
        }

        TelegramCustomer customer = customerRepository.findByTelegramId(chatId).orElseGet(() -> {
            TelegramCustomer newCustomer = new TelegramCustomer();
            newCustomer.setTelegramId(chatId);
            newCustomer.setFirstName(update.getCallbackQuery().getFrom().getFirstName());
            newCustomer.setLastName(update.getCallbackQuery().getFrom().getLastName());
            newCustomer.setUsername(update.getCallbackQuery().getFrom().getUserName());
            return customerRepository.save(newCustomer);
        });

        OrderTable order;
        try {
            CheckoutFacade.CheckoutResult result = checkoutFacade.checkoutOnce(chatId, product.getId(),
                    session.getQuantity(), "BANK_TRANSFER", checkoutRequestId(chatId, callData),
                    session.getVoucherCode());
            if (result.duplicate()) {
                return; // Lượt bấm trước đã tạo đơn và gửi QR
            }
            order = result.order();
        } catch (Exception e) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Lỗi tạo đơn hàng: " + e.getMessage());
            return;
        }

        String orderCode = order.getOrderCode();
        BigDecimal subtotal = order.getSubtotalAmount();
        BigDecimal fee = order.getFeeAmount();
        BigDecimal total = order.getTotalAmount();

        sessionService.clearSession(chatId);

        PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
        String bankName = config != null ? config.getBankName() : "Chưa cấu hình";
        String bankCode = config != null ? config.getBankCode() : null;
        String accNum = config != null ? config.getAccountNumber() : "Chưa cấu hình";
        String accName = config != null ? config.getAccountHolder() : "Chưa cấu hình";

        int timeout = (config != null && config.getPaymentTimeoutMinutes() != null
                && config.getPaymentTimeoutMinutes() > 0)
                        ? config.getPaymentTimeoutMinutes()
                        : 5;

        String bankInfo;
        BigDecimal discount = order.getDiscountAmount() != null ? order.getDiscountAmount() : BigDecimal.ZERO;

        StringBuilder sb = new StringBuilder("💳 **HƯỚNG DẪN THANH TOÁN ĐƠN HÀNG**\n\n");
        sb.append("Mã đơn hàng: `").append(orderCode).append("`\n");
        sb.append("Tiền hàng: **").append(String.format("%,d", subtotal.longValue())).append("đ**\n");
        if (discount.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("Mã giảm giá (").append(order.getVoucherCode()).append("): **-")
                    .append(String.format("%,d", discount.longValue())).append("đ**\n");
        }
        if (fee != null && fee.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("Phí giao dịch: **").append(String.format("%,d", fee.longValue())).append("đ**\n");
        }
        sb.append("Tổng thanh toán: **").append(String.format("%,d", total.longValue())).append("đ**\n\n");
        sb.append("🏦 **THÔNG TIN CHUYỂN KHOẢN:**\n");
        sb.append("- Ngân hàng: ").append(bankName).append("\n");
        sb.append("- Số TK: `").append(accNum).append("`\n");
        sb.append("- Chủ TK: ").append(accName).append("\n");
        sb.append("- Số tiền: `").append(total.longValue()).append("`\n");
        sb.append("- Nội dung CK: `").append(orderCode).append("`\n\n");
        sb.append("_(⚠️ Vui lòng chuyển khoản đúng số tiền và nội dung trong vòng ").append(timeout)
                .append(" phút. Sau ").append(timeout).append(" phút đơn sẽ tự động hủy và hoàn trả tồn kho)_");
        bankInfo = sb.toString();

        InlineKeyboardMarkup qrMarkup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> qrRows = new ArrayList<>();
        List<InlineKeyboardButton> qrRow1 = new ArrayList<>();
        InlineKeyboardButton cancelOrderBtn = new InlineKeyboardButton();
        cancelOrderBtn.setText("❌ Hủy đơn hàng này");
        cancelOrderBtn.setCallbackData("CANCEL_ORD_" + orderCode);
        qrRow1.add(cancelOrderBtn);
        qrRows.add(qrRow1);
        qrMarkup.setKeyboard(qrRows);

        Integer qrMsgId = messageSender.sendVietQR(sender, chatId, bankName, bankCode, accNum, accName, order.getTotalAmount(),
                orderCode, bankInfo, qrMarkup);
        if (qrMsgId != null) {
            messageSender.deleteMessage(sender, chatId, (int) messageId);
            order.setTelegramMessageId(qrMsgId);
            orderRepository.save(order);
        }

        notificationService.createNotification(
                "Đơn hàng mới",
                "Đơn hàng " + orderCode + " vừa được đặt qua Ngân hàng.",
                "ORDER",
                orderCode);
    }

    public void processWalletPayment(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();

        String callData = update.getCallbackQuery().getData();
        UserSession session = requireFreshSession(sender, chatId, callData);
        if (session == null) {
            return;
        }

        messageSender.editMessage(sender, chatId, messageId,
                "⏳ Đang xử lý thanh toán ví, vui lòng chờ trong giây lát...", null);

        Product product = productRepository.findById(session.getProductId()).orElse(null);
        if (product != null && supplierSyncService != null) {
            product = supplierSyncService.refreshProductLiveIfExternal(product, true);
        }
        if (product == null) {
            messageSender.sendMessageToUser(sender, chatId,
                    "❌ Sản phẩm không tồn tại hoặc đã bị xóa. Vui lòng đặt lại đơn hàng.");
            return;
        }

        int availableStock = productService.getAvailableStock(product);
        if (availableStock < session.getQuantity()) {
            messageSender.sendMessageToUser(sender, chatId, "Xin lỗi, sản phẩm hiện chỉ còn " + availableStock
                    + " sản phẩm khả dụng. Vui lòng đặt lại đơn hàng.");
            return;
        }

        TelegramCustomer customer = customerRepository.findByTelegramId(chatId).orElseGet(() -> {
            TelegramCustomer newCustomer = new TelegramCustomer();
            newCustomer.setTelegramId(chatId);
            newCustomer.setFirstName(update.getCallbackQuery().getFrom().getFirstName());
            newCustomer.setLastName(update.getCallbackQuery().getFrom().getLastName());
            newCustomer.setUsername(update.getCallbackQuery().getFrom().getUserName());
            return customerRepository.save(newCustomer);
        });

        OrderTable order;
        try {
            CheckoutFacade.CheckoutResult result = checkoutFacade.checkoutOnce(chatId, product.getId(),
                    session.getQuantity(), "WALLET", checkoutRequestId(chatId, callData), session.getVoucherCode());
            if (result.duplicate()) {
                return; // Lượt bấm trước đã trừ ví và báo khách
            }
            order = result.order();
        } catch (Exception e) {
            log.error("Lỗi thanh toán ví: telegramId={}, productId={}, quantity={}",
                    chatId, session.getProductId(), session.getQuantity(), e);

            String errorMsg = (e.getMessage() != null && !e.getMessage().isBlank())
                    ? e.getMessage()
                    : "Hệ thống gặp sự cố trong quá trình xử lý, vui lòng thử lại sau";

            messageSender.sendMessageToUser(sender, chatId, "❌ Thanh toán Ví thất bại: " + errorMsg);
            return;
        }

        sessionService.clearSession(chatId);

        String formattedPaidAmount = String.format("%,d", order.getTotalAmount().longValue());
        messageSender
                .editMessage(
                        sender, chatId, messageId, "✅ Đã thanh toán " + formattedPaidAmount + "đ từ Ví cho đơn hàng `"
                                + order.getOrderCode() + "` thành công!\nHệ thống đang tự động gửi hàng cho bạn...",
                        null);
        notificationService.createNotification(
                "Đơn hàng mới (Ví)",
                "Đơn hàng " + order.getOrderCode() + " vừa được thanh toán bằng Ví Bot.",
                "ORDER",
                order.getOrderCode());
    }

    private String issueCheckoutNonce(UserSession session) {
        String nonce = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        session.setCheckoutNonce(nonce);
        return nonce;
    }

    static String nonceOf(String callData) {
        if (callData == null) {
            return null;
        }
        int separator = callData.indexOf(':');
        return separator >= 0 && separator < callData.length() - 1 ? callData.substring(separator + 1) : null;
    }

    static String checkoutRequestId(long chatId, String callData) {
        return "CHK_" + chatId + "_" + nonceOf(callData);
    }

    // null = tin nhắn cũ hoặc phiên hết hạn (đã báo khách)
    private UserSession requireFreshSession(AbsSender sender, long chatId, String callData) {
        UserSession session = sessionService.getSession(chatId);
        String nonce = nonceOf(callData);
        if (session.getProductId() == null || session.getQuantity() == null
                || nonce == null || !nonce.equals(session.getCheckoutNonce())) {
            messageSender.sendMessageToUser(sender, chatId, STALE_CHECKOUT_MESSAGE);
            return null;
        }
        return session;
    }

    public void handleOrderCancellation(AbsSender sender, Update update, String callData) {
        Long clickerId = update.getCallbackQuery().getFrom().getId();
        String orderCode = callData.substring("CANCEL_ORD_".length());
        OrderTable order = orderRepository.findByOrderCode(orderCode).orElse(null);
        if (order == null)
            return;

        boolean isOwner = order.getCustomerTelegramId() != null && order.getCustomerTelegramId().equals(clickerId);
        boolean isAdmin = botConfig.isAdminUser(clickerId);

        if (!isOwner && !isAdmin) {
            messageSender.sendMessageToUser(sender, clickerId, "⛔ Bạn không có quyền hủy đơn hàng này!");
            return;
        }

        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        int targetMsgId = (order.getTelegramMessageId() != null) ? order.getTelegramMessageId() : (int) messageId;

        OrderCancellationService.CancelResult res = cancellationService.cancelPendingOrder(orderCode, "CANCELLED");
        if (res == OrderCancellationService.CancelResult.CANCELLED) {
            messageSender.deleteMessage(sender, chatId, targetMsgId);
            messageSender.sendMessageToUser(sender, chatId, "❌ Đơn hàng `" + orderCode + "` đã được hủy thành công.");
        } else if (res == OrderCancellationService.CancelResult.ALREADY_CANCELLED) {
            messageSender.deleteMessage(sender, chatId, targetMsgId);
            messageSender.sendMessageToUser(sender, chatId, "❌ Đơn hàng `" + orderCode + "` đã được hủy trước đó.");
        } else {
            messageSender.sendMessageToUser(sender, chatId,
                    "⚠️ Không thể hủy đơn hàng này (đơn đã được thanh toán hoặc không ở trạng thái chờ).");
        }
    }
}
