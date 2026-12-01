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
import com.botshop.bot.MenuBuilder;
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
    private final com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.botshop.crypto.service.UsdtPaymentService usdtPaymentService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.botshop.bot.i18n.BotLocaleService localeService;

    private boolean isEn(long chatId) {
        return localeService != null && localeService.isEnglish(chatId);
    }

    private String formatPrice(long chatId, BigDecimal vndAmount) {
        if (localeService != null) {
            return localeService.formatPrice(chatId, vndAmount);
        }
        return (vndAmount != null ? String.format("%,d", vndAmount.longValue()) : "0") + "đ";
    }

    private String formatBalance(long chatId, BigDecimal vndBalance) {
        if (localeService != null) {
            return localeService.formatBalance(chatId, vndBalance);
        }
        return (vndBalance != null ? String.format("%,d", vndBalance.longValue()) : "0") + "đ";
    }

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
                voucherService, null, null);
    }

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
            com.botshop.supplier.service.SupplierSyncService supplierSyncService) {
        this(productRepository, productService, sessionService, walletService, customerRepository,
                orderRepository, orderItemRepository, orderService, paymentConfigRepository,
                notificationService, messageSender, botConfig, checkoutFacade, cancellationService,
                voucherService, supplierSyncService, null);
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
            com.botshop.supplier.service.SupplierSyncService supplierSyncService,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository) {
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
        this.supplierConfigRepository = supplierConfigRepository;
    }

    public void handleQuantityInput(AbsSender sender, long chatId, String messageText, UserSession session,
            Update update) {
        handleQuantityInput(sender, chatId, messageText, session, update, null);
    }

    public void handleQuantityInput(AbsSender sender, long chatId, String messageText, UserSession session,
            Update update, Long editMessageId) {
        try {
            int quantity = Integer.parseInt(messageText.trim());
            if (quantity <= 0) {
                messageSender.sendMessageToUser(sender, chatId, "Vui lòng nhập số lượng lớn hơn 0.");
                return;
            }

            Product product = productRepository.findById(session.getProductId()).orElse(null);
            boolean isQuangTruc = isQuangTrucProduct(product);
            EmailRequirement emailRequirement = resolveEmailRequirement(product);
            int maxApiQty = isQuangTruc ? com.botshop.supplier.client.QuangTrucApiClient.MAX_EMAILS_PER_ORDER : 100;
            if (product != null && "EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode()) && quantity > maxApiQty) {
                messageSender.sendMessageToUser(sender, chatId,
                        "⚠️ Mỗi đơn hàng cho sản phẩm này chỉ hỗ trợ tối đa **" + maxApiQty
                                + "** sản phẩm. Vui lòng nhập số lượng từ **1 đến " + maxApiQty + "**.");
                return;
            }
            if (product == null || productService.getAvailableStock(product) <= 0) {
                messageSender.sendMessageToUser(sender, chatId,
                        MenuBuilder.emojiTag(MenuBuilder.EMOJI_CANCEL) + " **SẢN PHẨM HIỆN ĐÃ HẾT HÀNG!**\n\nSản phẩm này trong kho đã được bán hết. Vui lòng quay lại sau khi shop nhập thêm hàng nhé!");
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

            session.setQuantity(quantity);
            session.setVoucherCode(null);
            session.setInviteEmails(null);

            // Nguồn QuangTruc / LeHai (ChatGPT Business hoặc requiresCustomerEmail): bắt buộc hỏi email khách trước khi chọn thanh toán
            if (emailRequirement != EmailRequirement.NONE) {
                session.setState(SessionState.AWAITING_INVITE_EMAILS);
                session.setCheckoutNonce(null);
                sessionService.updateSession(chatId, session);

                String safeName = sanitizeMarkdownValue(product.getName() != null ? product.getName() : "ChatGPT Business");
                String promptText;
                if (emailRequirement == EmailRequirement.SINGLE_CUSTOMER_EMAIL) {
                    promptText = "📧 **NHẬP EMAIL NHẬN SẢN PHẨM**\n\n"
                            + "Sản phẩm **" + safeName + "** yêu cầu **1 địa chỉ Email** của bạn để xử lý đơn hàng.\n"
                            + "👉 Vui lòng nhắn **1 địa chỉ Email** *(VD: `tenban@gmail.com`)*:";
                } else {
                    promptText = quantity == 1
                            ? "📧 **NHẬP EMAIL NHẬN LỜI MỜI**\n\n"
                                    + "Sản phẩm **" + safeName + "** sẽ gửi lời mời trực tiếp vào Email của bạn.\n"
                                    + "👉 Vui lòng nhắn **1 địa chỉ Email** *(VD: `tenban@gmail.com`)*:"
                            : "📧 **NHẬP DANH SÁCH " + quantity + " EMAIL NHẬN LỜI MỜI**\n\n"
                                    + "Sản phẩm **" + safeName + "** cần **đúng " + quantity + " địa chỉ Email** không trùng nhau (mỗi email 1 ghế).\n"
                                    + "👉 Gửi mỗi dòng 1 email hoặc ngăn cách bằng dấu phẩy:";
                }

                InlineKeyboardMarkup cancelMarkup = new InlineKeyboardMarkup();
                cancelMarkup.setKeyboard(List.of(List.of(
                        MenuBuilder.emojiButton("Hủy chọn", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL))));

                if (editMessageId != null) {
                    messageSender.editMessage(sender, chatId, editMessageId, promptText, cancelMarkup);
                    sessionService.trackBrowseMessage(chatId, editMessageId.intValue());
                } else {
                    Integer previousMsgId = sessionService.consumeBrowseMessage(chatId);
                    if (previousMsgId != null) {
                        messageSender.deleteMessage(sender, chatId, previousMsgId);
                    }
                    Integer sentMsgId = messageSender.sendMessageWithMarkup(sender, chatId, promptText, cancelMarkup);
                    sessionService.trackBrowseMessage(chatId, sentMsgId);
                }
                return;
            }

            showPaymentMethodSelection(sender, chatId, product, quantity, session, editMessageId);

        } catch (NumberFormatException e) {
            messageSender.sendMessageToUser(sender, chatId, "Vui lòng chỉ nhập số (VD: 2).");
        }
    }

    public void handleInviteEmailsInput(AbsSender sender, long chatId, String messageText, UserSession session) {
        if (session.getProductId() == null || session.getQuantity() == null) {
            sessionService.clearSession(chatId);
            messageSender.sendMessageToUser(sender, chatId, STALE_CHECKOUT_MESSAGE);
            return;
        }
        Product product = productRepository.findById(session.getProductId()).orElse(null);
        if (product == null) {
            sessionService.clearSession(chatId);
            messageSender.sendMessageToUser(sender, chatId, "❌ Sản phẩm không tồn tại.");
            return;
        }

        com.botshop.supplier.client.QuangTrucApiClient.ParsedEmails parsed =
                com.botshop.supplier.client.QuangTrucApiClient.parseEmails(messageText);
        if (!parsed.invalidTokens().isEmpty()) {
            String badSample = String.join(", ", parsed.invalidTokens().subList(0, Math.min(3, parsed.invalidTokens().size())));
            messageSender.sendMessageToUser(sender, chatId,
                    "❌ Địa chỉ email không hợp lệ: `" + badSample.replace("`", "")
                            + "`\n👉 Vui lòng nhập đúng định dạng email *(VD: `tenban@gmail.com`)* và gửi lại:");
            return;
        }
        int expectedQty = session.getQuantity();
        EmailRequirement emailRequirement = resolveEmailRequirement(product);
        if (emailRequirement == EmailRequirement.SINGLE_CUSTOMER_EMAIL) {
            if (parsed.validEmails().size() != 1) {
                messageSender.sendMessageToUser(sender, chatId,
                        "⚠️ Sản phẩm này chỉ nhận **đúng 1 địa chỉ Email** khách hàng.\n"
                                + "👉 Vui lòng nhắn lại **1 email** *(VD: `tenban@gmail.com`)*:");
                return;
            }
            session.setInviteEmails(parsed.validEmails().get(0));
            showPaymentMethodSelection(sender, chatId, product, expectedQty, session, null);
            return;
        }
        if (parsed.validEmails().size() != expectedQty) {
            messageSender.sendMessageToUser(sender, chatId,
                    "⚠️ Bạn đang chọn mua **" + expectedQty + "** slot nhưng đã gửi **"
                            + parsed.validEmails().size() + "** email không trùng nhau.\n"
                            + "👉 Vui lòng gửi **đủ " + expectedQty + " địa chỉ email** khác nhau nhé!");
            return;
        }

        session.setInviteEmails(String.join("\n", parsed.validEmails()));
        showPaymentMethodSelection(sender, chatId, product, expectedQty, session, null);
    }

    private void showPaymentMethodSelection(AbsSender sender, long chatId, Product product,
                                            int quantity, UserSession session, Long editMessageId) {
        BigDecimal totalAmount = product.getPrice().multiply(BigDecimal.valueOf(quantity));

        // Tự động áp dụng Flash Sale (autoApply=true) đang hiệu lực cho sản phẩm nếu khách chưa nhập mã thủ công
        com.botshop.voucher.service.VoucherService.FlashSaleOffer flashSale = null;
        if ((session.getVoucherCode() == null || session.getVoucherCode().isBlank()) && voucherService != null) {
            try {
                flashSale = voucherService.findBestFlashSaleForProduct(product.getId(), chatId, totalAmount).orElse(null);
            } catch (Exception ignored) {
                flashSale = null;
            }
            if (flashSale != null) {
                session.setVoucherCode(flashSale.code());
            }
        }

        BigDecimal payableTotal = flashSale != null ? flashSale.finalTotal() : totalAmount;
        session.setState(SessionState.IDLE);
        String nonce = issueCheckoutNonce(session);
        sessionService.updateSession(chatId, session);

        BigDecimal walletBalance = walletService.getBalance(chatId);
        if (walletBalance == null) {
            walletBalance = BigDecimal.ZERO;
        }
        String formattedSubtotal = String.format("%,d", totalAmount.longValue());
        boolean en = isEn(chatId);
        String formattedTotal = formatPrice(chatId, payableTotal);
        String formattedBalance = formatBalance(chatId, walletBalance);
        String formattedSubtotalLocalized = formatPrice(chatId, totalAmount);
        String productEmoji = com.botshop.bot.BotEmojiUtil.resolveProductMessageEmoji(product, "📦");
        String safeProductName = sanitizeMarkdownValue(product.getName() != null ? product.getName() : (en ? "Product" : "Sản phẩm"));
        String walletNotice = payableTotal.compareTo(BigDecimal.ZERO) > 0 && walletBalance.compareTo(payableTotal) < 0
                ? (en ? " ⚠️ _(insufficient balance)_" : " ⚠️ _(không đủ để thanh toán bằng ví)_")
                : "";

        String emailBlock = "";
        if (session.getInviteEmails() != null && !session.getInviteEmails().isBlank()) {
            String formattedEmails = session.getInviteEmails().replace("\n", ", ").replace("`", "");
            emailBlock = (en ? "📧 Invite email: `" : "📧 Email nhận lời mời: `") + formattedEmails + "`\n";
        }

        String priceBlock;
        if (flashSale != null) {
            String formattedDiscount = formatPrice(chatId, flashSale.discountAmount());
            String remTime = flashSale.formatRemainingTime();
            String timeSuffix = remTime != null ? (en ? " _(" + remTime + " left)_" : " _(còn " + remTime + ")_") : "";
            priceBlock = MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE)
                    + (en ? " Subtotal: " : " Tiền hàng: ") + formattedSubtotalLocalized + "\n"
                    + "🔥 Flash Sale (" + flashSale.formatShortBadge() + (en ? " auto): **-" : " tự động): **-")
                    + formattedDiscount + "**" + timeSuffix + "\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE)
                    + (en ? " Total: **" : " Tổng thanh toán: **") + formattedTotal + "**\n\n";
        } else {
            priceBlock = MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE)
                    + (en ? " Total: **" : " Tổng tiền: **") + formattedTotal + "**\n\n";
        }

        String text = MenuBuilder.emojiTag(MenuBuilder.EMOJI_PAYMENT)
                + (en ? " **Choose payment method:**\n\n" : " **Chọn phương thức thanh toán:**\n\n")
                + productEmoji + (en ? " Product: **" : " Sản phẩm: **") + safeProductName + "**\n"
                + MenuBuilder.emojiTag(MenuBuilder.EMOJI_STOCK) + (en ? " Quantity: **" : " Số lượng: **") + quantity + "**\n"
                + emailBlock
                + priceBlock
                + MenuBuilder.emojiTag(MenuBuilder.EMOJI_WALLET) + (en ? " Wallet balance: **" : " Số dư ví: **")
                + formattedBalance + "**" + walletNotice;

        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();
        boolean usdtReady = usdtPaymentService != null && usdtPaymentService.getActiveConfig().hasAnyReadyNetwork();

        if (payableTotal.compareTo(BigDecimal.ZERO) == 0) {
            rowsInline.add(List.of(MenuBuilder.emojiButton(
                    en ? "Claim Now (Free)" : "Nhận tài khoản ngay (0đ)", PAY_FREE_PREFIX + nonce, MenuBuilder.EMOJI_FREE_CLAIM)));
            rowsInline.add(List.of(MenuBuilder.emojiButton(
                    en ? "Cancel" : "Hủy chọn", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));
        } else {
            if (en && usdtReady) {
                InlineKeyboardButton usdtBtn = new InlineKeyboardButton();
                usdtBtn.setText("💎 Pay with USDT (BEP20 / TRON / Binance)");
                usdtBtn.setCallbackData(UsdtBotHandler.PAY_USDT_MENU_PREFIX + nonce);
                rowsInline.add(List.of(usdtBtn));
            }
            rowsInline.add(List.of(MenuBuilder.emojiButton(
                    en ? "Pay with Wallet Balance" : "Thanh toán bằng số dư ví", PAY_WALLET_PREFIX + nonce, MenuBuilder.EMOJI_WALLET)));
            rowsInline.add(List.of(MenuBuilder.emojiButton(
                    en ? "Bank Transfer (VND QR)" : "Chuyển khoản ngân hàng", PAY_BANK_PREFIX + nonce, MenuBuilder.EMOJI_BANK_TRANSFER)));
            if (!en && usdtReady) {
                InlineKeyboardButton usdtBtn = new InlineKeyboardButton();
                usdtBtn.setText("💎 Thanh toán bằng USDT");
                usdtBtn.setCallbackData(UsdtBotHandler.PAY_USDT_MENU_PREFIX + nonce);
                rowsInline.add(List.of(usdtBtn));
            }
            rowsInline.add(List.of(MenuBuilder.emojiButton(
                    en
                            ? (flashSale != null ? "Change Voucher Code" : "Apply Voucher")
                            : (flashSale != null ? "Đổi mã Voucher khác" : "Áp dụng Voucher"),
                    VOUCHER_INPUT_PREFIX + nonce, MenuBuilder.EMOJI_VOUCHER)));
            rowsInline.add(List.of(MenuBuilder.emojiButton(
                    en ? "Cancel" : "Hủy chọn", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));
        }
        markupInline.setKeyboard(rowsInline);

        if (editMessageId != null) {
            messageSender.editMessage(sender, chatId, editMessageId, text, markupInline);
            sessionService.trackBrowseMessage(chatId, editMessageId.intValue());
        } else {
            Integer previousMsgId = sessionService.consumeBrowseMessage(chatId);
            if (previousMsgId != null) {
                messageSender.deleteMessage(sender, chatId, previousMsgId);
            }
            Integer sentMsgId = messageSender.sendMessageWithMarkup(sender, chatId, text, markupInline);
            sessionService.trackBrowseMessage(chatId, sentMsgId);
        }
    }

    private enum EmailRequirement {
        NONE,
        MULTI_INVITE_EMAILS,
        SINGLE_CUSTOMER_EMAIL
    }

    private EmailRequirement resolveEmailRequirement(Product product) {
        if (product == null || !"EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode())
                || product.getSupplierId() == null || supplierConfigRepository == null) {
            return EmailRequirement.NONE;
        }
        var cfgOpt = supplierConfigRepository.findById(product.getSupplierId());
        if (cfgOpt.isEmpty()) {
            return EmailRequirement.NONE;
        }
        String provider = cfgOpt.get().getProviderType();
        if (com.botshop.supplier.client.QuangTrucApiClient.PROVIDER_TYPE.equalsIgnoreCase(provider)) {
            return EmailRequirement.MULTI_INVITE_EMAILS;
        }
        if (com.botshop.supplier.client.LeHaiApiClient.PROVIDER_TYPE.equalsIgnoreCase(provider)) {
            java.util.Map<String, String> attrs = product.getAttributes();
            if (attrs != null) {
                String pType = attrs.get(com.botshop.supplier.client.LeHaiApiClient.ATTR_PURCHASE_TYPE);
                if ("chatgpt_business".equalsIgnoreCase(pType)) {
                    return EmailRequirement.MULTI_INVITE_EMAILS;
                }
                if ("true".equalsIgnoreCase(attrs.get(com.botshop.supplier.client.LeHaiApiClient.ATTR_REQUIRES_CUSTOMER_EMAIL))) {
                    return EmailRequirement.SINGLE_CUSTOMER_EMAIL;
                }
            }
        }
        return EmailRequirement.NONE;
    }

    private boolean isQuangTrucProduct(Product product) {
        if (product == null || !"EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode())
                || product.getSupplierId() == null || supplierConfigRepository == null) {
            return false;
        }
        return supplierConfigRepository.findById(product.getSupplierId())
                .map(cfg -> com.botshop.supplier.client.QuangTrucApiClient.PROVIDER_TYPE.equalsIgnoreCase(cfg.getProviderType()))
                .orElse(false);
    }

    public void handleVoucherRequest(AbsSender sender, long chatId, String callData) {
        UserSession session = requireFreshSession(sender, chatId, callData);
        if (session == null) {
            return;
        }
        boolean en = isEn(chatId);

        session.setState(SessionState.AWAITING_VOUCHER_CODE);
        sessionService.updateSession(chatId, session);

        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();
        List<InlineKeyboardButton> row1 = new ArrayList<>();
        row1.add(MenuBuilder.emojiButton(en ? "Skip / Cancel" : "Bỏ qua / Hủy", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL));
        rowsInline.add(row1);
        markupInline.setKeyboard(rowsInline);

        SendMessage message = new SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(MenuBuilder.emojiTag(MenuBuilder.EMOJI_VOUCHER) + (en
                ? " **ENTER VOUCHER CODE**\n\nPlease send your promo code in the chat:"
                : " **NHẬP MÃ GIẢM GIÁ**\n\nVui lòng gửi mã giảm giá của bạn vào chat:"));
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

            BigDecimal walletBalance = walletService.getBalance(chatId);
            if (walletBalance == null) {
                walletBalance = BigDecimal.ZERO;
            }
            String formattedSubtotal = String.format("%,d", subtotal.longValue());
            String formattedDiscount = String.format("%,d", discount.longValue());
            String formattedTotal = String.format("%,d", finalTotal.longValue());
            String formattedBalance = String.format("%,d", walletBalance.longValue());
            String productEmoji = com.botshop.bot.BotEmojiUtil.resolveProductMessageEmoji(product, "📦");
            String safeProductName = sanitizeMarkdownValue(product.getName() != null ? product.getName() : "Sản phẩm");
            String walletNotice = finalTotal.compareTo(BigDecimal.ZERO) > 0 && walletBalance.compareTo(finalTotal) < 0
                    ? " ⚠️ _(không đủ để thanh toán bằng ví)_"
                    : "";

            String emailBlock = "";
            if (session.getInviteEmails() != null && !session.getInviteEmails().isBlank()) {
                String formattedEmails = session.getInviteEmails().replace("\n", ", ").replace("`", "");
                emailBlock = "📧 Email nhận lời mời: `" + formattedEmails + "`\n";
            }

            String text = MenuBuilder.emojiTag(MenuBuilder.EMOJI_VOUCHER) + " **ÁP DỤNG VOUCHER THÀNH CÔNG!**\n\n"
                    + productEmoji + " Sản phẩm: **" + safeProductName + "**\n"
                    + emailBlock
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_VOUCHER) + " Mã giảm giá: `" + code + "`\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE) + " Tiền hàng: " + formattedSubtotal + "đ • Giảm: **-" + formattedDiscount + "đ**\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE) + " Tổng thanh toán: **" + formattedTotal + "đ**\n\n"
                    + MenuBuilder.emojiTag(MenuBuilder.EMOJI_WALLET) + " Số dư ví: **" + formattedBalance + "đ**" + walletNotice;

            InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
            List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

            if (finalTotal.compareTo(BigDecimal.ZERO) == 0) {
                rowsInline.add(List.of(MenuBuilder.emojiButton(
                        "Nhận tài khoản ngay (0đ)", PAY_FREE_PREFIX + nonce, MenuBuilder.EMOJI_FREE_CLAIM)));
                rowsInline.add(List.of(MenuBuilder.emojiButton(
                        "Hủy chọn", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));
            } else {
                rowsInline.add(List.of(MenuBuilder.emojiButton(
                        "Thanh toán bằng số dư ví", PAY_WALLET_PREFIX + nonce, MenuBuilder.EMOJI_WALLET)));
                rowsInline.add(List.of(MenuBuilder.emojiButton(
                        "Chuyển khoản ngân hàng", PAY_BANK_PREFIX + nonce, MenuBuilder.EMOJI_BANK_TRANSFER)));
                if (usdtPaymentService != null && usdtPaymentService.getActiveConfig().hasAnyReadyNetwork()) {
                    InlineKeyboardButton usdtBtn = new InlineKeyboardButton();
                    usdtBtn.setText("💎 Thanh toán bằng USDT");
                    usdtBtn.setCallbackData(UsdtBotHandler.PAY_USDT_MENU_PREFIX + nonce);
                    rowsInline.add(List.of(usdtBtn));
                }
                rowsInline.add(List.of(MenuBuilder.emojiButton(
                        "Hủy chọn", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));
            }
            markupInline.setKeyboard(rowsInline);

            Integer previousMsgId = sessionService.consumeBrowseMessage(chatId);
            if (previousMsgId != null) {
                messageSender.deleteMessage(sender, chatId, previousMsgId);
            }
            Integer sentMsgId = messageSender.sendMessageWithMarkup(sender, chatId, text, markupInline);
            sessionService.trackBrowseMessage(chatId, sentMsgId);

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

        // Gỡ đánh dấu tin duyệt tạm: tin này sắp chuyển sang trạng thái xử lý/xóa để gửi mã QR thanh toán
        sessionService.untrackBrowseMessageIfMatches(chatId, messageId);

        messageSender.editMessage(sender, chatId, messageId,
                "⏳ Đang tạo mã QR thanh toán, vui lòng chờ trong giây lát...", null);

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

        TelegramCustomer customer = customerRepository.findByTelegramId(chatId).orElseGet(() -> {
            TelegramCustomer newCustomer = new TelegramCustomer();
            newCustomer.setTelegramId(chatId);
            newCustomer.setFirstName(update.getCallbackQuery().getFrom().getFirstName());
            newCustomer.setLastName(update.getCallbackQuery().getFrom().getLastName());
            newCustomer.setUsername(update.getCallbackQuery().getFrom().getUserName());
            return customerRepository.save(newCustomer);
        });

        if (resolveEmailRequirement(product) != EmailRequirement.NONE
                && (session.getInviteEmails() == null || session.getInviteEmails().isBlank())) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Thiếu địa chỉ email nhận lời mời. Vui lòng đặt lại đơn hàng.");
            return;
        }

        OrderTable order;
        try {
            String inviteEmails = session.getInviteEmails();
            CheckoutFacade.CheckoutResult result = (inviteEmails == null || inviteEmails.isBlank())
                    ? checkoutFacade.checkoutOnce(chatId, product.getId(),
                            session.getQuantity(), "BANK_TRANSFER", checkoutRequestId(chatId, callData),
                            session.getVoucherCode())
                    : checkoutFacade.checkoutOnce(chatId, product.getId(),
                            session.getQuantity(), "BANK_TRANSFER", checkoutRequestId(chatId, callData),
                            session.getVoucherCode(), inviteEmails);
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

        String safeBankName = sanitizeMarkdownValue(bankName);
        String safeAccName = sanitizeMarkdownValue(accName);
        String safeVoucherCode = order.getVoucherCode() != null ? order.getVoucherCode().replace("`", "") : "";

        StringBuilder sb = new StringBuilder(MenuBuilder.emojiTag(MenuBuilder.EMOJI_PAYMENT) + " **HƯỚNG DẪN THANH TOÁN ĐƠN HÀNG**\n\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_HISTORY)).append(" Mã đơn hàng: `").append(orderCode).append("`\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE)).append(" Tiền hàng: **").append(String.format("%,d", subtotal.longValue())).append("đ**\n");
        if (discount.compareTo(BigDecimal.ZERO) > 0) {
            sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_VOUCHER)).append(" Mã giảm giá (`").append(safeVoucherCode).append("`): **-")
                    .append(String.format("%,d", discount.longValue())).append("đ**\n");
        }
        if (fee != null && fee.compareTo(BigDecimal.ZERO) > 0) {
            sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_DEPOSIT)).append(" Phí giao dịch: **").append(String.format("%,d", fee.longValue())).append("đ**\n");
        }
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_DEPOSIT)).append(" Tổng thanh toán: **").append(String.format("%,d", total.longValue())).append("đ**\n\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_BANK_TRANSFER)).append(" **THÔNG TIN CHUYỂN KHOẢN:**\n");
        sb.append("• Ngân hàng: **").append(safeBankName).append("**\n");
        sb.append("• Số TK: `").append(accNum).append("`\n");
        sb.append("• Chủ TK: **").append(safeAccName).append("**\n");
        sb.append("• Số tiền: `").append(total.longValue()).append("`\n");
        sb.append("• Nội dung CK: `").append(orderCode).append("`\n\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_NOTIFY))
                .append(" _(Vui lòng chuyển khoản đúng số tiền và nội dung trong vòng ").append(timeout)
                .append(" phút. Sau ").append(timeout).append(" phút đơn sẽ tự động hủy và hoàn trả tồn kho)_");
        bankInfo = sb.toString();

        InlineKeyboardMarkup qrMarkup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> qrRows = new ArrayList<>();
        List<InlineKeyboardButton> qrRow1 = new ArrayList<>();
        qrRow1.add(MenuBuilder.emojiButton("Hủy đơn hàng này", "CANCEL_ORD_" + orderCode, MenuBuilder.EMOJI_CANCEL));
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

        // Gỡ đánh dấu tin duyệt tạm để biên lai xác nhận thanh toán ví KHÔNG bao giờ bị xóa khi khách mở lại Danh mục
        sessionService.untrackBrowseMessageIfMatches(chatId, messageId);

        messageSender.editMessage(sender, chatId, messageId,
                "⏳ Đang xử lý thanh toán ví, vui lòng chờ trong giây lát...", null);

        Product product = productRepository.findById(session.getProductId()).orElse(null);
        if (product != null && supplierSyncService != null) {
            product = supplierSyncService.refreshProductLiveIfExternal(product, false);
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

        if (resolveEmailRequirement(product) != EmailRequirement.NONE
                && (session.getInviteEmails() == null || session.getInviteEmails().isBlank())) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Thiếu địa chỉ email nhận lời mời. Vui lòng đặt lại đơn hàng.");
            return;
        }

        OrderTable order;
        try {
            String inviteEmails = session.getInviteEmails();
            CheckoutFacade.CheckoutResult result = (inviteEmails == null || inviteEmails.isBlank())
                    ? checkoutFacade.checkoutOnce(chatId, product.getId(),
                            session.getQuantity(), "WALLET", checkoutRequestId(chatId, callData),
                            session.getVoucherCode())
                    : checkoutFacade.checkoutOnce(chatId, product.getId(),
                            session.getQuantity(), "WALLET", checkoutRequestId(chatId, callData),
                            session.getVoucherCode(), inviteEmails);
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

    private static String sanitizeMarkdownValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '_') {
                sb.append(' ');
            } else if ("*`[]".indexOf(c) < 0) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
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

        boolean en = isEn(chatId);
        OrderCancellationService.CancelResult res = cancellationService.cancelPendingOrder(orderCode, "CANCELLED");
        if (res == OrderCancellationService.CancelResult.CANCELLED) {
            if (usdtPaymentService != null) {
                usdtPaymentService.cancelByOrderCode(orderCode);
            }
            messageSender.deleteMessage(sender, chatId, targetMsgId);
            messageSender.sendMessageToUser(sender, chatId, en
                    ? "❌ Order `" + orderCode + "` has been cancelled."
                    : "❌ Đơn hàng `" + orderCode + "` đã được hủy thành công.");
        } else if (res == OrderCancellationService.CancelResult.ALREADY_CANCELLED) {
            messageSender.deleteMessage(sender, chatId, targetMsgId);
            messageSender.sendMessageToUser(sender, chatId, en
                    ? "❌ Order `" + orderCode + "` was already cancelled."
                    : "❌ Đơn hàng `" + orderCode + "` đã được hủy trước đó.");
        } else {
            messageSender.sendMessageToUser(sender, chatId, en
                    ? "⚠️ This order cannot be cancelled (already paid or no longer pending)."
                    : "⚠️ Không thể hủy đơn hàng này (đơn đã được thanh toán hoặc không ở trạng thái chờ).");
        }
    }
}
