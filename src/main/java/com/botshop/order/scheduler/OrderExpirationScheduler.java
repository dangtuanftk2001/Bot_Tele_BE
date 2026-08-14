package com.botshop.order.scheduler;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotShopTelegramBot;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Component
public class OrderExpirationScheduler {

    private final OrderRepository orderRepository;
    private final PaymentConfigRepository paymentConfigRepository;
    private final BotMessageSender messageSender;
    private final BotShopTelegramBot bot;

    public OrderExpirationScheduler(OrderRepository orderRepository,
                                    PaymentConfigRepository paymentConfigRepository,
                                    BotMessageSender messageSender,
                                    @Lazy BotShopTelegramBot bot) {
        this.orderRepository = orderRepository;
        this.paymentConfigRepository = paymentConfigRepository;
        this.messageSender = messageSender;
        this.bot = bot;
    }

    @Scheduled(fixedRate = 30000) // Quét mỗi 30 giây
    @Transactional
    public void scanAndCancelExpiredOrders() {
        PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
        int timeoutMinutes = (config != null && config.getPaymentTimeoutMinutes() != null && config.getPaymentTimeoutMinutes() > 0)
                ? config.getPaymentTimeoutMinutes()
                : 5;

        // Sử dụng giờ UTC đồng bộ với serverTimezone=UTC của MySQL/TiDB
        LocalDateTime cutoffTime = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(timeoutMinutes);
        List<OrderTable> expiredOrders = orderRepository.findByStatusAndCreatedAtBefore("PENDING", cutoffTime);

        for (OrderTable order : expiredOrders) {
            order.setStatus("CANCELLED");
            orderRepository.save(order);

            // Xóa tin nhắn ảnh QR trên Telegram và thông báo hết hạn
            if (order.getCustomer() != null && order.getCustomer().getTelegramId() != null) {
                long chatId = order.getCustomer().getTelegramId();
                if (order.getTelegramMessageId() != null) {
                    messageSender.deleteMessage(bot, chatId, order.getTelegramMessageId());
                }
                messageSender.sendMessageToUser(bot, chatId,
                        "⏰ **ĐƠN HÀNG ĐÃ HẾT HẠN!**\n\n"
                                + "Mã đơn hàng: `" + order.getOrderCode() + "`\n"
                                + "Đơn hàng đã tự động bị hủy do quá thời gian chờ thanh toán (" + timeoutMinutes + " phút).\n"
                                + "Nếu bạn vẫn muốn mua, vui lòng tạo đơn mới nhé!");
            }
        }
    }
}
