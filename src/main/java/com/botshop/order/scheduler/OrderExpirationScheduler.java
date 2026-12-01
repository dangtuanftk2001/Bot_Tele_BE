package com.botshop.order.scheduler;

import com.botshop.bot.BotMessageSender;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class OrderExpirationScheduler {

    private final OrderRepository orderRepository;
    private final PaymentConfigRepository paymentConfigRepository;
    private final BotMessageSender messageSender;
    private final OrderCancellationService cancellationService;

    @Scheduled(fixedRate = 30000) // Quét mỗi 30 giây
    public void scanAndCancelExpiredOrders() {
        PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
        int timeoutMinutes = (config != null && config.getPaymentTimeoutMinutes() != null && config.getPaymentTimeoutMinutes() > 0)
                ? config.getPaymentTimeoutMinutes()
                : 5;

        LocalDateTime cutoffTime = LocalDateTime.now().minusMinutes(timeoutMinutes);
        List<OrderTable> expiredOrders = orderRepository.findByStatusAndCreatedAtBefore("PENDING", cutoffTime);
        if (expiredOrders.isEmpty()) return;

        List<OrderTable> cancelledOrdersToNotify = new ArrayList<>();

        for (OrderTable order : expiredOrders) {
            // Đơn USDT có bộ hẹn giờ và luồng tự hủy riêng trong UsdtPaymentService (tránh bị hủy sớm theo timeout ngân hàng)
            if ("USDT".equalsIgnoreCase(order.getPaymentMethod())) {
                continue;
            }
            OrderCancellationService.CancelResult res = cancellationService.cancelPendingOrder(order.getOrderCode(), "EXPIRED");
            if (res == OrderCancellationService.CancelResult.CANCELLED) {
                cancelledOrdersToNotify.add(order);
            }
        }

        // Gửi Telegram ngoài Transaction
        for (OrderTable order : cancelledOrdersToNotify) {
            Long chatId = order.getCustomerTelegramId();
            if (chatId == null && order.getCustomer() != null) {
                chatId = order.getCustomer().getTelegramId();
            }
            if (chatId != null) {
                if (order.getTelegramMessageId() != null) {
                    messageSender.deleteMessage(null, chatId, order.getTelegramMessageId());
                }
                messageSender.sendMessageWithMarkup(chatId,
                        "⏰ **ĐƠN HÀNG ĐÃ HẾT HẠN!**\n\n"
                                + "Mã đơn hàng: `" + order.getOrderCode() + "`\n"
                                + "Đơn hàng đã tự động bị hủy do quá thời gian chờ thanh toán (" + timeoutMinutes + " phút).\n"
                                + "Nếu bạn vẫn muốn mua, vui lòng tạo đơn mới nhé!\n\n"
                                + "💡 *Nếu bạn ĐÃ chuyển khoản:*\n"
                                + "• Ghi đúng mã đơn → tiền sẽ tự động cộng vào *Ví Bot* của bạn.\n"
                                + "• Ghi sai/thiếu nội dung → bấm liên hệ Admin bên dưới và gửi kèm ảnh bill để được cộng ví.",
                        messageSender.buildAdminContactKeyboard());
            }
        }
    }
}
