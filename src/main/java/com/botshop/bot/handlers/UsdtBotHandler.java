package com.botshop.bot.handlers;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.bot.MenuBuilder;
import com.botshop.bot.SessionState;
import com.botshop.bot.UserSession;
import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.entity.UsdtPaymentRequest;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.service.UsdtPaymentService;
import com.botshop.crypto.service.UsdtQrGenerator;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.CheckoutFacade;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.product.service.ProductService;
import com.botshop.supplier.service.SupplierSyncService;
import com.botshop.wallet.service.WalletService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
public class UsdtBotHandler {

    public static final String DEPOSIT_METHOD_BANK = "DEPOSIT_METHOD_BANK";
    public static final String DEPOSIT_METHOD_USDT = "DEPOSIT_METHOD_USDT";
    public static final String USDT_DEP_NET_PREFIX = "USDT_DEP_NET:";
    public static final String USDT_DEP_AMT_PREFIX = "USDT_DEP_AMT:";
    public static final String USDT_DEP_CANCEL_PREFIX = "USDT_DEP_CANCEL:";

    public static final String PAY_USDT_MENU_PREFIX = "PAY_USDT_MENU:";
    public static final String PAY_USDT_PREFIX = "PAY_USDT:";

    private final UsdtPaymentService usdtPaymentService;
    private final UsdtQrGenerator qrGenerator;
    private final WalletService walletService;
    private final BotSessionService sessionService;
    private final BotMessageSender messageSender;
    private final TelegramCustomerRepository customerRepository;
    private final ProductRepository productRepository;
    private final ProductService productService;
    private final CheckoutFacade checkoutFacade;
    private final OrderRepository orderRepository;
    private final com.botshop.order.service.OrderCancellationService cancellationService;
    private final NotificationService notificationService;
    private final SupplierSyncService supplierSyncService;

    @Autowired(required = false)
    private com.botshop.bot.i18n.BotLocaleService localeService;

    private boolean isEn(long chatId) {
        return localeService != null && localeService.isEnglish(chatId);
    }

    @Autowired
    public UsdtBotHandler(
            UsdtPaymentService usdtPaymentService,
            UsdtQrGenerator qrGenerator,
            WalletService walletService,
            BotSessionService sessionService,
            BotMessageSender messageSender,
            TelegramCustomerRepository customerRepository,
            ProductRepository productRepository,
            ProductService productService,
            CheckoutFacade checkoutFacade,
            OrderRepository orderRepository,
            com.botshop.order.service.OrderCancellationService cancellationService,
            NotificationService notificationService,
            @Autowired(required = false) SupplierSyncService supplierSyncService
    ) {
        this.usdtPaymentService = usdtPaymentService;
        this.qrGenerator = qrGenerator;
        this.walletService = walletService;
        this.sessionService = sessionService;
        this.messageSender = messageSender;
        this.customerRepository = customerRepository;
        this.productRepository = productRepository;
        this.productService = productService;
        this.checkoutFacade = checkoutFacade;
        this.orderRepository = orderRepository;
        this.cancellationService = cancellationService;
        this.notificationService = notificationService;
        this.supplierSyncService = supplierSyncService;
    }

    public boolean isUsdtAvailable() {
        UsdtPaymentConfig cfg = usdtPaymentService.getActiveConfig();
        return cfg != null && cfg.hasAnyReadyNetwork();
    }

