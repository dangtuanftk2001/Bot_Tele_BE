package com.botshop.bot.handlers;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.bot.MenuBuilder;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.enums.DeliverySource;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.DeliveryContentBuilder;
import com.botshop.order.service.TelegramDeliverySender;
import com.botshop.order.util.OrderStatusLabels;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static com.botshop.order.service.DeliveryContentBuilder.escapeHtml;

/** Lịch sử đơn hàng của khách trên bot: danh sách phân trang và xem lại nội dung bàn giao. */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderHistoryBotHandler {

    public static final String CALLBACK_PAGE_PREFIX = "MYORD_P_";
    public static final String CALLBACK_VIEW_PREFIX = "MYORD_V_";

    private static final int PAGE_SIZE = 5;
    private static final List<String> HIDDEN_STATUSES = List.of("EXPIRED", "CANCELLED");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final AccountRepository accountRepository;
    private final DeliveryOutboxRepository outboxRepository;
    private final DeliveryContentBuilder deliveryContentBuilder;
    private final TelegramDeliverySender deliverySender;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.botshop.bot.i18n.BotLocaleService localeService;

    private boolean isEn(long chatId) {
        return localeService != null && localeService.isEnglish(chatId);
    }

    private String formatPrice(long chatId, BigDecimal amount) {
        if (localeService != null) {
            return localeService.formatPrice(chatId, amount);
        }
        return formatMoney(amount) + "đ";
    }

    @Transactional(readOnly = true)
    public void sendOrderList(AbsSender sender, long chatId, long telegramUserId, int page, Integer editMessageId) {
        // Phòng thủ 2 lớp: chỉ trả lịch sử trong chat riêng của chính khách (chatId == userId)
        if (chatId != telegramUserId) {
            return;
        }
        boolean en = isEn(chatId);
        int safePage = Math.max(page, 0);
        Page<OrderTable> orders = orderRepository.findHistoryByTelegramId(
                telegramUserId, HIDDEN_STATUSES, PageRequest.of(safePage, PAGE_SIZE));

        StringBuilder text = new StringBuilder(MenuBuilder.emojiTag(MenuBuilder.EMOJI_HISTORY)
                + (en ? " <b>MY ORDERS</b>\n\n" : " <b>ĐƠN HÀNG CỦA TÔI</b>\n\n"));
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();

        if (orders.isEmpty()) {
            if (en) {
                text.append("You have no orders yet. Tap ")
                        .append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_CATEGORY))
                        .append(" <b>Products</b> to start shopping!");
            } else {
                text.append("Bạn chưa có đơn hàng nào. Bấm ")
                        .append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_CATEGORY))
                        .append(" <b>Danh mục</b> để mua hàng nhé!");
            }
        } else {
            for (OrderTable order : orders.getContent()) {
                text.append(statusIcon(order.getStatus())).append(" <code>").append(escapeHtml(order.getOrderCode())).append("</code>")
                        .append(" • ").append(formatPrice(chatId, order.getTotalAmount()))
                        .append(" • ").append(en ? statusLabelEn(order.getStatus()) : OrderStatusLabels.label(order.getStatus()));
                if (order.getCreatedAt() != null) {
                    text.append(" • ").append(order.getCreatedAt().format(DATE_FORMAT));
                }
                text.append("\n");
                rows.add(List.of(MenuBuilder.emojiButton(
                        (en ? "View " : "Xem ") + order.getOrderCode(),
                        CALLBACK_VIEW_PREFIX + order.getId(),
                        MenuBuilder.EMOJI_HISTORY)));
            }
            if (en) {
                text.append("\nPage ").append(safePage + 1).append("/").append(Math.max(orders.getTotalPages(), 1))
                        .append(" — tap an order to view details.");
            } else {
                text.append("\nTrang ").append(safePage + 1).append("/").append(Math.max(orders.getTotalPages(), 1))
                        .append(" — bấm vào đơn để xem chi tiết.");
            }

            List<InlineKeyboardButton> nav = new ArrayList<>();
            if (orders.hasPrevious()) nav.add(MenuBuilder.buildBackButton(en ? "Prev" : "Trước", CALLBACK_PAGE_PREFIX + (safePage - 1)));
            if (orders.hasNext()) nav.add(button(en ? "Next ▶️" : "Sau ▶️", CALLBACK_PAGE_PREFIX + (safePage + 1)));
            if (!nav.isEmpty()) rows.add(nav);
        }

        InlineKeyboardMarkup markup = null;
        if (!rows.isEmpty()) {
            markup = new InlineKeyboardMarkup();
            markup.setKeyboard(rows);
        }
        try {
            if (editMessageId != null) {
                EditMessageText edit = new EditMessageText();
                edit.setChatId(String.valueOf(chatId));
                edit.setMessageId(editMessageId);
                edit.setText(text.toString());
                edit.setParseMode("HTML");
                edit.setReplyMarkup(markup);
                sender.execute(edit);
            } else {
                SendMessage message = new SendMessage();
                message.setChatId(String.valueOf(chatId));
                message.setText(text.toString());
                message.setParseMode("HTML");
                message.setReplyMarkup(markup);
                sender.execute(message);
            }
        } catch (Exception e) {
            log.error("Không thể gửi lịch sử đơn hàng cho chat {}: {}", chatId, e.getMessage());
        }
    }

    private static String statusLabelEn(String status) {
        if (status == null) return "Unknown";
        return switch (status) {
            case "PENDING" -> "Pending Payment";
            case "PAID", "DELIVERY_PENDING", "SUPPLIER_PENDING", "MANUAL_PENDING" -> "Processing";
            case "COMPLETED" -> "Completed";
            case "CANCELLED", "CANCELLED_UNDERPAID" -> "Cancelled";
            case "EXPIRED" -> "Expired";
            case "REFUNDED" -> "Refunded";
            default -> "Under Review";
        };
    }

    @Transactional(readOnly = true)
    public void sendOrderDetail(long chatId, long telegramUserId, long orderId) {
        // Phòng thủ 2 lớp: không bao giờ gửi nội dung bàn giao vào chat khác chat riêng của chủ đơn
        if (chatId != telegramUserId) {
            return;
        }
        boolean en = isEn(chatId);
        OrderTable order = orderRepository.findById(orderId).orElse(null);
        // Chống IDOR: chỉ chủ đơn mới xem được, không tiết lộ đơn có tồn tại hay không
        if (order == null || !Objects.equals(ownerTelegramId(order), telegramUserId)) {
            deliverySender.sendHtml(chatId, en ? "❌ Order not found." : "❌ Không tìm thấy đơn hàng.");
            return;
        }

        List<OrderItem> items = orderItemRepository.findByOrderIdOrderByIdAsc(order.getId());
        StringBuilder text = new StringBuilder(MenuBuilder.emojiTag(MenuBuilder.EMOJI_HISTORY)
                + (en ? " <b>ORDER DETAILS</b>\n\n" : " <b>CHI TIẾT ĐƠN HÀNG</b>\n\n"));
        text.append(en ? "• <b>Order ID:</b> <code>" : "• <b>Mã đơn:</b> <code>")
                .append(escapeHtml(order.getOrderCode())).append("</code>\n");
        if ("BUFF_TOKEN".equalsIgnoreCase(order.getOrderType())) {
            text.append(en ? "• <b>Service:</b> " : "• <b>Dịch vụ:</b> ")
                    .append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_BUFF_TOKEN))
                    .append(" Buff Token Muse AI (<b>")
                    .append(order.getBuffTotalBillions() != null ? order.getBuffTotalBillions() : 0)
                    .append("B</b> token)\n");
            if (order.getBuffOrdersText() != null && !order.getBuffOrdersText().isBlank()) {
                text.append(en ? "• <b>Invite details:</b>\n<pre>" : "• <b>Chi tiết mã mời:</b>\n<pre>")
                        .append(escapeHtml(order.getBuffOrdersText())).append("</pre>\n");
            }
        } else if ("QUANGTRUC_RENEW".equalsIgnoreCase(order.getOrderType())) {
            text.append(en ? "• <b>Service:</b> 🔄 Renew ChatGPT Business (<b>+" : "• <b>Dịch vụ:</b> 🔄 Gia hạn ChatGPT Business (<b>+")
                    .append(order.getRenewMonths() != null ? order.getRenewMonths() : 1)
                    .append(en ? " month(s)</b>)\n" : " tháng</b>)\n");
            if (order.getInviteEmails() != null && !order.getInviteEmails().isBlank()) {
                text.append(en ? "• <b>Renewal email:</b> <code>" : "• <b>Email gia hạn:</b> <code>")
                        .append(escapeHtml(order.getInviteEmails())).append("</code>\n");
            }
        } else {
            text.append(en ? "• <b>Items:</b>\n" : "• <b>Sản phẩm:</b>\n");
            for (OrderItem item : items) {
                text.append("   - ").append(escapeHtml(item.getProduct() != null ? item.getProduct().getName() : ""))
                        .append(" (x").append(item.getQuantity()).append(")\n");
            }
            if (order.getInviteEmails() != null && !order.getInviteEmails().isBlank()) {
                text.append(en ? "• <b>Invite email:</b> <code>" : "• <b>Email mời:</b> <code>")
                        .append(escapeHtml(order.getInviteEmails().replace("\n", ", "))).append("</code>\n");
            }
        }
        if (order.getVoucherCode() != null && !order.getVoucherCode().isBlank()) {
            text.append(en ? "• <b>Voucher:</b> " : "• <b>Mã giảm giá:</b> ")
                    .append(escapeHtml(order.getVoucherCode())).append("\n");
        }
        text.append(en ? "• <b>Total:</b> " : "• <b>Tổng tiền:</b> ")
                .append(formatPrice(chatId, order.getTotalAmount())).append("\n");
        text.append(en ? "• <b>Status:</b> " : "• <b>Trạng thái:</b> ")
                .append(statusIcon(order.getStatus())).append(" ")
                .append(en ? statusLabelEn(order.getStatus()) : OrderStatusLabels.label(order.getStatus())).append("\n");
        if (order.getCreatedAt() != null) {
            text.append(en ? "• <b>Date:</b> " : "• <b>Thời gian:</b> ")
                    .append(order.getCreatedAt().format(DATE_FORMAT)).append("\n");
        }

        // Chỉ đơn đã hoàn tất mới hiển thị lại nội dung bàn giao (đơn hoàn tiền tuyệt đối không)
        if ("COMPLETED".equals(order.getStatus())) {
            String deliveryContent = resolveDeliveryContent(order, items);
            if (deliveryContent != null && !deliveryContent.isBlank()) {
                text.append(en ? "\n🔐 <b>DELIVERY DETAILS</b>\n\n" : "\n🔐 <b>THÔNG TIN BÀN GIAO</b>\n\n")
                        .append(deliveryContent)
                        .append(en
                                ? "\n⚠️ <i>Do not share this message with anyone.</i>"
                                : "\n⚠️ <i>Không chia sẻ tin nhắn này cho người khác.</i>");
            } else {
                text.append(en
                        ? "\nℹ️ This order was delivered directly by Admin. Please contact support if you need help."
                        : "\nℹ️ Đơn hàng đã được Admin bàn giao trực tiếp. Liên hệ Admin nếu cần hỗ trợ.");
            }
        } else if ("PAID_MANUAL_PENDING".equals(order.getStatus())) {
            text.append(en
                    ? "\n⏳ Admin is processing your order. You will receive your items shortly."
                    : "\n⏳ Admin đang xử lý, bot sẽ gửi thông tin cho bạn ngay khi hoàn tất.");
        }

        TelegramDeliverySender.Result result = deliverySender.sendHtml(chatId, text.toString());
        if (!result.success()) {
            log.error("Không thể gửi chi tiết đơn {} cho chat {}: {}", order.getOrderCode(), chatId, result.error());
        }
    }

    private String resolveDeliveryContent(OrderTable order, List<OrderItem> items) {
        DeliveryOutbox outbox = outboxRepository.findByOrderId(order.getId()).orElse(null);
        if (outbox != null && outbox.getCredentialContent() != null) {
            return outbox.getCredentialContent();
        }

        // Đơn MANUAL hoàn tất trước khi có Outbox giao thủ công: dựng lại từ dữ liệu gốc
        if (order.getDeliverySource() == DeliverySource.CUSTOM) {
            return order.getManualDeliveryContent() != null
                    ? deliveryContentBuilder.buildCustomBlock(items, order.getManualDeliveryContent())
                    : null;
        }

        StringBuilder sb = new StringBuilder();
        for (OrderItem item : items) {
            List<Account> sold = accountRepository.findByOrderItemId(item.getId()).stream()
                    .filter(acc -> "SOLD".equals(acc.getStatus()))
                    .toList();
            if (!sold.isEmpty()) {
                sb.append(deliveryContentBuilder.buildItemBlock(item, sold));
            }
        }
        return sb.toString();
    }

    private Long ownerTelegramId(OrderTable order) {
        if (order.getCustomerTelegramId() != null) {
            return order.getCustomerTelegramId();
        }
        return order.getCustomer() != null ? order.getCustomer().getTelegramId() : null;
    }

    private InlineKeyboardButton button(String text, String callbackData) {
        InlineKeyboardButton button = new InlineKeyboardButton();
        button.setText(text);
        button.setCallbackData(callbackData);
        return button;
    }

    private String formatMoney(BigDecimal amount) {
        return String.format("%,d", amount != null ? amount.longValue() : 0L);
    }

    private String statusIcon(String status) {
        if (status == null) return "•";
        return switch (status) {
            case "COMPLETED" -> "✅";
            case "PENDING", "DELIVERY_PENDING", "SUPPLIER_PENDING", "PAID_MANUAL_PENDING" -> "⏳";
            case "REFUNDED" -> "💰";
            case "DELIVERY_FAILED", "PAID_REVIEW_REQUIRED", "DELIVERY_REVIEW_REQUIRED", "SUPPLIER_REVIEW_REQUIRED" -> "⚠️";
            default -> "❌";
        };
    }
}
