package com.botshop.order.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * Gửi thông báo đơn hàng trực tiếp về Telegram Admin (Admin Telegram ID) sau
 * khi DB commit.
 * Bao phủ toàn bộ loại đơn: Kho tự động (AUTO), Dropship API (TunVnMMO), Buff
 * Token Muse AI,
 * Đơn giao thủ công (MANUAL - cả khi vừa thanh toán lẫn khi giao xong), và Cảnh
 * báo lỗi giao hàng.
 *
 * Luôn gửi ngoài transaction (afterCommit + async) để không bao giờ giữ DB
 * connection pool khi gọi Telegram API.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminOrderTelegramNotifier {

    private static final String MD_UNSAFE_CHARS = "*_`[]";

    private final BotConfig botConfig;
    private final BotMessageSender messageSender;
    private final OrderItemRepository orderItemRepository;
    private final SupplierConfigRepository supplierConfigRepository;

    public void notifyOrderCompletedAfterCommit(OrderTable order) {
        if (order == null) {
            return;
        }
        Long adminChatId = resolveAdminChatId();
        Long rawRenewalGroupId = (botConfig != null && "QUANGTRUC_RENEW".equalsIgnoreCase(order.getOrderType()))
                ? botConfig.getRenewalGroupChatId()
                : null;
        Long renewalGroupId = (rawRenewalGroupId != null && rawRenewalGroupId != 0L) ? rawRenewalGroupId : null;
        if (adminChatId == null && renewalGroupId == null) {
            return;
        }
        try {
            List<OrderItem> items = order.getId() != null
                    ? orderItemRepository.findByOrderIdOrderByIdAsc(order.getId())
                    : List.of();
            String message = buildOrderCompletedMessage(order, items);
            if (adminChatId != null) {
                dispatchAfterCommit(adminChatId, message);
            }
            if (renewalGroupId != null && !renewalGroupId.equals(adminChatId)) {
                dispatchAfterCommit(renewalGroupId, message);
            }
        } catch (Exception ex) {
            log.warn("Không thể tạo thông báo Telegram Admin cho đơn {}: {}", order.getOrderCode(), ex.getMessage());
        }
    }

    public void notifyManualOrderPaidAfterCommit(OrderTable order, List<OrderItem> preloadedItems) {
        Long targetChatId = resolveOrderActionChatId();
        if (targetChatId == null || order == null) {
            return;
        }
        try {
            List<OrderItem> items = (preloadedItems != null && !preloadedItems.isEmpty())
                    ? preloadedItems
                    : (order.getId() != null ? orderItemRepository.findByOrderIdOrderByIdAsc(order.getId())
                            : List.of());
            String message = buildManualOrderPaidMessage(order, items);
            dispatchAfterCommit(targetChatId, message);
        } catch (Exception ex) {
            log.warn("Không thể tạo thông báo Telegram Admin cho đơn thủ công {}: {}", order.getOrderCode(),
                    ex.getMessage());
        }
    }

    public void notifyOrderIssueAfterCommit(OrderTable order, String title, String detail) {
        Long targetChatId = resolveOrderActionChatId();
        if (targetChatId == null || order == null) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("⚠️ *").append(sanitize(title != null ? title : "CẦN KIỂM TRA ĐƠN HÀNG")).append("*\n\n");
            sb.append("• *Mã đơn:* `").append(sanitizeCodeBlock(order.getOrderCode())).append("`\n");
            sb.append("• *Khách hàng:* ").append(formatCustomer(order)).append("\n");
            if (order.getTotalAmount() != null) {
                sb.append("• *Tổng tiền:* *").append(formatVnd(order.getTotalAmount())).append("*\n");
            }
            if (detail != null && !detail.isBlank()) {
                sb.append("• *Chi tiết:* ").append(sanitize(truncate(detail.trim(), 500))).append("\n");
            }
            dispatchAfterCommit(targetChatId, sb.toString());
        } catch (Exception ex) {
            log.warn("Không thể tạo cảnh báo Telegram Admin cho đơn {}: {}", order.getOrderCode(), ex.getMessage());
        }
    }

    /**
     * Group 1 — Cảnh báo giao dịch chuyển khoản ngân hàng cần Admin đối soát (thiếu/sai mã đơn, thừa/thiếu tiền, duyệt tay trùng...).
     */
    public void notifyPaymentReviewAfterCommit(BigDecimal amount, String providerTxId, String rawContent,
                                               String reason, String actionHint) {
        Long targetChatId = resolveOrderActionChatId();
        if (targetChatId == null) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("🏦 *GIAO DỊCH NGÂN HÀNG CẦN ĐỐI SOÁT*\n\n");
            if (amount != null) {
                sb.append("• *Số tiền:* *").append(formatVnd(amount)).append("*\n");
            }
            if (providerTxId != null && !providerTxId.isBlank()) {
                sb.append("• *Mã GD NH:* `").append(sanitizeCodeBlock(providerTxId.trim())).append("`\n");
            }
            if (reason != null && !reason.isBlank()) {
                sb.append("• *Lý do:* ").append(sanitize(truncate(reason.trim(), 250))).append("\n");
            }
            if (rawContent != null && !rawContent.isBlank()) {
                sb.append("• *Nội dung CK:* `").append(sanitizeCodeBlock(truncate(rawContent.trim(), 160))).append("`\n");
            }
            if (actionHint != null && !actionHint.isBlank()) {
                sb.append("\n👉 _").append(sanitize(truncate(actionHint.trim(), 220))).append("_");
            }
            dispatchAfterCommit(targetChatId, sb.toString().trim());
        } catch (Exception ex) {
            log.warn("Không thể tạo cảnh báo đối soát thanh toán Telegram: {}", ex.getMessage());
        }
    }

    String buildOrderCompletedMessage(OrderTable order, List<OrderItem> items) {
        boolean isBuffToken = "BUFF_TOKEN".equalsIgnoreCase(order.getOrderType());
        boolean isQuangTrucRenew = "QUANGTRUC_RENEW".equalsIgnoreCase(order.getOrderType());
        boolean isExternalApi = isBuffToken || isQuangTrucRenew
                || "EXTERNAL_API".equalsIgnoreCase(order.getDeliveryMode());
        boolean isManual = "MANUAL".equalsIgnoreCase(order.getDeliveryMode());

        StringBuilder sb = new StringBuilder();
        if (isBuffToken) {
            sb.append("⚡ *ĐƠN BUFF TOKEN MUSE AI HOÀN TẤT*\n\n");
        } else if (isQuangTrucRenew) {
            sb.append("🔄 *ĐƠN GIA HẠN CHATGPT HOÀN TẤT*\n\n");
        } else if (isExternalApi) {
            sb.append("✅ *ĐƠN DROPSHIP API HOÀN TẤT*\n\n");
        } else if (isManual) {
            sb.append("✅ *ĐƠN THỦ CÔNG ĐÃ GIAO HOÀN TẤT*\n\n");
        } else {
            sb.append("✅ *ĐƠN HÀNG TỰ ĐỘNG HOÀN TẤT*\n\n");
        }

        sb.append("• *Mã đơn shop:* `").append(sanitizeCodeBlock(order.getOrderCode())).append("`\n");
        if (isExternalApi && order.getExternalOrderRef() != null && !order.getExternalOrderRef().isBlank()) {
            String refLabel = isBuffToken ? "Mã batch nguồn" : "Mã đơn nguồn";
            sb.append("• *").append(refLabel).append(":* `").append(sanitizeCodeBlock(order.getExternalOrderRef()))
                    .append("`\n");
        }
        sb.append("• *Khách hàng:* ").append(formatCustomer(order)).append("\n");

        if (isBuffToken) {
            int totalB = order.getBuffTotalBillions() != null ? order.getBuffTotalBillions() : 0;
            sb.append("• *Tổng lượng:* *").append(totalB).append("B* token\n");
            if (order.getBuffOrdersText() != null && !order.getBuffOrdersText().isBlank()) {
                sb.append("• *Chi tiết mã mời:*\n`")
                        .append(sanitizeCodeBlock(truncate(order.getBuffOrdersText().trim(), 400)))
                        .append("`\n");
            }
        } else if (isQuangTrucRenew) {
            sb.append("• *Email gia hạn:* `")
                    .append(sanitizeCodeBlock(order.getInviteEmails() != null ? order.getInviteEmails() : "—"))
                    .append("`\n");
            sb.append("• *Gói gia hạn:* *+").append(order.getRenewMonths() != null ? order.getRenewMonths() : 1)
                    .append(" tháng*\n");
        } else if (items != null && !items.isEmpty()) {
            sb.append("• *Sản phẩm:*\n");
            for (OrderItem item : items) {
                String productName = (item.getProduct() != null && item.getProduct().getName() != null)
                        ? sanitize(item.getProduct().getName())
                        : "Sản phẩm";
                sb.append("  - ").append(productName).append(" × *").append(item.getQuantity()).append("*\n");
            }
            if (order.getInviteEmails() != null && !order.getInviteEmails().isBlank()) {
                sb.append("• *Email mời:* `")
                        .append(sanitizeCodeBlock(truncate(order.getInviteEmails().replace("\n", ", "), 300)))
                        .append("`\n");
            }
        }

        sb.append("• *Thanh toán:* ").append(formatPaymentMethod(order.getPaymentMethod())).append("\n");
        if (order.getVoucherCode() != null && !order.getVoucherCode().isBlank()
                && order.getDiscountAmount() != null && order.getDiscountAmount().signum() > 0) {
            sb.append("• *Voucher:* `").append(sanitizeCodeBlock(order.getVoucherCode())).append("` (-")
                    .append(formatVnd(order.getDiscountAmount())).append(")\n");
        }

        BigDecimal totalAmount = order.getTotalAmount() != null ? order.getTotalAmount() : BigDecimal.ZERO;
        sb.append("• *Khách trả:* *").append(formatVnd(totalAmount)).append("*\n");

        if (isExternalApi) {
            BigDecimal supplierCost = order.getSupplierCostTotal();
            if (supplierCost != null && supplierCost.signum() > 0) {
                BigDecimal netProfit = totalAmount.subtract(supplierCost);
                String profitSign = netProfit.signum() >= 0 ? "+" : "";
                sb.append("• *Vốn nguồn:* ").append(formatVnd(supplierCost)).append("\n");
                sb.append("• *Lãi ròng:* *").append(profitSign).append(formatVnd(netProfit)).append("*\n");
            }
            SupplierConfig supplier = resolveSupplier(items);
            if (supplier != null && supplier.getLastBalanceVnd() != null) {
                String balLabel = isBuffToken ? "Ví nguồn (gần nhất)" : "Ví nguồn còn lại";
                sb.append("• *").append(balLabel).append(":* ")
                        .append(formatVnd(supplier.getLastBalanceVnd())).append("\n");
            }
        }

        if (isManual && order.getManuallyDeliveredBy() != null && !order.getManuallyDeliveredBy().isBlank()) {
            sb.append("• *Người giao:* ").append(sanitize(order.getManuallyDeliveredBy())).append("\n");
        }

        return sb.toString().trim();
    }

    String buildManualOrderPaidMessage(OrderTable order, List<OrderItem> items) {
        StringBuilder sb = new StringBuilder();
        sb.append("🛎️ *ĐƠN THỦ CÔNG MỚI CẦN GIAO!*\n\n");
        sb.append("• *Mã đơn:* `").append(sanitizeCodeBlock(order.getOrderCode())).append("`\n");
        sb.append("• *Khách hàng:* ").append(formatCustomer(order)).append("\n");
        if (items != null && !items.isEmpty()) {
            sb.append("• *Sản phẩm:*\n");
            for (OrderItem item : items) {
                String productName = (item.getProduct() != null && item.getProduct().getName() != null)
                        ? sanitize(item.getProduct().getName())
                        : "Sản phẩm";
                sb.append("  - ").append(productName).append(" × *").append(item.getQuantity()).append("*\n");
            }
        }
        sb.append("• *Thanh toán:* ").append(formatPaymentMethod(order.getPaymentMethod())).append("\n");
        if (order.getVoucherCode() != null && !order.getVoucherCode().isBlank()
                && order.getDiscountAmount() != null && order.getDiscountAmount().signum() > 0) {
            sb.append("• *Voucher:* `").append(sanitizeCodeBlock(order.getVoucherCode())).append("` (-")
                    .append(formatVnd(order.getDiscountAmount())).append(")\n");
        }
        BigDecimal totalAmount = order.getTotalAmount() != null ? order.getTotalAmount() : BigDecimal.ZERO;
        sb.append("• *Tổng tiền:* *").append(formatVnd(totalAmount)).append("*\n\n");
        sb.append("👉 _Vui lòng vào Web Admin → Đơn hàng để giao hàng cho khách!_");
        return sb.toString();
    }

    private SupplierConfig resolveSupplier(List<OrderItem> items) {
        if (supplierConfigRepository == null) {
            return null;
        }
        if (items != null && !items.isEmpty() && items.get(0).getProduct() != null
                && items.get(0).getProduct().getSupplierId() != null) {
            SupplierConfig byId = supplierConfigRepository.findById(items.get(0).getProduct().getSupplierId())
                    .orElse(null);
            if (byId != null) {
                return byId;
            }
        }
        return supplierConfigRepository.findFirstByIsActiveTrueOrderByIdAsc()
                .or(() -> supplierConfigRepository.findFirstByOrderByIdAsc())
                .orElse(null);
    }

    private Long resolveAdminChatId() {
        if (botConfig == null || messageSender == null) {
            return null;
        }
        return botConfig.getAdminChatId();
    }

    /**
     * Group 1 (Đơn cần xử lý: thủ công + lỗi), tự động fallback về adminChatId nếu
     * chưa cấu hình riêng.
     */
    private Long resolveOrderActionChatId() {
        if (botConfig == null || messageSender == null) {
            return null;
        }
        Long groupId = botConfig.getOrderActionGroupChatId();
        if (groupId != null && groupId != 0L) {
            return groupId;
        }
        return botConfig.getAdminChatId();
    }

    private void dispatchAfterCommit(Long adminChatId, String markdownMessage) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    CompletableFuture.runAsync(() -> sendQuietly(adminChatId, markdownMessage));
                }
            });
        } else {
            sendQuietly(adminChatId, markdownMessage);
        }
    }

    private void sendQuietly(Long adminChatId, String markdownMessage) {
        try {
            messageSender.sendMessageToUser(adminChatId, markdownMessage);
        } catch (Exception ex) {
            log.warn("Không thể gửi thông báo đơn hàng Telegram cho Admin (chatId={}): {}", adminChatId,
                    ex.getMessage());
        }
    }

    private String formatCustomer(OrderTable order) {
        String username = order.getCustomerUsername();
        if ((username == null || username.isBlank()) && order.getCustomer() != null) {
            username = order.getCustomer().getUsername();
        }
        String fullName = order.getCustomerFullName();
        if ((fullName == null || fullName.isBlank()) && order.getCustomer() != null) {
            fullName = order.getCustomer().getFirstName();
        }
        Long tgId = order.getCustomerTelegramId();
        if (tgId == null && order.getCustomer() != null) {
            tgId = order.getCustomer().getTelegramId();
        }

        String safeUser = username != null ? sanitizeCodeBlock(username.trim()) : "";
        String safeName = sanitize(fullName);
        if (!safeUser.isEmpty() && !safeName.isEmpty()) {
            return "`@" + safeUser + "` (" + safeName + (tgId != null ? " — `" + tgId + "`" : "") + ")";
        }
        if (!safeUser.isEmpty()) {
            return "`@" + safeUser + "`" + (tgId != null ? " (`" + tgId + "`)" : "");
        }
        if (!safeName.isEmpty()) {
            return safeName + (tgId != null ? " (`" + tgId + "`)" : "");
        }
        return tgId != null ? "ID: `" + tgId + "`" : "Không rõ";
    }

    private String formatPaymentMethod(String method) {
        if (method == null || method.isBlank()) {
            return "Không rõ";
        }
        return switch (method.trim().toUpperCase(Locale.ROOT)) {
            case "BANK_TRANSFER" -> "Chuyển khoản Ngân hàng";
            case "WALLET" -> "Ví Bot";
            case "FREE_VOUCHER" -> "Miễn phí (Voucher)";
            case "FREE" -> "Miễn phí";
            default -> sanitize(method);
        };
    }

    private String formatVnd(BigDecimal amount) {
        if (amount == null) {
            return "0đ";
        }
        return String.format(Locale.US, "%,dđ", amount.longValue());
    }

    private String sanitize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (MD_UNSAFE_CHARS.indexOf(c) < 0) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    private String sanitizeCodeBlock(String raw) {
        if (raw == null)
            return "";
        return raw.replace("`", "'");
    }

    private String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, maxLen) + "...";
    }
}