    /**
     * Màn hình chọn cổng nạp USDT (giống ảnh mẫu: Pay with BEP20 / Pay with TRON(TRX) / Pay with Binance).
     */
    public void sendDepositUsdtNetworkMenu(AbsSender sender, long chatId, Long editMessageId) {
        boolean en = isEn(chatId);
        UsdtPaymentConfig cfg = usdtPaymentService.getActiveConfig();
        List<UsdtNetwork> networks = usdtPaymentService.getAvailableNetworks();
        if (networks.isEmpty()) {
            messageSender.sendMessageToUser(sender, chatId, en
                    ? "⚠️ USDT payments are currently disabled."
                    : "⚠️ Thanh toán USDT hiện đang tạm tắt.");
            return;
        }

        BigDecimal balanceVnd = walletService.getBalance(chatId);
        if (balanceVnd == null) balanceVnd = BigDecimal.ZERO;
        BigDecimal rate = cfg.getExchangeRateVnd() != null && cfg.getExchangeRateVnd().signum() > 0
                ? cfg.getExchangeRateVnd()
                : new BigDecimal("25500");
        BigDecimal approxUsdt = balanceVnd.divide(rate, 2, RoundingMode.DOWN);

        String text = en
                ? "💵 **DEPOSIT USDT TO WALLET**\n\n"
                        + "💰 USDT Balance: **" + approxUsdt.toPlainString() + " USDT**\n\n"
                        + "Choose a payment method:"
                : "💵 **NẠP USDT VÀO VÍ**\n\n"
                        + "💰 Số dư hiện tại: **" + String.format("%,d", balanceVnd.longValue()) + "đ** _(~" + approxUsdt.toPlainString() + " USDT)_\n"
                        + "💱 Tỷ giá quy đổi: **1 USDT = " + String.format("%,d", rate.longValue()) + "đ**\n\n"
                        + "Chọn phương thức thanh toán:";

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();
        for (UsdtNetwork net : networks) {
            rows.add(List.of(buildNetworkButton(net, USDT_DEP_NET_PREFIX + net.getCode())));
        }
        rows.add(List.of(MenuBuilder.emojiButton(en ? "Cancel" : "Hủy", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));
        markup.setKeyboard(rows);

        if (editMessageId != null) {
            messageSender.editMessage(sender, chatId, editMessageId, text, markup);
        } else {
            messageSender.sendMessageWithMarkup(sender, chatId, text, markup);
        }
    }

    public void handleDepositNetworkSelected(AbsSender sender, long chatId, long messageId, String callData) {
        boolean en = isEn(chatId);
        String code = callData.substring(USDT_DEP_NET_PREFIX.length());
        UsdtNetwork network = UsdtNetwork.fromCode(code);
        if (network == null) {
            messageSender.sendMessageToUser(sender, chatId, en ? "❌ Invalid payment network." : "❌ Mạng thanh toán không hợp lệ.");
            return;
        }

        UsdtPaymentConfig cfg = usdtPaymentService.getActiveConfig();
        BigDecimal minUsdt = cfg.getMinDepositUsdt() != null ? cfg.getMinDepositUsdt() : BigDecimal.ONE;
        BigDecimal rate = cfg.getExchangeRateVnd();

        UserSession session = sessionService.getSession(chatId);
        session.setState(SessionState.AWAITING_USDT_DEPOSIT_AMOUNT);
        session.setUsdtDepositNetwork(network.getCode());
        sessionService.updateSession(chatId, session);

        String text = en
                ? "💵 **DEPOSIT USDT — " + network.getButtonLabel().toUpperCase() + "**\n\n"
                        + "🔹 Minimum deposit: **" + minUsdt.stripTrailingZeros().toPlainString() + " USDT**\n\n"
                        + "👉 Choose an amount below or **type the USDT amount** you want to deposit _(e.g. `5` or `12.5`)_:"
                : "💵 **NẠP USDT — " + network.getButtonLabel().toUpperCase() + "**\n\n"
                        + "💱 Tỷ giá: **1 USDT = " + String.format("%,d", rate.longValue()) + "đ**\n"
                        + "🔹 Tối thiểu: **" + minUsdt.stripTrailingZeros().toPlainString() + " USDT**\n\n"
                        + "👉 Chọn nhanh mức nạp bên dưới hoặc **nhập số USDT** bạn muốn nạp _(VD: `5` hoặc `12.5`)_:";

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();
        rows.add(List.of(
                plainButton("5 USDT", USDT_DEP_AMT_PREFIX + network.getCode() + ":5"),
                plainButton("10 USDT", USDT_DEP_AMT_PREFIX + network.getCode() + ":10")
        ));
        rows.add(List.of(
                plainButton("20 USDT", USDT_DEP_AMT_PREFIX + network.getCode() + ":20"),
                plainButton("50 USDT", USDT_DEP_AMT_PREFIX + network.getCode() + ":50")
        ));
        rows.add(List.of(MenuBuilder.emojiButton(en ? "Cancel" : "Hủy", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));
        markup.setKeyboard(rows);

        messageSender.editMessage(sender, chatId, messageId, text, markup);
    }

    public void handleQuickDepositAmountCallback(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        String callData = update.getCallbackQuery().getData();
        String payload = callData.substring(USDT_DEP_AMT_PREFIX.length());
        String[] parts = payload.split(":");
        if (parts.length != 2) return;

        UsdtNetwork network = UsdtNetwork.fromCode(parts[0]);
        if (network == null) return;

        try {
            BigDecimal amount = new BigDecimal(parts[1]);
            ensureCustomerExists(chatId, update);
            createAndSendDepositQr(sender, chatId, network, amount, messageId);
        } catch (Exception e) {
            messageSender.sendMessageToUser(sender, chatId, "❌ " + e.getMessage());
        }
    }

    public void handleDepositUsdtAmountInput(AbsSender sender, long chatId, String messageText, UserSession session, Update update) {
        boolean en = isEn(chatId);
        UsdtNetwork network = UsdtNetwork.fromCode(session.getUsdtDepositNetwork());
        if (network == null) {
            sessionService.clearSession(chatId);
            messageSender.sendMessageToUser(sender, chatId, en
                    ? "⚠️ Your USDT deposit session has expired. Please try again."
                    : "⚠️ Phiên nạp USDT đã hết hạn. Vui lòng chọn lại.");
            return;
        }
        try {
            BigDecimal amount = new BigDecimal(messageText.trim().replace(",", "."));
            if (amount.signum() <= 0) {
                messageSender.sendMessageToUser(sender, chatId, en
                        ? "Please enter a USDT amount greater than 0 (e.g. 5 or 10.5)."
                        : "Vui lòng nhập số USDT lớn hơn 0 (VD: 5 hoặc 10.5).");
                return;
            }
            ensureCustomerExists(chatId, update);
            createAndSendDepositQr(sender, chatId, network, amount, null);
        } catch (NumberFormatException e) {
            messageSender.sendMessageToUser(sender, chatId, en
                    ? "Please enter a valid number (e.g. 5 or 10.5)."
                    : "Vui lòng chỉ nhập số USDT hợp lệ (VD: 5 hoặc 10.5).");
        } catch (Exception e) {
            messageSender.sendMessageToUser(sender, chatId, "❌ " + e.getMessage());
        }
    }

    private void createAndSendDepositQr(AbsSender sender, long chatId, UsdtNetwork network, BigDecimal usdtAmount, Long messageIdToDelete) {
        UsdtPaymentRequest req = usdtPaymentService.createDepositRequest(chatId, network, usdtAmount);
        sessionService.clearSession(chatId);

        boolean en = isEn(chatId);
        int timeoutMin = UsdtPaymentService.resolveTimeoutMinutes(usdtPaymentService.getActiveConfig());
        String htmlCaption = buildUsdtInvoiceHtml(
                en
                        ? "Wallet Deposit (+" + req.getBaseUsdtAmount().stripTrailingZeros().toPlainString() + " USDT)"
                        : "Nạp tiền vào ví (+" + String.format("%,d", req.getVndAmount().longValue()) + "đ)",
                null,
                req,
                timeoutMin,
                en
        );

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(List.of(List.of(
                MenuBuilder.emojiButton(en ? "Cancel Deposit" : "Hủy yêu cầu nạp", USDT_DEP_CANCEL_PREFIX + req.getRequestCode(), MenuBuilder.EMOJI_CANCEL)
        )));

        byte[] qrPng = qrGenerator.generatePng(req.getWalletAddress());
        Integer sentMsgId = messageSender.sendPhotoHtml(sender, chatId, qrPng, req.getRequestCode() + ".png", htmlCaption, markup);
        if (sentMsgId != null) {
            usdtPaymentService.attachTelegramMessageId(req.getId(), sentMsgId);
            if (messageIdToDelete != null) {
                messageSender.deleteMessage(sender, chatId, messageIdToDelete.intValue());
            }
        }
    }

    public void handleCancelUsdtDeposit(AbsSender sender, long chatId, long messageId, String callData) {
        boolean en = isEn(chatId);
        String reqCode = callData.substring(USDT_DEP_CANCEL_PREFIX.length());
        boolean cancelled = usdtPaymentService.cancelDepositRequest(reqCode, chatId);
        messageSender.deleteMessage(sender, chatId, (int) messageId);
        if (en) {
            messageSender.sendMessageToUser(sender, chatId, cancelled
                    ? "❌ Cancelled USDT deposit request `" + reqCode + "`."
                    : "ℹ️ USDT deposit request `" + reqCode + "` was already processed or expired.");
        } else {
            messageSender.sendMessageToUser(sender, chatId, cancelled
                    ? "❌ Đã hủy yêu cầu nạp USDT `" + reqCode + "`."
                    : "ℹ️ Yêu cầu nạp USDT `" + reqCode + "` đã được xử lý hoặc hết hạn trước đó.");
        }
    }

    /**
     * Hiện menu chọn 3 mạng USDT khi khách đang ở bước thanh toán đơn hàng trực tiếp.
     */
    public void sendOrderUsdtNetworkMenu(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        String callData = update.getCallbackQuery().getData();
        String nonce = callData.substring(PAY_USDT_MENU_PREFIX.length());

        UserSession session = sessionService.getSession(chatId);
        if (session.getProductId() == null || session.getQuantity() == null
                || session.getCheckoutNonce() == null || !session.getCheckoutNonce().equals(nonce)) {
            messageSender.sendMessageToUser(sender, chatId, OrderBotHandler.STALE_CHECKOUT_MESSAGE);
            return;
        }

        List<UsdtNetwork> networks = usdtPaymentService.getAvailableNetworks();
        if (networks.isEmpty()) {
            messageSender.sendMessageToUser(sender, chatId, "⚠️ Thanh toán USDT hiện đang tạm tắt.");
            return;
        }

        boolean en = isEn(chatId);
        UsdtPaymentConfig cfg = usdtPaymentService.getActiveConfig();
        String text = en
                ? "💵 **PAY ORDER WITH USDT**\n\n"
                        + "Choose a payment method:"
                : "💵 **THANH TOÁN ĐƠN HÀNG BẰNG USDT**\n\n"
                        + "💱 Tỷ giá quy đổi: **1 USDT = " + String.format("%,d", cfg.getExchangeRateVnd().longValue()) + "đ**\n\n"
                        + "Chọn phương thức thanh toán:";

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();
        for (UsdtNetwork net : networks) {
            rows.add(List.of(buildNetworkButton(net, PAY_USDT_PREFIX + net.getCode() + ":" + nonce)));
        }
        rows.add(List.of(MenuBuilder.emojiButton(en ? "Cancel" : "Hủy chọn", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));
        markup.setKeyboard(rows);

        messageSender.editMessage(sender, chatId, messageId, text, markup);
    }

    /**
     * Tạo đơn hàng PENDING (paymentMethod = USDT) + gửi QR + hướng dẫn copy 1 chạm giống ảnh mẫu.
     */
    public void processOrderUsdtPayment(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        String callData = update.getCallbackQuery().getData();

        String payload = callData.substring(PAY_USDT_PREFIX.length());
        int sepIdx = payload.indexOf(':');
        if (sepIdx <= 0 || sepIdx >= payload.length() - 1) return;

        UsdtNetwork network = UsdtNetwork.fromCode(payload.substring(0, sepIdx));
        String nonce = payload.substring(sepIdx + 1);
        if (network == null) return;

        UserSession session = sessionService.getSession(chatId);
        if (session.getProductId() == null || session.getQuantity() == null
                || session.getCheckoutNonce() == null || !session.getCheckoutNonce().equals(nonce)) {
            messageSender.sendMessageToUser(sender, chatId, OrderBotHandler.STALE_CHECKOUT_MESSAGE);
            return;
        }

        boolean en = isEn(chatId);
        sessionService.untrackBrowseMessageIfMatches(chatId, messageId);
        messageSender.editMessage(sender, chatId, messageId, en
                ? "⏳ Generating USDT (" + network.getCode() + ") payment QR, please wait..."
                : "⏳ Đang tạo mã QR thanh toán USDT (" + network.getCode() + "), vui lòng chờ trong giây lát...", null);

        Product product = productRepository.findById(session.getProductId()).orElse(null);
        if (product != null && supplierSyncService != null) {
            product = supplierSyncService.refreshProductLiveIfExternal(product, false);
        }
        int availableStock = productService.getAvailableStock(product);
        if (product == null || availableStock < session.getQuantity()) {
            messageSender.sendMessageToUser(sender, chatId, "Xin lỗi, sản phẩm hiện chỉ còn " + availableStock
                    + " sản phẩm khả dụng. Vui lòng đặt lại đơn hàng.");
            return;
        }

        ensureCustomerExists(chatId, update);

        String checkoutReqId = chatId + ":PAY_USDT:" + nonce;
        OrderTable order;
        try {
            String inviteEmails = session.getInviteEmails();
            CheckoutFacade.CheckoutResult result = (inviteEmails == null || inviteEmails.isBlank())
                    ? checkoutFacade.checkoutOnce(chatId, product.getId(), session.getQuantity(),
                            "USDT", checkoutReqId, session.getVoucherCode())
                    : checkoutFacade.checkoutOnce(chatId, product.getId(), session.getQuantity(),
                            "USDT", checkoutReqId, session.getVoucherCode(), inviteEmails);
            if (result.duplicate()) {
                return;
            }
            order = result.order();
        } catch (Exception e) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Lỗi tạo đơn hàng: " + e.getMessage());
            return;
        }

        int quantity = session.getQuantity();
        sessionService.clearSession(chatId);

        UsdtPaymentRequest usdtReq;
        try {
            usdtReq = usdtPaymentService.createOrderPaymentRequest(chatId, order, network);
        } catch (Exception e) {
            // Hủy ngay đơn PENDING vừa tạo để tránh khóa tồn kho / voucher
            cancellationService.cancelPendingOrder(order.getOrderCode(), "CANCELLED");
            messageSender.sendMessageToUser(sender, chatId, "❌ Không tạo được hóa đơn USDT: " + e.getMessage());
            return;
        }

        int timeoutMin = UsdtPaymentService.resolveTimeoutMinutes(usdtPaymentService.getActiveConfig());
        String htmlCaption = buildUsdtInvoiceHtml(
                product.getName() != null ? product.getName() : (en ? "Product" : "Sản phẩm"),
                quantity,
                usdtReq,
                timeoutMin,
                en
        );

        InlineKeyboardMarkup qrMarkup = new InlineKeyboardMarkup();
        qrMarkup.setKeyboard(List.of(List.of(
                MenuBuilder.emojiButton(en ? "Cancel Order" : "Hủy đơn hàng này", "CANCEL_ORD_" + order.getOrderCode(), MenuBuilder.EMOJI_CANCEL)
        )));

        byte[] qrPng = qrGenerator.generatePng(usdtReq.getWalletAddress());
        Integer sentMsgId = messageSender.sendPhotoHtml(sender, chatId, qrPng, order.getOrderCode() + ".png", htmlCaption, qrMarkup);
        if (sentMsgId != null) {
            messageSender.deleteMessage(sender, chatId, (int) messageId);
            order.setTelegramMessageId(sentMsgId);
            orderRepository.save(order);
            usdtPaymentService.attachTelegramMessageId(usdtReq.getId(), sentMsgId);
        }

        notificationService.createNotification(
                "Đơn hàng mới (USDT)",
                "Đơn hàng " + order.getOrderCode() + " vừa được đặt qua USDT " + network.getCode()
                        + " (" + usdtReq.getExpectedUsdtAmount().toPlainString() + " USDT).",
                "ORDER",
                order.getOrderCode()
        );
    }

    /**
     * Format tin nhắn HTML có khung 1-chạm copy (<pre><code class="language-copy">...</code></pre>)
     * khớp đúng bố cục ảnh mẫu.
     */
    private String buildUsdtInvoiceHtml(String itemLabel, Integer quantity, UsdtPaymentRequest req, int timeoutMinutes, boolean en) {
        UsdtNetwork network = UsdtNetwork.fromCode(req.getNetwork());
        String header = en
                ? (network == UsdtNetwork.BINANCE ? "BINANCE PAY TRANSFER" : "WALLET TRANSFER (" + req.getNetwork() + ")")
                : (network != null ? network.getHeaderLabel() : "CHUYỂN VÍ (" + req.getNetwork() + ")");
        String amountStr = req.getExpectedUsdtAmount().toPlainString();
        String safeItem = escapeHtml(itemLabel);
        String safeAddr = escapeHtml(req.getWalletAddress());

        StringBuilder sb = new StringBuilder();
        sb.append(en ? "<b>AWAITING PAYMENT...</b>\n\n" : "<b>ĐANG CHỜ THANH TOÁN...</b>\n\n");
        if (en) {
            sb.append(quantity != null ? "Product: <b>" + safeItem + "</b>\n" : "Item: <b>" + safeItem + "</b>\n");
            if (quantity != null) sb.append("Quantity: <b>").append(quantity).append("</b>\n");
            if (req.getOrderCode() != null) sb.append("Order ID: <code>").append(escapeHtml(req.getOrderCode())).append("</code>\n");
            sb.append("Order total: <b>").append(amountStr).append(" USDT</b>\n");
        } else {
            sb.append(quantity != null ? "Sản phẩm: <b>" + safeItem + "</b>\n" : "Nội dung: <b>" + safeItem + "</b>\n");
            if (quantity != null) sb.append("Số lượng: <b>").append(quantity).append("</b>\n");
            if (req.getOrderCode() != null) sb.append("Mã đơn hàng: <code>").append(escapeHtml(req.getOrderCode())).append("</code>\n");
            sb.append("Giá trị thanh toán: <b>").append(amountStr).append(" USDT</b>\n");
        }
        sb.append("────────────────────\n");
        sb.append("<b>").append(escapeHtml(header)).append("</b>\n\n");

        if (network == UsdtNetwork.BINANCE) {
            sb.append("Binance Pay ID:\n");
            sb.append("<pre><code class=\"language-copy\">").append(safeAddr).append("</code></pre>\n");
            sb.append(en ? "Note (optional):\n" : "Ghi chú (tùy chọn):\n");
            sb.append("<pre><code class=\"language-copy\">").append(escapeHtml(req.getRequestCode())).append("</code></pre>\n");
        } else {
            sb.append(en ? "Address:\n" : "Địa chỉ:\n");
            sb.append("<pre><code class=\"language-copy\">").append(safeAddr).append("</code></pre>\n");
            sb.append("Network: <b>").append(escapeHtml(req.getNetwork())).append("</b>\n");
        }

        sb.append(en ? "Amount (USDT):\n" : "Số tiền (USDT):\n");
        sb.append("<pre><code class=\"language-copy\">").append(amountStr).append("</code></pre>\n");
        if (en) {
            sb.append("Send the EXACT amount shown above!\n");
            if (network != UsdtNetwork.BINANCE) {
                sb.append("Select network <b>").append(escapeHtml(req.getNetwork())).append("</b> to avoid losing funds!\n");
            } else {
                sb.append("Transfer internally via <b>Binance Pay</b> (0 fee)!\n");
            }
            sb.append("────────────────────\n");
            sb.append("💡 <b>Send the EXACT amount (including decimals)</b> for automatic verification.\n");
            sb.append("Auto-checking ").append(escapeHtml(req.getNetwork())).append(" within 1-2 minutes.\n");
            sb.append(quantity != null ? "Your order will be delivered automatically!\n" : "Your wallet will be credited automatically!\n");
            sb.append("⏰ Payment expires in <b>").append(timeoutMinutes).append(" minutes</b>.");
        } else {
            sb.append("Chuyển CHÍNH XÁC số tiền trên!\n");
            if (network != UsdtNetwork.BINANCE) {
                sb.append("Chọn đúng mạng <b>").append(escapeHtml(req.getNetwork())).append("</b> để tránh mất tiền!\n");
            } else {
                sb.append("Chuyển nội bộ qua <b>Binance Pay</b> (0 phí)!\n");
            }
            sb.append("────────────────────\n");
            sb.append("💡 <b>Chuyển CHÍNH XÁC số tiền trên (kể cả số lẻ)</b> để hệ thống tự động nhận diện.\n");
            sb.append("Hệ thống tự động kiểm tra ").append(escapeHtml(req.getNetwork())).append(" trong 1-2 phút.\n");
            sb.append(quantity != null ? "Sản phẩm sẽ được giao tự động!\n" : "Tiền sẽ được cộng vào ví tự động!\n");
            sb.append("⏰ Hết hạn thanh toán sau <b>").append(timeoutMinutes).append(" phút</b>.");
        }
        return sb.toString();
    }

    private void ensureCustomerExists(long chatId, Update update) {
        customerRepository.findByTelegramId(chatId).orElseGet(() -> {
            TelegramCustomer newCustomer = new TelegramCustomer();
            newCustomer.setTelegramId(chatId);
            if (update.hasMessage() && update.getMessage().getFrom() != null) {
                newCustomer.setFirstName(update.getMessage().getFrom().getFirstName());
                newCustomer.setLastName(update.getMessage().getFrom().getLastName());
                newCustomer.setUsername(update.getMessage().getFrom().getUserName());
            } else if (update.hasCallbackQuery() && update.getCallbackQuery().getFrom() != null) {
                newCustomer.setFirstName(update.getCallbackQuery().getFrom().getFirstName());
                newCustomer.setLastName(update.getCallbackQuery().getFrom().getLastName());
                newCustomer.setUsername(update.getCallbackQuery().getFrom().getUserName());
            }
            return customerRepository.save(newCustomer);
        });
    }

    private static InlineKeyboardButton buildNetworkButton(UsdtNetwork net, String callbackData) {
        String prefix = switch (net) {
            case BEP20 -> "🟢 ";
            case TRC20 -> "🔴 ";
            case BINANCE -> "🟡 ";
        };
        return plainButton(prefix + net.getButtonLabel(), callbackData);
    }

    private static InlineKeyboardButton plainButton(String text, String callbackData) {
        InlineKeyboardButton btn = new InlineKeyboardButton();
        btn.setText(text);
        btn.setCallbackData(callbackData);
        return btn;
    }

    private static String escapeHtml(String raw) {
        if (raw == null) return "";
        return raw.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
