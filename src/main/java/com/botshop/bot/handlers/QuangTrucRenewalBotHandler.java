package com.botshop.bot.handlers;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.bot.MenuBuilder;
import com.botshop.bot.SessionState;
import com.botshop.bot.UserSession;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.CheckoutFacade;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.client.QuangTrucApiClient;
import com.botshop.supplier.dto.QuangTrucApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.entity.SupplierSeat;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.supplier.repository.SupplierSeatRepository;
import com.botshop.supplier.service.SupplierSyncService;
import com.botshop.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Luồng gia hạn tự động 1 / 3 / 6 tháng trên Telegram cho nguồn QuangTruc (ChatGPT Business).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QuangTrucRenewalBotHandler {

    public static final String RENEW_START_PREFIX = "QT_RENEW_START_";
    public static final String RENEW_SEAT_PREFIX = "QT_RENEW_SEAT_";
    public static final String RENEW_INPUT_PREFIX = "QT_RENEW_INPUT_";
    public static final String RENEW_MONTHS_PREFIX = "QT_RENEW_M_";
    public static final String RENEW_WALLET_PREFIX = "QT_RENEW_WALLET:";
    public static final String RENEW_BANK_PREFIX = "QT_RENEW_BANK:";

    private static final String STALE_RENEW_MSG = "⚠️ Phiên gia hạn này đã cũ hoặc hết hạn. Vui lòng bấm lại nút Gia hạn để bắt đầu lại.";

    private final ProductRepository productRepository;
    private final SupplierConfigRepository supplierConfigRepository;
    private final SupplierSeatRepository supplierSeatRepository;
    private final QuangTrucApiClient quangTrucApiClient;
    private final SupplierSyncService supplierSyncService;
    private final BotSessionService sessionService;
    private final WalletService walletService;
    private final TelegramCustomerRepository customerRepository;
    private final CheckoutFacade checkoutFacade;
    private final PaymentConfigRepository paymentConfigRepository;
    private final OrderRepository orderRepository;
    private final NotificationService notificationService;
    private final BotMessageSender messageSender;

    public void handleRenewStartCommand(AbsSender sender, long chatId) {
        Product product = findFirstActiveQuangTrucProduct();
        if (product == null) {
            messageSender.sendMessageToUser(sender, chatId,
                    "⚠️ Hiện chưa có gói ChatGPT Business nào đang bật chức năng gia hạn tự động.");
            return;
        }
        handleRenewStart(sender, chatId, product.getId(), null);
    }

    public void handleRenewStart(AbsSender sender, long chatId, Long productId, Long editMessageId) {
        Product product = productId != null
                ? productRepository.findById(productId).orElse(null)
                : findFirstActiveQuangTrucProduct();
        if (product == null || !Boolean.TRUE.equals(product.getIsActive()) || product.getSupplierId() == null) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Sản phẩm gia hạn hiện không khả dụng.");
            return;
        }
        SupplierConfig supplier = supplierConfigRepository.findById(product.getSupplierId()).orElse(null);
        if (supplier == null || !Boolean.TRUE.equals(supplier.getIsActive())
                || !QuangTrucApiClient.PROVIDER_TYPE.equalsIgnoreCase(supplier.getProviderType())) {
            messageSender.sendMessageToUser(sender, chatId, "⚠️ Dịch vụ gia hạn tự động hiện đang tạm ngưng.");
            return;
        }

        UserSession session = sessionService.getSession(chatId);
        resetRenewFields(session);
        session.setState(SessionState.IDLE);
        session.setRenewSupplierId(supplier.getId());
        session.setRenewProductId(product.getId());
        sessionService.updateSession(chatId, session);

        List<SupplierSeat> mySeats = supplierSeatRepository
                .findByCustomerTelegramIdAndSupplierIdOrderByUpdatedAtDesc(chatId, supplier.getId());

        StringBuilder sb = new StringBuilder();
        sb.append("🔄 *GIA HẠN CHATGPT BUSINESS (1 / 3 / 6 THÁNG)*\n\n");
        if (!mySeats.isEmpty()) {
            sb.append("Chọn email đã mua trên Bot bên dưới để gia hạn nhanh, hoặc bấm nhập email khác:\n");
        } else {
            sb.append("Bạn chưa có email nào được lưu lịch sử trên Bot.\n")
                    .append("Bấm nút bên dưới để nhập email ChatGPT Business cần gia hạn:");
        }

        List<List<InlineKeyboardButton>> rows = new ArrayList<>();
        int shown = 0;
        for (SupplierSeat seat : mySeats) {
            if (shown >= 8) break;
            String label = "📧 " + seat.getEmail();
            if (seat.getExpiresAt() != null && !seat.getExpiresAt().isBlank()) {
                label += " • " + shortDate(seat.getExpiresAt());
            }
            InlineKeyboardButton btn = new InlineKeyboardButton();
            btn.setText(label);
            btn.setCallbackData(RENEW_SEAT_PREFIX + product.getId() + "_" + seat.getId());
            rows.add(List.of(btn));
            shown++;
        }

        InlineKeyboardButton manualBtn = new InlineKeyboardButton();
        manualBtn.setText("✏️ Nhập email khác để gia hạn");
        manualBtn.setCallbackData(RENEW_INPUT_PREFIX + product.getId());
        rows.add(List.of(manualBtn));
        rows.add(List.of(
                MenuBuilder.buildBackButton("Quay lại", "P_" + product.getId()),
                MenuBuilder.emojiButton("Hủy", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(rows);

        if (editMessageId != null) {
            messageSender.editMessage(sender, chatId, editMessageId, sb.toString(), markup);
            sessionService.trackBrowseMessage(chatId, editMessageId.intValue());
        } else {
            Integer sentId = messageSender.sendMessageWithMarkup(sender, chatId, sb.toString(), markup);
            sessionService.trackBrowseMessage(chatId, sentId);
        }
    }

    public void handleSeatSelected(AbsSender sender, long chatId, Long editMessageId, String callData) {
        String payload = callData.substring(RENEW_SEAT_PREFIX.length());
        int sep = payload.lastIndexOf('_');
        if (sep <= 0 || sep >= payload.length() - 1) return;
        long productId;
        long seatId;
        try {
            productId = Long.parseLong(payload.substring(0, sep));
            seatId = Long.parseLong(payload.substring(sep + 1));
        } catch (NumberFormatException e) {
            return;
        }

        SupplierSeat seat = supplierSeatRepository.findById(seatId).orElse(null);
        if (seat == null || !Objects.equals(seat.getCustomerTelegramId(), chatId)) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Không tìm thấy tài khoản này trong danh sách của bạn.");
            return;
        }
        verifySeatAndPromptDuration(sender, chatId, productId, seat.getRemoteOrderId(), seat.getEmail(), editMessageId);
    }

    public void handleManualEmailPrompt(AbsSender sender, long chatId, Long editMessageId, String callData) {
        long productId;
        try {
            productId = Long.parseLong(callData.substring(RENEW_INPUT_PREFIX.length()));
        } catch (NumberFormatException e) {
            return;
        }
        Product product = productRepository.findById(productId).orElse(null);
        if (product == null || product.getSupplierId() == null) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Sản phẩm không tồn tại.");
            return;
        }

        UserSession session = sessionService.getSession(chatId);
        resetRenewFields(session);
        session.setState(SessionState.AWAITING_RENEW_EMAIL);
        session.setRenewProductId(product.getId());
        session.setRenewSupplierId(product.getSupplierId());
        sessionService.updateSession(chatId, session);

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(List.of(List.of(
                MenuBuilder.emojiButton("Hủy", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL))));

        String prompt = "📧 *NHẬP EMAIL CẦN GIA HẠN*\n\n"
                + "Vui lòng gửi địa chỉ Email ChatGPT Business đã mua trước đó *(VD: `tenban@gmail.com`)* để Bot kiểm tra hạn dùng & báo giá gia hạn 1/3/6 tháng:";
        if (editMessageId != null) {
            messageSender.editMessage(sender, chatId, editMessageId, prompt, markup);
            sessionService.trackBrowseMessage(chatId, editMessageId.intValue());
        } else {
            Integer sentId = messageSender.sendMessageWithMarkup(sender, chatId, prompt, markup);
            sessionService.trackBrowseMessage(chatId, sentId);
        }
    }

    public void handleRenewEmailInput(AbsSender sender, long chatId, String messageText, UserSession session) {
        if (session.getRenewProductId() == null) {
            sessionService.clearSession(chatId);
            messageSender.sendMessageToUser(sender, chatId, STALE_RENEW_MSG);
            return;
        }
        String email = messageText != null ? messageText.trim().toLowerCase() : "";
        if (!QuangTrucApiClient.isValidEmail(email)) {
            messageSender.sendMessageToUser(sender, chatId,
                    "❌ Địa chỉ email không hợp lệ (`" + sanitize(email) + "`). Vui lòng nhập đúng định dạng email (VD: `tenban@gmail.com`):");
            return;
        }
        verifySeatAndPromptDuration(sender, chatId, session.getRenewProductId(), null, email, null);
    }

    private void verifySeatAndPromptDuration(AbsSender sender, long chatId, long productId,
                                             String remoteOrderId, String email, Long editMessageId) {
        Product product = productRepository.findById(productId).orElse(null);
        if (product == null || product.getSupplierId() == null) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Không tìm thấy sản phẩm liên kết.");
            return;
        }
        if (supplierSyncService != null) {
            product = supplierSyncService.refreshProductLiveIfExternal(product, false);
        }
        SupplierConfig supplier = supplierConfigRepository.findById(product.getSupplierId()).orElse(null);
        if (supplier == null || !Boolean.TRUE.equals(supplier.getIsActive())) {
            messageSender.sendMessageToUser(sender, chatId, "⚠️ Nguồn gia hạn hiện đang tạm ngưng.");
            return;
        }

        QuangTrucApiDtos.CustomerSeat remoteSeat = quangTrucApiClient.findCustomerSeat(supplier, remoteOrderId, email);
        if (remoteSeat == null) {
            messageSender.sendMessageToUser(sender, chatId,
                    "❌ Không tìm thấy tài khoản ChatGPT Business nào gắn với email `" + sanitize(email)
                            + "` trên hệ thống.\n👉 Vui lòng kiểm tra lại chính tả email hoặc đặt mua gói mới nhé!");
            return;
        }
        if (!Boolean.TRUE.equals(remoteSeat.getRenewable())) {
            String st = remoteSeat.getStatus() != null ? remoteSeat.getStatus() : "không hỗ trợ";
            messageSender.sendMessageToUser(sender, chatId,
                    "⚠️ Tài khoản `" + sanitize(remoteSeat.getEmail()) + "` hiện **chưa thể gia hạn** (trạng thái: `" + st
                            + "`, HSD: `" + (remoteSeat.getExpiresAt() != null ? remoteSeat.getExpiresAt() : "—")
                            + "`).\n👉 Nếu tài khoản đã hết hạn, vui lòng đặt mua gói mới!");
            sessionService.clearSession(chatId);
            return;
        }

        BigDecimal unitSellPrice = product.getPrice();
        if (unitSellPrice == null || unitSellPrice.signum() <= 0) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Chưa có đơn giá gia hạn cho sản phẩm này.");
            return;
        }

        String nonce = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        UserSession session = sessionService.getSession(chatId);
        session.setState(SessionState.IDLE);
        session.setRenewSupplierId(supplier.getId());
        session.setRenewProductId(product.getId());
        session.setRenewEmail(remoteSeat.getEmail() != null ? remoteSeat.getEmail().trim().toLowerCase() : email);
        session.setRenewRemoteOrderId(remoteSeat.getOrderId());
        session.setRenewCurrentExpiresAt(remoteSeat.getExpiresAt());
        session.setRenewMonths(null);
        session.setCheckoutNonce(nonce);
        sessionService.updateSession(chatId, session);

        String p1 = String.format("%,d", unitSellPrice.longValue());
        String p3 = String.format("%,d", unitSellPrice.multiply(BigDecimal.valueOf(3)).longValue());
        String p6 = String.format("%,d", unitSellPrice.multiply(BigDecimal.valueOf(6)).longValue());

        String text = "🔄 *CHỌN THỜI HẠN GIA HẠN*\n\n"
                + "• Email: `" + sanitize(session.getRenewEmail()) + "`\n"
                + "• Hạn hiện tại: *" + (remoteSeat.getExpiresAt() != null ? remoteSeat.getExpiresAt() : "Đang hoạt động") + "*\n\n"
                + "👉 Chọn gói thời hạn gia hạn bên dưới:";

        List<List<InlineKeyboardButton>> rows = new ArrayList<>();
        rows.add(List.of(plainButton("🔄 Gia hạn 1 tháng — " + p1 + "đ", RENEW_MONTHS_PREFIX + "1:" + nonce)));
        rows.add(List.of(plainButton("🔄 Gia hạn 3 tháng — " + p3 + "đ", RENEW_MONTHS_PREFIX + "3:" + nonce)));
        rows.add(List.of(plainButton("🔄 Gia hạn 6 tháng — " + p6 + "đ", RENEW_MONTHS_PREFIX + "6:" + nonce)));
        rows.add(List.of(MenuBuilder.emojiButton("Hủy", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(rows);

        if (editMessageId != null) {
            messageSender.editMessage(sender, chatId, editMessageId, text, markup);
            sessionService.trackBrowseMessage(chatId, editMessageId.intValue());
        } else {
            Integer previousMsgId = sessionService.consumeBrowseMessage(chatId);
            if (previousMsgId != null) {
                messageSender.deleteMessage(sender, chatId, previousMsgId);
            }
            Integer sentId = messageSender.sendMessageWithMarkup(sender, chatId, text, markup);
            sessionService.trackBrowseMessage(chatId, sentId);
        }
    }

    public void handleMonthsSelected(AbsSender sender, long chatId, Long editMessageId, String callData) {
        String rest = callData.substring(RENEW_MONTHS_PREFIX.length());
        int colon = rest.indexOf(':');
        if (colon <= 0 || colon >= rest.length() - 1) return;
        int months;
        try {
            months = Integer.parseInt(rest.substring(0, colon));
        } catch (NumberFormatException e) {
            return;
        }
        String nonce = rest.substring(colon + 1);

        UserSession session = sessionService.getSession(chatId);
        if (session.getRenewProductId() == null || session.getRenewEmail() == null
                || !nonce.equals(session.getCheckoutNonce())
                || !QuangTrucApiClient.ALLOWED_RENEW_MONTHS.contains(months)) {
            messageSender.sendMessageToUser(sender, chatId, STALE_RENEW_MSG);
            return;
        }

        Product product = productRepository.findById(session.getRenewProductId()).orElse(null);
        if (product == null || product.getPrice() == null || product.getPrice().signum() <= 0) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Không tính được giá gia hạn.");
            return;
        }

        BigDecimal sellTotal = product.getPrice().multiply(BigDecimal.valueOf(months));
        BigDecimal expectedCost = product.getSupplierCostPrice() != null && product.getSupplierCostPrice().signum() > 0
                ? product.getSupplierCostPrice().multiply(BigDecimal.valueOf(months))
                : sellTotal;

        String payNonce = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        session.setRenewMonths(months);
        session.setRenewSellPriceVnd(sellTotal);
        session.setRenewExpectedCostVnd(expectedCost);
        session.setCheckoutNonce(payNonce);
        sessionService.updateSession(chatId, session);

        BigDecimal walletBalance = walletService.getBalance(chatId);
        if (walletBalance == null) walletBalance = BigDecimal.ZERO;
        String walletNotice = walletBalance.compareTo(sellTotal) < 0 ? " ⚠️ _(không đủ để thanh toán bằng ví)_" : "";

        String text = MenuBuilder.emojiTag(MenuBuilder.EMOJI_PAYMENT) + " *XÁC NHẬN GIA HẠN CHATGPT BUSINESS*\n\n"
                + "• Email: `" + sanitize(session.getRenewEmail()) + "`\n"
                + "• Gói gia hạn: *+" + months + " tháng*\n"
                + "• Tổng thanh toán: *" + String.format("%,d", sellTotal.longValue()) + "đ*\n"
                + "• Số dư ví: *" + String.format("%,d", walletBalance.longValue()) + "đ*" + walletNotice + "\n\n"
                + "Chọn phương thức thanh toán bên dưới:";

        List<List<InlineKeyboardButton>> rows = new ArrayList<>();
        rows.add(List.of(MenuBuilder.emojiButton("Thanh toán bằng số dư ví", RENEW_WALLET_PREFIX + payNonce, MenuBuilder.EMOJI_WALLET)));
        rows.add(List.of(MenuBuilder.emojiButton("Chuyển khoản ngân hàng", RENEW_BANK_PREFIX + payNonce, MenuBuilder.EMOJI_BANK_TRANSFER)));
        rows.add(List.of(MenuBuilder.emojiButton("Hủy đơn", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));
        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(rows);

        if (editMessageId != null) {
            messageSender.editMessage(sender, chatId, editMessageId, text, markup);
            sessionService.trackBrowseMessage(chatId, editMessageId.intValue());
        } else {
            Integer sentId = messageSender.sendMessageWithMarkup(sender, chatId, text, markup);
            sessionService.trackBrowseMessage(chatId, sentId);
        }
    }

    public void processRenewWalletPayment(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        String callData = update.getCallbackQuery().getData();

        UserSession session = requireFreshRenewPaySession(sender, chatId, callData);
        if (session == null) return;

        sessionService.untrackBrowseMessageIfMatches(chatId, messageId);
        messageSender.editMessage(sender, chatId, messageId,
                "⏳ Đang thanh toán ví & gửi lệnh gia hạn tự động...", null);

        ensureCustomerExists(chatId, update);

        OrderTable order;
        try {
            CheckoutFacade.CheckoutResult res = checkoutFacade.checkoutRenewalOnce(
                    chatId,
                    session.getRenewProductId(),
                    session.getRenewEmail(),
                    session.getRenewRemoteOrderId(),
                    session.getRenewMonths(),
                    session.getRenewExpectedCostVnd(),
                    session.getRenewSellPriceVnd(),
                    "WALLET",
                    "RENW_" + chatId + "_" + nonceOf(callData));
            if (res.duplicate()) return;
            order = res.order();
        } catch (Exception e) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Thanh toán gia hạn thất bại: " + e.getMessage());
            return;
        }

        sessionService.clearSession(chatId);
        messageSender.editMessage(sender, chatId, messageId,
                "✅ Đã thanh toán *" + String.format("%,d", order.getTotalAmount().longValue())
                        + "đ* từ Ví cho đơn gia hạn `" + order.getOrderCode()
                        + "` (+*" + order.getRenewMonths() + " tháng* cho `" + sanitize(order.getInviteEmails())
                        + "`)!\n⏳ Hệ thống đang cộng hạn tự động và sẽ gửi thông báo ngay sau vài giây...",
                null);
        notificationService.createNotification(
                "Đơn gia hạn ChatGPT (Ví)",
                "Đơn " + order.getOrderCode() + " gia hạn +" + order.getRenewMonths() + " tháng cho " + order.getInviteEmails(),
                "ORDER",
                order.getOrderCode());
    }

    public void processRenewBankPayment(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        String callData = update.getCallbackQuery().getData();

        UserSession session = requireFreshRenewPaySession(sender, chatId, callData);
        if (session == null) return;

        sessionService.untrackBrowseMessageIfMatches(chatId, messageId);
        messageSender.editMessage(sender, chatId, messageId,
                "⏳ Đang tạo mã QR thanh toán đơn gia hạn...", null);

        ensureCustomerExists(chatId, update);

        OrderTable order;
        try {
            CheckoutFacade.CheckoutResult res = checkoutFacade.checkoutRenewalOnce(
                    chatId,
                    session.getRenewProductId(),
                    session.getRenewEmail(),
                    session.getRenewRemoteOrderId(),
                    session.getRenewMonths(),
                    session.getRenewExpectedCostVnd(),
                    session.getRenewSellPriceVnd(),
                    "BANK_TRANSFER",
                    "RENB_" + chatId + "_" + nonceOf(callData));
            if (res.duplicate()) return;
            order = res.order();
        } catch (Exception e) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Lỗi tạo đơn gia hạn: " + e.getMessage());
            return;
        }

        sessionService.clearSession(chatId);

        PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
        String bankName = config != null ? config.getBankName() : "Chưa cấu hình";
        String bankCode = config != null ? config.getBankCode() : null;
        String accNum = config != null ? config.getAccountNumber() : "Chưa cấu hình";
        String accName = config != null ? config.getAccountHolder() : "Chưa cấu hình";
        int timeout = (config != null && config.getPaymentTimeoutMinutes() != null && config.getPaymentTimeoutMinutes() > 0)
                ? config.getPaymentTimeoutMinutes()
                : 5;

        StringBuilder sb = new StringBuilder();
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_PAYMENT)).append(" *THANH TOÁN ĐƠN GIA HẠN CHATGPT*\n\n");
        sb.append("• Mã đơn: `").append(order.getOrderCode()).append("`\n");
        sb.append("• Email: `").append(sanitize(order.getInviteEmails())).append("`\n");
        sb.append("• Gói: *+").append(order.getRenewMonths()).append(" tháng*\n");
        sb.append("• Tổng thanh toán: *").append(String.format("%,d", order.getTotalAmount().longValue())).append("đ*\n\n");
        sb.append("• Ngân hàng: *").append(sanitize(bankName)).append("*\n");
        sb.append("• Số TK: `").append(accNum).append("`\n");
        sb.append("• Chủ TK: *").append(sanitize(accName)).append("*\n");
        sb.append("• Nội dung CK: `").append(order.getOrderCode()).append("`\n\n");
        sb.append("_(Chuyển khoản trong vòng ").append(timeout).append(" phút — tự động gia hạn ngay khi nhận tiền)_");

        InlineKeyboardMarkup qrMarkup = new InlineKeyboardMarkup();
        qrMarkup.setKeyboard(List.of(List.of(
                MenuBuilder.emojiButton("Hủy đơn hàng này", "CANCEL_ORD_" + order.getOrderCode(), MenuBuilder.EMOJI_CANCEL))));

        Integer qrMsgId = messageSender.sendVietQR(sender, chatId, bankName, bankCode, accNum, accName,
                order.getTotalAmount(), order.getOrderCode(), sb.toString(), qrMarkup);
        if (qrMsgId != null) {
            messageSender.deleteMessage(sender, chatId, (int) messageId);
            order.setTelegramMessageId(qrMsgId);
            orderRepository.save(order);
        }

        notificationService.createNotification(
                "Đơn gia hạn ChatGPT (QR)",
                "Đơn " + order.getOrderCode() + " gia hạn +" + order.getRenewMonths() + " tháng cho " + order.getInviteEmails(),
                "ORDER",
                order.getOrderCode());
    }

    private Product findFirstActiveQuangTrucProduct() {
        List<SupplierConfig> activeSuppliers = supplierConfigRepository.findByIsActiveTrue();
        for (SupplierConfig s : activeSuppliers) {
            if (QuangTrucApiClient.PROVIDER_TYPE.equalsIgnoreCase(s.getProviderType())) {
                for (Product p : productRepository.findBySupplierId(s.getId())) {
                    if ("EXTERNAL_API".equalsIgnoreCase(p.getDeliveryMode()) && Boolean.TRUE.equals(p.getIsActive())) {
                        return p;
                    }
                }
            }
        }
        return null;
    }

    private UserSession requireFreshRenewPaySession(AbsSender sender, long chatId, String callData) {
        UserSession session = sessionService.getSession(chatId);
        String nonce = nonceOf(callData);
        if (session.getRenewProductId() == null || session.getRenewEmail() == null
                || session.getRenewMonths() == null || session.getRenewSellPriceVnd() == null
                || nonce == null || !nonce.equals(session.getCheckoutNonce())) {
            messageSender.sendMessageToUser(sender, chatId, STALE_RENEW_MSG);
            return null;
        }
        return session;
    }

    private void ensureCustomerExists(long chatId, Update update) {
        customerRepository.findByTelegramId(chatId).orElseGet(() -> {
            TelegramCustomer c = new TelegramCustomer();
            c.setTelegramId(chatId);
            if (update.hasCallbackQuery() && update.getCallbackQuery().getFrom() != null) {
                c.setFirstName(update.getCallbackQuery().getFrom().getFirstName());
                c.setLastName(update.getCallbackQuery().getFrom().getLastName());
                c.setUsername(update.getCallbackQuery().getFrom().getUserName());
            }
            return customerRepository.save(c);
        });
    }

    private static void resetRenewFields(UserSession s) {
        s.setRenewSupplierId(null);
        s.setRenewProductId(null);
        s.setRenewEmail(null);
        s.setRenewRemoteOrderId(null);
        s.setRenewCurrentExpiresAt(null);
        s.setRenewMonths(null);
        s.setRenewExpectedCostVnd(null);
        s.setRenewSellPriceVnd(null);
        s.setCheckoutNonce(null);
    }

    private static String nonceOf(String callData) {
        if (callData == null) return null;
        int idx = callData.indexOf(':');
        return idx >= 0 && idx < callData.length() - 1 ? callData.substring(idx + 1) : null;
    }

    private static InlineKeyboardButton plainButton(String text, String callbackData) {
        InlineKeyboardButton b = new InlineKeyboardButton();
        b.setText(text);
        b.setCallbackData(callbackData);
        return b;
    }

    private static String shortDate(String raw) {
        if (raw == null) return "";
        return raw.length() >= 10 ? raw.substring(0, 10) : raw;
    }

    private static String sanitize(String raw) {
        return raw == null ? "" : raw.replace("`", "").replace("*", "").replace("_", " ");
    }
}
