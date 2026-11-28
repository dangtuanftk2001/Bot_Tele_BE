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

    @Transactional(readOnly = true)
    public void sendOrderList(AbsSender sender, long chatId, long telegramUserId, int page, Integer editMessageId) {
        // Phòng thủ 2 lớp: chỉ trả lịch sử trong chat riêng của chính khách (chatId == userId)
        if (chatId != telegramUserId) {
            return;
        }
        int safePage = Math.max(page, 0);
        Page<OrderTable> orders = orderRepository.findHistoryByTelegramId(
                telegramUserId, HIDDEN_STATUSES, PageRequest.of(safePage, PAGE_SIZE));

        StringBuilder text = new StringBuilder(MenuBuilder.emojiTag(MenuBuilder.EMOJI_HISTORY) + " <b>ĐƠN HÀNG CỦA TÔI</b>\n\n");
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();

        if (orders.isEmpty()) {
            text.append("Bạn chưa có đơn hàng nào. Bấm ")
                    .append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_CATEGORY))
                    .append(" <b>Danh mục</b> để mua hàng nhé!");
        } else {
            for (OrderTable order : orders.getContent()) {
                text.append(statusIcon(order.getStatus())).append(" <code>").append(escapeHtml(order.getOrderCode())).append("</code>")
                        .append(" • ").append(formatMoney(order.getTotalAmount())).append("đ")
                        .append(" • ").append(OrderStatusLabels.label(order.getStatus()));
                if (order.getCreatedAt() != null) {
                    text.append(" • ").append(order.getCreatedAt().format(DATE_FORMAT));
                }
                text.append("\n");
                rows.add(List.of(MenuBuilder.emojiButton("Xem " + order.getOrderCode(), CALLBACK_VIEW_PREFIX + order.getId(), MenuBuilder.EMOJI_HISTORY)));
            }
            text.append("\nTrang ").append(safePage + 1).append("/").append(Math.max(orders.getTotalPages(), 1))
                    .append(" — bấm vào đơn để xem chi tiết.");

            List<InlineKeyboardButton> nav = new ArrayList<>();
            if (orders.hasPrevious()) nav.add(MenuBuilder.buildBackButton("Trước", CALLBACK_PAGE_PREFIX + (safePage - 1)));
            if (orders.hasNext()) nav.add(button("Sau ▶️", CALLBACK_PAGE_PREFIX + (safePage + 1)));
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

    @Transactional(readOnly = true)
    public void sendOrderDetail(long chatId, long telegramUserId, long orderId) {
        // Phòng thủ 2 lớp: không bao giờ gửi nội dung bàn giao vào chat khác chat riêng của chủ đơn
        if (chatId != telegramUserId) {
            return;
        }
        OrderTable order = orderRepository.findById(orderId).orElse(null);
        // Chống IDOR: chỉ chủ đơn mới xem được, không tiết lộ đơn có tồn tại hay không
        if (order == null || !Objects.equals(ownerTelegramId(order), telegramUserId)) {
            deliverySender.sendHtml(chatId, "❌ Không tìm thấy đơn hàng.");
            return;
        }

        List<OrderItem> items = orderItemRepository.findByOrderIdOrderByIdAsc(order.getId());
        StringBuilder text = new StringBuilder(MenuBuilder.emojiTag(MenuBuilder.EMOJI_HISTORY) + " <b>CHI TIẾT ĐƠN HÀNG</b>\n\n");
        text.append("• <b>Mã đơn:</b> <code>").append(escapeHtml(order.getOrderCode())).append("</code>\n");
        if ("BUFF_TOKEN".equalsIgnoreCase(order.getOrderType())) {
            text.append("• <b>Dịch vụ:</b> ").append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_BUFF_TOKEN))
                    .append(" Buff Token Muse AI (<b>")
                    .append(order.getBuffTotalBillions() != null ? order.getBuffTotalBillions() : 0)
                    .append("B</b> token)\n");
            if (order.getBuffOrdersText() != null && !order.getBuffOrdersText().isBlank()) {
                text.append("• <b>Chi tiết mã mời:</b>\n<pre>").append(escapeHtml(order.getBuffOrdersText())).append("</pre>\n");
            }
        } else if ("QUANGTRUC_RENEW".equalsIgnoreCase(order.getOrderType())) {
            text.append("• <b>Dịch vụ:</b> 🔄 Gia hạn ChatGPT Business (<b>+")
                    .append(order.getRenewMonths() != null ? order.getRenewMonths() : 1)
                    .append(" tháng</b>)\n");
            if (order.getInviteEmails() != null && !order.getInviteEmails().isBlank()) {
                text.append("• <b>Email gia hạn:</b> <code>").append(escapeHtml(order.getInviteEmails())).append("</code>\n");
            }
        } else {
            text.append("• <b>Sản phẩm:</b>\n");
            for (OrderItem item : items) {
                text.append("   - ").append(escapeHtml(item.getProduct() != null ? item.getProduct().getName() : ""))
                        .append(" (x").append(item.getQuantity()).append(")\n");
            }
            if (order.getInviteEmails() != null && !order.getInviteEmails().isBlank()) {
                text.append("• <b>Email mời:</b> <code>")
                        .append(escapeHtml(order.getInviteEmails().replace("\n", ", "))).append("</code>\n");
            }
        }
        if (order.getVoucherCode() != null && !order.getVoucherCode().isBlank()) {
            text.append("• <b>Mã giảm giá:</b> ").append(escapeHtml(order.getVoucherCode())).append("\n");
        }
        text.append("• <b>Tổng tiền:</b> ").append(formatMoney(order.getTotalAmount())).append("đ\n");
        text.append("• <b>Trạng thái:</b> ").append(statusIcon(order.getStatus())).append(" ")
                .append(OrderStatusLabels.label(order.getStatus())).append("\n");
        if (order.getCreatedAt() != null) {
            text.append("• <b>Thời gian:</b> ").append(order.getCreatedAt().format(DATE_FORMAT)).append("\n");
        }

        // Chỉ đơn đã hoàn tất mới hiển thị lại nội dung bàn giao (đơn hoàn tiền tuyệt đối không)
        if ("COMPLETED".equals(order.getStatus())) {
            String deliveryContent = resolveDeliveryContent(order, items);
            if (deliveryContent != null && !deliveryContent.isBlank()) {
                text.append("\n🔐 <b>THÔNG TIN BÀN GIAO</b>\n\n").append(deliveryContent)
                        .append("\n⚠️ <i>Không chia sẻ tin nhắn này cho người khác.</i>");
            } else {
                text.append("\nℹ️ Đơn hàng đã được Admin bàn giao trực tiếp. Liên hệ Admin nếu cần hỗ trợ.");
            }
        } else if ("PAID_MANUAL_PENDING".equals(order.getStatus())) {
            text.append("\n⏳ Admin đang xử lý, bot sẽ gửi thông tin cho bạn ngay khi hoàn tất.");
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
