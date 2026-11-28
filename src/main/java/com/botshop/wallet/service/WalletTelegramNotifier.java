package com.botshop.wallet.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.order.entity.OrderTable;
import com.botshop.wallet.entity.Wallet;
import com.botshop.wallet.entity.WalletTransaction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * Group 3 — Gửi thông báo biến động tiền / Ví (nạp tiền, trừ tiền, hoàn tiền, điều chỉnh Admin)
 * trực tiếp về Group Telegram Biến động tiền sau khi DB commit.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WalletTelegramNotifier {

    private static final String MD_UNSAFE = "*_`[]";

    private final BotConfig botConfig;
    private final BotMessageSender messageSender;

    public void notifyTransactionAfterCommit(WalletTransaction tx) {
        if (tx == null || botConfig == null || messageSender == null) {
            return;
        }
        Long groupChatId = botConfig.getWalletGroupChatId();
        if (groupChatId == null || groupChatId == 0L) {
            return;
        }
        try {
            String message = buildWalletTransactionMessage(tx);
            if (message == null || message.isBlank()) {
                return;
            }
            dispatchAfterCommit(groupChatId, message);
        } catch (Exception ex) {
            log.warn("Không thể tạo thông báo Telegram biến động ví: {}", ex.getMessage());
        }
    }

    /**
     * Group 3 — Thông báo khi nhận tiền chuyển khoản trực tiếp thanh toán đơn hàng (SePay hoặc Admin duyệt tay).
     */
    public void notifyBankOrderPaymentAfterCommit(OrderTable order, BigDecimal receivedAmount,
                                                  String bankTxRef, boolean manuallyConfirmed) {
        if (order == null || botConfig == null || messageSender == null) {
            return;
        }
        Long groupChatId = botConfig.getWalletGroupChatId();
        if (groupChatId == null || groupChatId == 0L) {
            return;
        }
        try {
            BigDecimal amount = receivedAmount != null
                    ? receivedAmount
                    : (order.getTotalAmount() != null ? order.getTotalAmount() : BigDecimal.ZERO);
            StringBuilder sb = new StringBuilder();
            sb.append(manuallyConfirmed
                    ? "💳 *DUYỆT TAY CHUYỂN KHOẢN ĐƠN HÀNG*\n\n"
                    : "💳 *NHẬN CHUYỂN KHOẢN ĐƠN HÀNG*\n\n");
            sb.append("• *Khách hàng:* ").append(formatOrderCustomer(order)).append("\n");
            sb.append("• *Số tiền:* *+").append(formatVnd(amount.abs())).append("*\n");
            sb.append("• *Mã đơn:* `").append(order.getOrderCode() != null ? order.getOrderCode().replace("`", "'") : "—").append("`\n");
            if (bankTxRef != null && !bankTxRef.isBlank()) {
                sb.append("• *Mã GD NH:* `").append(bankTxRef.trim().replace("`", "'")).append("`\n");
            }
            sb.append("• *Kênh:* ").append(manuallyConfirmed ? "Admin xác nhận thủ công" : "Chuyển khoản tự động (SePay)");
            dispatchAfterCommit(groupChatId, sb.toString().trim());
        } catch (Exception ex) {
            log.warn("Không thể tạo thông báo chuyển khoản đơn hàng tới Group 3: {}", ex.getMessage());
        }
    }

    private void dispatchAfterCommit(Long groupChatId, String message) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    CompletableFuture.runAsync(() -> sendQuietly(groupChatId, message));
                }
            });
        } else {
            CompletableFuture.runAsync(() -> sendQuietly(groupChatId, message));
        }
    }

    private String formatOrderCustomer(OrderTable order) {
        if (order.getCustomer() != null) {
            return formatCustomer(order.getCustomer());
        }
        String user = order.getCustomerUsername() != null ? order.getCustomerUsername().trim().replace("`", "") : "";
        String name = sanitize(order.getCustomerFullName());
        Long tgId = order.getCustomerTelegramId();
        if (!user.isEmpty() && !name.isEmpty()) {
            return "`@" + user + "` (" + name + (tgId != null ? " — `" + tgId + "`" : "") + ")";
        }
        if (!user.isEmpty()) {
            return "`@" + user + "`" + (tgId != null ? " (`" + tgId + "`)" : "");
        }
        if (!name.isEmpty()) {
            return name + (tgId != null ? " (`" + tgId + "`)" : "");
        }
        return tgId != null ? "ID: `" + tgId + "`" : "Không rõ";
    }

    String buildWalletTransactionMessage(WalletTransaction tx) {
        String type = tx.getType() != null ? tx.getType().trim().toUpperCase(Locale.ROOT) : "";
        BigDecimal amount = tx.getAmount() != null ? tx.getAmount() : BigDecimal.ZERO;
        boolean isCredit = switch (type) {
            case "DEPOSIT", "REFUND", "ADMIN_ADJUST_ADD" -> true;
            case "PURCHASE", "ADMIN_ADJUST_SUB" -> false;
            default -> amount.signum() >= 0;
        };

        String header = switch (type) {
            case "DEPOSIT" -> "🟢 *NẠP TIỀN VÀO VÍ*";
            case "PURCHASE" -> "🔴 *TRỪ TIỀN TỪ VÍ (THANH TOÁN ĐƠN)*";
            case "REFUND" -> "🟡 *HOÀN TIỀN VÀO VÍ*";
            case "ADMIN_ADJUST_ADD" -> "🟢 *ADMIN CỘNG TIỀN VÍ*";
            case "ADMIN_ADJUST_SUB" -> "🔴 *ADMIN TRỪ TIỀN VÍ*";
            default -> isCredit ? "🟢 *BIẾN ĐỘNG VÍ (+)*" : "🔴 *BIẾN ĐỘNG VÍ (-)*";
        };

        String sign = isCredit ? "+" : "-";
        String formattedAbs = formatVnd(amount.abs());

        Wallet wallet = tx.getWallet();
        TelegramCustomer customer = wallet != null ? wallet.getCustomer() : null;

        StringBuilder sb = new StringBuilder();
        sb.append(header).append("\n\n");
        sb.append("• *Khách hàng:* ").append(formatCustomer(customer)).append("\n");
        sb.append("• *Số tiền:* *").append(sign).append(formattedAbs).append("*\n");
        if (tx.getBalanceBefore() != null && tx.getBalanceAfter() != null) {
            sb.append("• *Số dư:* ")
                    .append(formatVnd(tx.getBalanceBefore()))
                    .append(" → *")
                    .append(formatVnd(tx.getBalanceAfter()))
                    .append("*\n");
        }
        String ref = tx.getOrder() != null && tx.getOrder().getOrderCode() != null
                ? tx.getOrder().getOrderCode()
                : tx.getReferenceCode();
        if (ref != null && !ref.isBlank()) {
            sb.append("• *Mã tham chiếu:* `").append(ref.replace("`", "'")).append("`\n");
        }
        if (tx.getDescription() != null && !tx.getDescription().isBlank()) {
            String desc = sanitize(tx.getDescription().trim());
            if (desc.length() > 250) {
                desc = desc.substring(0, 250) + "...";
            }
            sb.append("• *Nội dung:* ").append(desc);
        }
        return sb.toString().trim();
    }

    private void sendQuietly(Long chatId, String message) {
        try {
            messageSender.sendMessageToUser(chatId, message);
        } catch (Exception ex) {
            log.warn("Không thể gửi thông báo biến động ví tới group {}: {}", chatId, ex.getMessage());
        }
    }

    private String formatCustomer(TelegramCustomer customer) {
        if (customer == null) return "Không rõ";
        String user = customer.getUsername() != null ? customer.getUsername().trim().replace("`", "") : "";
        String name = sanitize(customer.getFirstName());
        Long tgId = customer.getTelegramId();
        if (!user.isEmpty() && !name.isEmpty()) {
            return "`@" + user + "` (" + name + (tgId != null ? " — `" + tgId + "`" : "") + ")";
        }
        if (!user.isEmpty()) {
            return "`@" + user + "`" + (tgId != null ? " (`" + tgId + "`)" : "");
        }
        if (!name.isEmpty()) {
            return name + (tgId != null ? " (`" + tgId + "`)" : "");
        }
        return tgId != null ? "ID: `" + tgId + "`" : "Không rõ";
    }

    private String formatVnd(BigDecimal amount) {
        return String.format(Locale.US, "%,dđ", amount != null ? amount.longValue() : 0L);
    }

    private String sanitize(String raw) {
        if (raw == null || raw.isBlank()) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (MD_UNSAFE.indexOf(c) < 0) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }
}
