package com.botshop.bot.handlers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.bot.SessionState;
import com.botshop.bot.UserSession;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.wallet.service.WalletService;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.product.service.ProductService;

@Component
public class OrderBotHandler {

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

    public OrderBotHandler(ProductRepository productRepository, ProductService productService,
            BotSessionService sessionService, WalletService walletService,
            TelegramCustomerRepository customerRepository, OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            @org.springframework.context.annotation.Lazy OrderService orderService,
            PaymentConfigRepository paymentConfigRepository, NotificationService notificationService,
            BotMessageSender messageSender) {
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
    }

    public void handleQuantityInput(AbsSender sender, long chatId, String messageText, UserSession session, Update update) {
        try {
            int quantity = Integer.parseInt(messageText.trim());
            if (quantity <= 0) {
                messageSender.sendMessageToUser(sender, chatId, "Vui lòng nhập số lượng lớn hơn 0.");
                return;
            }

            Product product = productRepository.findById(session.getProductId()).orElse(null);
            if (product == null || product.getStockCount() <= 0) {
                messageSender.sendMessageToUser(sender, chatId, "❌ **SẢN PHẨM HIỆN ĐÃ HẾT HÀNG!**\n\nSản phẩm này trong kho đã được bán hết. Vui lòng quay lại sau khi shop nhập thêm hàng nhé!");
                sessionService.clearSession(chatId);
                return;
            }

            int availableStock = productService.getAvailableStock(product);
            if (availableStock <= 0) {
                String remainingTime = productService.getPendingRemainingTimeStr(product.getId());
                messageSender.sendMessageToUser(sender, chatId, "⏳ **SẢN PHẨM ĐANG ĐƯỢC GIỮ CHỖ THANH TOÁN!**\n\n"
                        + "Tất cả sản phẩm đang được khách hàng khác giữ chỗ thanh toán (còn khoảng **" + remainingTime + "**).\n"
                        + "👉 Vui lòng quay lại kiểm tra sau **" + remainingTime + "** nhé!");
                sessionService.clearSession(chatId);
                return;
            }

            if (quantity > availableStock) {
                int reserved = product.getStockCount() - availableStock;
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
            session.setState(SessionState.IDLE);
            sessionService.updateSession(chatId, session);

            String text = "🧾 **XÁC NHẬN ĐƠN HÀNG**\n\n" + "Sản phẩm: " + product.getName() + "\n" + "Số lượng: "
                    + quantity + "\n" + "Tổng tiền: **" + totalAmount + "đ**\n\n" + "Số dư ví hiện tại: **"
                    + walletService.getBalance(chatId) + "đ**\n\n" + "Vui lòng chọn hình thức thanh toán bên dưới:";

            InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
            List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

            List<InlineKeyboardButton> row1 = new ArrayList<>();
            InlineKeyboardButton bankButton = new InlineKeyboardButton();
            bankButton.setText("🏦 Chuyển khoản Ngân hàng");
            bankButton.setCallbackData("PAY_BANK");
            row1.add(bankButton);

            List<InlineKeyboardButton> row2 = new ArrayList<>();
            InlineKeyboardButton walletButton = new InlineKeyboardButton();
            walletButton.setText("💳 Thanh toán qua Ví Bot");
            walletButton.setCallbackData("PAY_WALLET");
            row2.add(walletButton);

            List<InlineKeyboardButton> row3 = new ArrayList<>();
            InlineKeyboardButton cancelButton = new InlineKeyboardButton();
            cancelButton.setText("❌ Hủy đơn");
            cancelButton.setCallbackData("PAY_CANCEL");
            row3.add(cancelButton);

            rowsInline.add(row1);
            rowsInline.add(row2);
            rowsInline.add(row3);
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

    public void processBankPayment(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();

        UserSession session = sessionService.getSession(chatId);
        if (session.getProductId() == null || session.getQuantity() == null) {
            messageSender.sendMessageToUser(sender, chatId, "Phiên giao dịch đã hết hạn, vui lòng đặt lại đơn hàng.");
            return;
        }

        Product product = productRepository.findById(session.getProductId()).orElse(null);
        int availableStock = productService.getAvailableStock(product);
        if (product == null || availableStock < session.getQuantity()) {
            messageSender.sendMessageToUser(sender, chatId, "Xin lỗi, sản phẩm hiện chỉ còn " + availableStock + " sản phẩm khả dụng. Vui lòng đặt lại đơn hàng.");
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

        com.botshop.payment.entity.PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
        String bankName = config != null ? config.getBankName() : "Chưa cấu hình";
        String accNum = config != null ? config.getAccountNumber() : "Chưa cấu hình";
        String accName = config != null ? config.getAccountHolder() : "Chưa cấu hình";

        BigDecimal subtotal = product.getPrice().multiply(BigDecimal.valueOf(session.getQuantity()));
        BigDecimal fee = BigDecimal.ZERO;
        if (config != null && config.getBankFeeAmount() != null && config.getBankFeeAmount().compareTo(BigDecimal.ZERO) > 0) {
            if ("PERCENT".equalsIgnoreCase(config.getBankFeeType())) {
                fee = subtotal.multiply(config.getBankFeeAmount()).divide(BigDecimal.valueOf(100), 0, java.math.RoundingMode.HALF_UP);
            } else {
                fee = config.getBankFeeAmount();
            }
        }
        BigDecimal total = subtotal.add(fee);

        OrderTable order = new OrderTable();
        String orderCode = "ORD_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        order.setOrderCode(orderCode);
        order.setCustomer(customer);
        order.setSubtotalAmount(subtotal);
        order.setFeeAmount(fee);
        order.setTotalAmount(total);
        order.setStatus("PENDING");
        order.setDeliveryMode(product.getDeliveryMode());
        order.setPaymentMethod("BANK_TRANSFER");
        orderRepository.save(order);

        OrderItem orderItem = new OrderItem();
        orderItem.setOrder(order);
        orderItem.setProduct(product);
        orderItem.setQuantity(session.getQuantity());
        orderItem.setUnitPrice(product.getPrice());
        orderItem.setSubtotal(subtotal);
        orderItemRepository.save(orderItem);

        customer.setTotalOrders(customer.getTotalOrders() + 1);
        customerRepository.save(customer);

        sessionService.clearSession(chatId);

        int timeout = (config != null && config.getPaymentTimeoutMinutes() != null && config.getPaymentTimeoutMinutes() > 0)
                ? config.getPaymentTimeoutMinutes()
                : 5;

        String bankInfo;
        if (fee.compareTo(BigDecimal.ZERO) > 0) {
            bankInfo = "🎉 **ĐẶT HÀNG THÀNH CÔNG!**\n\n" + "Mã đơn hàng: `" + orderCode + "`\n"
                    + "- Tiền hàng: " + String.format("%,d", subtotal.longValue()) + "đ\n"
                    + "- Phí giao dịch (CK): +" + String.format("%,d", fee.longValue()) + "đ\n"
                    + "👉 **Tổng cần thanh toán: " + String.format("%,d", total.longValue()) + "đ**\n\n"
                    + "🏦 **THÔNG TIN CHUYỂN KHOẢN:**\n" + "- Ngân hàng: " + bankName + "\n" + "- Số TK: `" + accNum + "`\n"
                    + "- Chủ TK: " + accName + "\n" + "- Số tiền: `" + total.longValue() + "`\n" + "- Nội dung CK: `" + orderCode + "`\n\n"
                    + "_(⚠️ Vui lòng chuyển khoản trong vòng " + timeout + " phút. Sau " + timeout + " phút đơn sẽ tự động hủy và hoàn trả tồn kho)_";
        } else {
            bankInfo = "🎉 **ĐẶT HÀNG THÀNH CÔNG!**\n\n" + "Mã đơn hàng: `" + orderCode + "`\n"
                    + "Tổng số tiền cần thanh toán: **" + String.format("%,d", total.longValue()) + "đ**\n\n"
                    + "🏦 **THÔNG TIN CHUYỂN KHOẢN:**\n" + "- Ngân hàng: " + bankName + "\n" + "- Số TK: `" + accNum + "`\n"
                    + "- Chủ TK: " + accName + "\n" + "- Số tiền: `" + total.longValue() + "`\n" + "- Nội dung CK: `" + orderCode + "`\n\n"
                    + "_(⚠️ Vui lòng chuyển khoản trong vòng " + timeout + " phút. Sau " + timeout + " phút đơn sẽ tự động hủy và hoàn trả tồn kho)_";
        }

        try {
            sender.execute(new org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage(String.valueOf(chatId), (int) messageId));
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            e.printStackTrace();
        }

        InlineKeyboardMarkup qrMarkup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> qrRows = new ArrayList<>();
        List<InlineKeyboardButton> qrRow1 = new ArrayList<>();
        InlineKeyboardButton cancelOrderBtn = new InlineKeyboardButton();
        cancelOrderBtn.setText("❌ Hủy đơn hàng này");
        cancelOrderBtn.setCallbackData("CANCEL_ORD_" + orderCode);
        qrRow1.add(cancelOrderBtn);
        qrRows.add(qrRow1);
        qrMarkup.setKeyboard(qrRows);

        Integer qrMsgId = messageSender.sendVietQR(sender, chatId, bankName, accNum, accName, order.getTotalAmount(), orderCode, bankInfo, qrMarkup);
        if (qrMsgId != null) {
            order.setTelegramMessageId(qrMsgId);
            orderRepository.save(order);
        }
        
        notificationService.createNotification(
            "Đơn hàng mới", 
            "Đơn hàng " + orderCode + " vừa được đặt qua Ngân hàng.", 
            "ORDER", 
            orderCode
        );
    }

    public void processWalletPayment(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();

        UserSession session = sessionService.getSession(chatId);
        if (session.getProductId() == null || session.getQuantity() == null) {
            messageSender.sendMessageToUser(sender, chatId, "Phiên giao dịch đã hết hạn, vui lòng đặt lại đơn hàng.");
            return;
        }

        Product product = productRepository.findById(session.getProductId()).orElse(null);
        int availableStock = productService.getAvailableStock(product);
        if (product == null || availableStock < session.getQuantity()) {
            messageSender.sendMessageToUser(sender, chatId, "Xin lỗi, sản phẩm hiện chỉ còn " + availableStock + " sản phẩm khả dụng. Vui lòng đặt lại đơn hàng.");
            return;
        }

        BigDecimal totalAmount = product.getPrice().multiply(BigDecimal.valueOf(session.getQuantity()));
        BigDecimal currentBalance = walletService.getBalance(chatId);

        if (currentBalance.compareTo(totalAmount) < 0) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Số dư ví của bạn (" + currentBalance + "đ) không đủ để thanh toán đơn hàng ("
                    + totalAmount + "đ).\nVui lòng nạp thêm tiền hoặc chọn thanh toán Ngân hàng.");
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

        OrderTable order = new OrderTable();
        String orderCode = "ORD_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        order.setOrderCode(orderCode);
        order.setCustomer(customer);
        order.setSubtotalAmount(totalAmount);
        order.setFeeAmount(BigDecimal.ZERO);
        order.setTotalAmount(totalAmount);
        order.setStatus("PENDING");
        order.setDeliveryMode(product.getDeliveryMode());
        order.setPaymentMethod("WALLET");
        orderRepository.save(order);

        OrderItem orderItem = new OrderItem();
        orderItem.setOrder(order);
        orderItem.setProduct(product);
        orderItem.setQuantity(session.getQuantity());
        orderItem.setUnitPrice(product.getPrice());
        orderItem.setSubtotal(totalAmount);
        orderItemRepository.save(orderItem);

        customer.setTotalOrders(customer.getTotalOrders() + 1);
        customerRepository.save(customer);

        sessionService.clearSession(chatId);

        boolean success = walletService.purchase(chatId, totalAmount, order);

        if (success) {
            messageSender.editMessage(sender, chatId, messageId, "✅ Đã thanh toán " + totalAmount + "đ từ Ví cho đơn hàng `" + orderCode + "` thành công!\nHệ thống đang xử lý gửi hàng cho bạn...", null);
            notificationService.createNotification(
                "Đơn hàng mới (Ví)", 
                "Đơn hàng " + orderCode + " vừa được thanh toán bằng Ví Bot.", 
                "ORDER", 
                orderCode
            );
        } else {
            product.setStockCount(product.getStockCount() + session.getQuantity());
            productRepository.save(product);
            messageSender.editMessage(sender, chatId, messageId, "❌ Lỗi thanh toán ví. Vui lòng liên hệ Admin.", null);
        }
    }

    public void handleOrderConfirmation(AbsSender sender, long chatId, long messageId, String callData) {
        String orderCode = callData.substring("CONFIRM_ORD_".length());
        orderService.confirmPayment(orderCode);
        messageSender.editMessage(sender, chatId, messageId, "✅ Đã xác nhận thanh toán đơn " + orderCode + " và giao hàng.", null);
    }

    public void handleOrderCancellation(AbsSender sender, long chatId, long messageId, String callData) {
        String orderCode = callData.substring("CANCEL_ORD_".length());
        OrderTable order = orderRepository.findByOrderCode(orderCode).orElse(null);
        int targetMsgId = (order != null && order.getTelegramMessageId() != null) ? order.getTelegramMessageId() : (int) messageId;

        if (order != null && "PENDING".equals(order.getStatus())) {
            order.setStatus("CANCELLED");
            orderRepository.save(order);
            messageSender.deleteMessage(sender, chatId, targetMsgId);
            messageSender.sendMessageToUser(sender, chatId, "❌ Đơn hàng `" + orderCode + "` đã được hủy thành công.");
        } else if (order != null && "CANCELLED".equals(order.getStatus())) {
            messageSender.deleteMessage(sender, chatId, targetMsgId);
            messageSender.sendMessageToUser(sender, chatId, "❌ Đơn hàng `" + orderCode + "` đã được hủy trước đó.");
        } else {
            messageSender.sendMessageToUser(sender, chatId, "⚠️ Không thể hủy đơn hàng này (đơn đã được thanh toán thành công hoặc không tồn tại).");
        }
    }
}
