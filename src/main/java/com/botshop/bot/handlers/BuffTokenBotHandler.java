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
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.supplier.service.SupplierPricingService;
import com.botshop.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class BuffTokenBotHandler {

    public static final String BUFF_BANK_PREFIX = "BUFF_BANK:";
    public static final String BUFF_WALLET_PREFIX = "BUFF_WALLET:";

    private static final String STALE_BUFF_MESSAGE = "⚠️ Tin nhắn báo giá Buff Token này đã cũ hoặc phiên đã hết hạn. "
            + "Vui lòng bấm ⚡ Buff Token Muse AI để kiểm tra giá lại.";

    private final SupplierConfigRepository supplierConfigRepository;
    private final SupplierApiClient supplierApiClient;
    private final SupplierPricingService supplierPricingService;
    private final BotSessionService sessionService;
    private final WalletService walletService;
    private final TelegramCustomerRepository customerRepository;
    private final CheckoutFacade checkoutFacade;
    private final PaymentConfigRepository paymentConfigRepository;
    private final OrderRepository orderRepository;
    private final NotificationService notificationService;
    private final BotMessageSender messageSender;

    private SupplierConfig findActiveBuffSupplier() {
        return supplierConfigRepository.findFirstByIsActiveTrueAndBuffEnabledTrueOrderByIdAsc()
                .or(() -> supplierConfigRepository.findFirstByIsActiveTrueOrderByIdAsc())
                .orElse(null);
    }

    public void handleBuffRequest(AbsSender sender, long chatId) {
        SupplierConfig supplier = findActiveBuffSupplier();
        if (supplier == null || !Boolean.TRUE.equals(supplier.getBuffEnabled())
                || supplier.getApiKeyEncrypted() == null || supplier.getApiKeyEncrypted().isBlank()) {
            messageSender.sendMessageToUser(sender, chatId,
                    "⚠️ Dịch vụ *Buff Token Muse AI* hiện đang tạm ngưng. Vui lòng quay lại sau hoặc liên hệ Admin!");
            return;
        }

        UserSession session = sessionService.getSession(chatId);
        session.setState(SessionState.AWAITING_BUFF_INPUT);
        session.setProductId(null);
        session.setQuantity(null);
        session.setVoucherCode(null);
        session.setBuffOrdersText(null);
        session.setBuffTotalBillions(null);
        session.setBuffExpectedCostVnd(null);
        session.setBuffSellPriceVnd(null);
        session.setCheckoutNonce(null);
        sessionService.updateSession(chatId, session);

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        List<InlineKeyboardButton> row = new ArrayList<>();
        row.add(MenuBuilder.emojiButton("Hủy", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL));
        markup.setKeyboard(List.of(row));

        String autoPriceLabel = supplierPricingService.formatBuffDisplayPriceLabel(supplier);
        String priceInfo = (autoPriceLabel != null && !autoPriceLabel.isBlank())
                ? MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE) + " *Đơn giá hiện tại:* *" + autoPriceLabel + "*\n\n"
                : "";

        String guide = MenuBuilder.emojiTag(MenuBuilder.EMOJI_BUFF_TOKEN) + " *BUFF TOKEN MUSE AI*\n\n"
                + priceInfo
                + "Vui lòng gửi danh sách mã mời và số lượng token cần buff theo cú pháp:\n"
                + "`MÃ_MỜI SỐ_LƯỢNG_B` *(mỗi dòng 1 mã, từ 1 đến 30 tỷ token/mã)*\n\n"
                + "📌 *Ví dụ:*\n"
                + "`ABBADJ 20`\n"
                + "_Hoặc nhiều mã cùng lúc:_\n"
                + "`ABBADJ 20`\n"
                + "`ABCDGD 15`\n\n"
                + "⏳ Sau khi gửi, Bot sẽ tự động kiểm tra mã và báo giá chi tiết trước khi thanh toán.";

        messageSender.sendMessageWithMarkup(sender, chatId, guide, markup);
    }

    public void handleBuffTextInput(AbsSender sender, long chatId, String messageText, UserSession session) {
        SupplierConfig supplier = findActiveBuffSupplier();
        if (supplier == null || !Boolean.TRUE.equals(supplier.getBuffEnabled())) {
            sessionService.clearSession(chatId);
            messageSender.sendMessageToUser(sender, chatId, "⚠️ Dịch vụ *Buff Token Muse AI* hiện đang tạm ngưng.");
            return;
        }

        String cleanedInput = messageText != null ? messageText.trim() : "";
        if (cleanedInput.isEmpty()) {
            messageSender.sendMessageToUser(sender, chatId, "Vui lòng nhập ít nhất 1 dòng theo cú pháp `MÃ_MỜI SỐ_LƯỢNG_B` (VD: `ABBADJ 20`).");
            return;
        }

        SupplierApiClient.HttpCallResult<SupplierApiDtos.BuffCheckResponse> res =
                supplierApiClient.checkBuffOrder(supplier, cleanedInput);

        if (!res.is2xx() || res.body() == null || !res.body().isSuccess()) {
            String err = res.errorMessage() != null ? res.errorMessage()
                    : (res.body() != null && res.body().getError() != null ? res.body().getError() : "Cú pháp không hợp lệ");
            messageSender.sendMessageToUser(sender, chatId,
                    "❌ *Kiểm tra mã thất bại:* " + err + "\n\nVui lòng kiểm tra lại cú pháp (VD: `ABBADJ 20`) và gửi lại, hoặc bấm /start để hủy.");
            return;
        }

        SupplierApiDtos.BuffCheckResponse body = res.body();
        if (!Boolean.TRUE.equals(body.getFundable())) {
            sessionService.clearSession(chatId);
            messageSender.sendMessageToUser(sender, chatId,
                    "⏳ *Dịch vụ Buff Token Muse AI hiện đang tạm quá tải / bảo trì từ nhà cung cấp.*\nVui lòng thử lại sau ít phút nhé!");
            return;
        }

        List<SupplierApiDtos.BuffBreakdownItem> breakdown = body.getOrdersBreakdown() != null
                ? body.getOrdersBreakdown() : List.of();
        List<String> invalidLines = new ArrayList<>();
        int totalBillions = 0;
        StringBuilder linesSummary = new StringBuilder();
        for (SupplierApiDtos.BuffBreakdownItem item : breakdown) {
            if (!Boolean.TRUE.equals(item.getValid())) {
                invalidLines.add("Dòng " + item.getLineNo() + " (" + item.getInviteCode() + "): "
                        + (item.getError() != null ? item.getError() : "không hợp lệ"));
            } else {
                int qty = item.getQuantityB() != null ? item.getQuantityB() : 0;
                totalBillions += qty;
                linesSummary.append("• `").append(item.getInviteCode()).append("` — *").append(qty).append("B* token\n");
            }
        }

        if (!invalidLines.isEmpty() || totalBillions <= 0) {
            messageSender.sendMessageToUser(sender, chatId,
                    "❌ *Có dòng không hợp lệ:*\n" + String.join("\n", invalidLines) + "\n\nVui lòng sửa lại và gửi lại nhé!");
            return;
        }

        BigDecimal supplierCostVnd = body.getSellPriceVnd();
        updateCachedBuffUnitCost(supplier, supplierCostVnd, totalBillions);
        BigDecimal customerPriceVnd = supplierPricingService.calculateBuffSellPrice(supplier, supplierCostVnd, totalBillions);
        if (customerPriceVnd == null || customerPriceVnd.signum() <= 0) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Không tính được giá đơn hàng. Vui lòng thử lại sau.");
            return;
        }

        String nonce = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        session.setState(SessionState.IDLE);
        session.setBuffOrdersText(cleanedInput);
        session.setBuffTotalBillions(totalBillions);
        session.setBuffExpectedCostVnd(supplierCostVnd);
        session.setBuffSellPriceVnd(customerPriceVnd);
        session.setCheckoutNonce(nonce);
        sessionService.updateSession(chatId, session);

        BigDecimal walletBalance = walletService.getBalance(chatId);
        String text = MenuBuilder.emojiTag(MenuBuilder.EMOJI_BUFF_TOKEN) + " *XÁC NHẬN ĐƠN BUFF TOKEN MUSE AI*\n\n"
                + linesSummary
                + "\n• *Tổng lượng:* *" + totalBillions + "B* token\n"
                + "• *Tổng thanh toán:* *" + String.format("%,d", customerPriceVnd.longValue()) + "đ*\n"
                + "• *Số dư ví hiện tại:* *" + String.format("%,d", walletBalance.longValue()) + "đ*\n\n"
                + "⏳ _Thời gian xử lý dự kiến: 1–2 phút sau khi thanh toán._\n"
                + "Vui lòng chọn phương thức thanh toán bên dưới:";

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();

        rows.add(List.of(MenuBuilder.emojiButton("Chuyển khoản Ngân hàng", BUFF_BANK_PREFIX + nonce, MenuBuilder.EMOJI_BANK_TRANSFER)));
        rows.add(List.of(MenuBuilder.emojiButton("Thanh toán qua Ví Bot", BUFF_WALLET_PREFIX + nonce, MenuBuilder.EMOJI_WALLET)));
        rows.add(List.of(MenuBuilder.emojiButton("Hủy đơn", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));

        markup.setKeyboard(rows);

        SendMessage message = new SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(text);
        message.setParseMode("Markdown");
        message.setReplyMarkup(markup);
        try {
            sender.execute(message);
        } catch (Exception e) {
            log.error("Lỗi gửi báo giá Buff Token: {}", e.getMessage());
        }
    }

    public void processBuffBankPayment(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        String callData = update.getCallbackQuery().getData();

        UserSession session = requireFreshBuffSession(sender, chatId, callData);
        if (session == null) return;

        messageSender.editMessage(sender, chatId, messageId,
                "⏳ Đang tạo mã QR thanh toán đơn Buff Token, vui lòng chờ...", null);

        ensureCustomerExists(chatId, update);

        OrderTable order;
        try {
            CheckoutFacade.CheckoutResult result = checkoutFacade.checkoutBuffOnce(
                    chatId,
                    session.getBuffOrdersText(),
                    session.getBuffTotalBillions(),
                    session.getBuffExpectedCostVnd(),
                    session.getBuffSellPriceVnd(),
                    "BANK_TRANSFER",
                    "BUFF_" + chatId + "_" + nonceOf(callData)
            );
            if (result.duplicate()) return;
            order = result.order();
        } catch (Exception e) {
            messageSender.sendMessageToUser(sender, chatId, "❌ Lỗi tạo đơn Buff Token: " + e.getMessage());
            return;
        }

        sessionService.clearSession(chatId);

        PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
        String bankName = config != null ? config.getBankName() : "Chưa cấu hình";
        String bankCode = config != null ? config.getBankCode() : null;
        String accNum = config != null ? config.getAccountNumber() : "Chưa cấu hình";
        String accName = config != null ? config.getAccountHolder() : "Chưa cấu hình";
        int timeout = (config != null && config.getPaymentTimeoutMinutes() != null && config.getPaymentTimeoutMinutes() > 0)
                ? config.getPaymentTimeoutMinutes() : 5;

        String orderCode = order.getOrderCode();
        BigDecimal subtotal = order.getSubtotalAmount();
        BigDecimal fee = order.getFeeAmount();
        BigDecimal total = order.getTotalAmount();

        String safeBankName = bankName != null ? bankName.replace("_", " ").replaceAll("[*`\\[\\]]", "").trim() : "Chưa cấu hình";
        String safeAccName = accName != null ? accName.replace("_", " ").replaceAll("[*`\\[\\]]", "").trim() : "Chưa cấu hình";

        StringBuilder sb = new StringBuilder(MenuBuilder.emojiTag(MenuBuilder.EMOJI_PAYMENT) + " *THANH TOÁN ĐƠN BUFF TOKEN MUSE AI*\n\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_HISTORY)).append(" Mã đơn hàng: `").append(orderCode).append("`\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_BUFF_TOKEN)).append(" Tổng lượng: *").append(order.getBuffTotalBillions()).append("B* token\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE)).append(" Tiền dịch vụ: *").append(String.format("%,d", subtotal.longValue())).append("đ*\n");
        if (fee != null && fee.compareTo(BigDecimal.ZERO) > 0) {
            sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_DEPOSIT)).append(" Phí giao dịch: *").append(String.format("%,d", fee.longValue())).append("đ*\n");
        }
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_DEPOSIT)).append(" Tổng thanh toán: *").append(String.format("%,d", total.longValue())).append("đ*\n\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_BANK_TRANSFER)).append(" *THÔNG TIN CHUYỂN KHOẢN:*\n");
        sb.append("• Ngân hàng: *").append(safeBankName).append("*\n");
        sb.append("• Số TK: `").append(accNum).append("`\n");
        sb.append("• Chủ TK: *").append(safeAccName).append("*\n");
        sb.append("• Số tiền: `").append(total.longValue()).append("`\n");
        sb.append("• Nội dung CK: `").append(orderCode).append("`\n\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_NOTIFY))
                .append(" _(Vui lòng chuyển khoản đúng số tiền và nội dung trong vòng ").append(timeout).append(" phút)_");

        InlineKeyboardMarkup qrMarkup = new InlineKeyboardMarkup();
        qrMarkup.setKeyboard(List.of(List.of(
                MenuBuilder.emojiButton("Hủy đơn hàng này", "CANCEL_ORD_" + orderCode, MenuBuilder.EMOJI_CANCEL))));

        Integer qrMsgId = messageSender.sendVietQR(sender, chatId, bankName, bankCode, accNum, accName,
                total, orderCode, sb.toString(), qrMarkup);
        if (qrMsgId != null) {
            messageSender.deleteMessage(sender, chatId, (int) messageId);
            order.setTelegramMessageId(qrMsgId);
            orderRepository.save(order);
        }

        notificationService.createNotification(
                "Đơn Buff Token mới",
                "Đơn Buff Token " + orderCode + " (" + order.getBuffTotalBillions() + "B) vừa được đặt qua Ngân hàng.",
                "ORDER",
                orderCode
        );
    }

    public void processBuffWalletPayment(AbsSender sender, Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        String callData = update.getCallbackQuery().getData();

        UserSession session = requireFreshBuffSession(sender, chatId, callData);
        if (session == null) return;

        messageSender.editMessage(sender, chatId, messageId,
                "⏳ Đang thanh toán ví cho đơn Buff Token, vui lòng chờ...", null);

        ensureCustomerExists(chatId, update);

        OrderTable order;
        try {
            CheckoutFacade.CheckoutResult result = checkoutFacade.checkoutBuffOnce(
                    chatId,
                    session.getBuffOrdersText(),
                    session.getBuffTotalBillions(),
                    session.getBuffExpectedCostVnd(),
                    session.getBuffSellPriceVnd(),
                    "WALLET",
                    "BUFF_" + chatId + "_" + nonceOf(callData)
            );
            if (result.duplicate()) return;
            order = result.order();
        } catch (Exception e) {
            String errorMsg = (e.getMessage() != null && !e.getMessage().isBlank())
                    ? e.getMessage() : "Hệ thống gặp sự cố, vui lòng thử lại sau";
            messageSender.sendMessageToUser(sender, chatId, "❌ Thanh toán Ví thất bại: " + errorMsg);
            return;
        }

        sessionService.clearSession(chatId);

        messageSender.editMessage(
                sender, chatId, messageId,
                "✅ Đã thanh toán *" + String.format("%,d", order.getTotalAmount().longValue())
                        + "đ* từ Ví cho đơn Buff Token `" + order.getOrderCode()
                        + "`!\n⏳ Hệ thống đang gửi lệnh buff token và sẽ tự động báo kết quả cho bạn...",
                null);

        notificationService.createNotification(
                "Đơn Buff Token mới (Ví)",
                "Đơn Buff Token " + order.getOrderCode() + " (" + order.getBuffTotalBillions() + "B) vừa thanh toán bằng Ví.",
                "ORDER",
                order.getOrderCode()
        );
    }

    private void updateCachedBuffUnitCost(SupplierConfig supplier, BigDecimal totalCostVnd, int totalBillions) {
        if (supplier == null || totalCostVnd == null || totalCostVnd.signum() <= 0 || totalBillions <= 0) {
            return;
        }
        try {
            BigDecimal liveUnitCost = totalCostVnd.divide(
                    BigDecimal.valueOf(totalBillions), 2, java.math.RoundingMode.HALF_UP);
            BigDecimal current = supplier.getBuffUnitCostVnd();
            if (current == null || current.compareTo(liveUnitCost) != 0) {
                supplier.setBuffUnitCostVnd(liveUnitCost);
                supplier.setBuffCostSyncedAt(java.time.LocalDateTime.now());
                supplierConfigRepository.save(supplier);
            }
        } catch (Exception e) {
            log.debug("Không thể cập nhật cache buffUnitCostVnd: {}", e.getMessage());
        }
    }

    private void ensureCustomerExists(long chatId, Update update) {
        customerRepository.findByTelegramId(chatId).orElseGet(() -> {
            TelegramCustomer newCustomer = new TelegramCustomer();
            newCustomer.setTelegramId(chatId);
            if (update.hasCallbackQuery() && update.getCallbackQuery().getFrom() != null) {
                var from = update.getCallbackQuery().getFrom();
                newCustomer.setFirstName(from.getFirstName());
                newCustomer.setLastName(from.getLastName());
                newCustomer.setUsername(from.getUserName());
            }
            return customerRepository.save(newCustomer);
        });
    }

    private String nonceOf(String callData) {
        if (callData == null) return null;
        int idx = callData.indexOf(':');
        return idx >= 0 && idx < callData.length() - 1 ? callData.substring(idx + 1) : null;
    }

    private UserSession requireFreshBuffSession(AbsSender sender, long chatId, String callData) {
        UserSession session = sessionService.getSession(chatId);
        String nonce = nonceOf(callData);
        if (session.getBuffOrdersText() == null || session.getBuffSellPriceVnd() == null
                || session.getBuffTotalBillions() == null || nonce == null
                || !nonce.equals(session.getCheckoutNonce())) {
            messageSender.sendMessageToUser(sender, chatId, STALE_BUFF_MESSAGE);
            return null;
        }
        return session;
    }
}
