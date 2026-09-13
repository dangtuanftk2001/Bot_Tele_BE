package com.botshop.payment.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderService;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.math.BigDecimal;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentEventResolutionService {

    private final PaymentWebhookEventRepository eventRepository;
    private final WalletService walletService;
    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final BotMessageSender messageSender;

    private void validateResolvable(PaymentWebhookEvent event) {
        if (!"REVIEW_REQUIRED".equals(event.getStatus()) && !"UNMATCHED".equals(event.getStatus())) {
            throw new IllegalStateException("Sự kiện này đã được xử lý trước đó với trạng thái: " + event.getStatus());
        }
    }

    @Transactional
    public PaymentWebhookEvent creditWallet(Long eventId, Long telegramId, String note, String adminUsername) {
        PaymentWebhookEvent event = eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy sự kiện thanh toán với ID: " + eventId));

        validateResolvable(event);

        event.setStatus("RESOLVING");
        WalletTransaction creditTx = walletService.deposit(telegramId, event.getAmount(), "PAYMENT_EVENT_" + event.getId(), "PAYMENT_EVENT_CREDIT_" + event.getId());

        event.setStatus("RESOLVED_CREDITED");
        event.setResolvedBy(adminUsername != null ? adminUsername : "ADMIN");
        event.setResolvedAt(LocalDateTime.now());
        event.setResolutionNote(note);

        PaymentWebhookEvent saved = eventRepository.save(event);
        sendCreditedTelegramNotification(telegramId, event.getAmount(), creditTx);
        return saved;
    }

    private void sendCreditedTelegramNotification(Long telegramId, BigDecimal amount, WalletTransaction creditTx) {
        if (telegramId == null || messageSender == null) {
            return;
        }
        try {
            BigDecimal currentBalance = (creditTx != null && creditTx.getBalanceAfter() != null)
                    ? creditTx.getBalanceAfter()
                    : walletService.getBalance(telegramId);

            String message = String.format(
                    "💰 *TIỀN CHUYỂN KHOẢN ĐÃ ĐƯỢC CỘNG VÀO VÍ BOT!*\n\n"
                            + "• *Số tiền:* +%,d đ\n"
                            + "• *Nguồn:* Giao dịch chuyển khoản đã được Admin đối soát\n"
                            + "💵 *Số dư ví hiện tại:* %,d đ\n\n"
                            + "_Bạn có thể dùng số dư ví để đặt lại đơn hàng bất kỳ lúc nào!_",
                    amount.longValue(),
                    currentBalance.longValue());
            messageSender.sendMessageToUser(telegramId, message);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo cộng ví đối soát cho customer {}: {}", telegramId, ex.getMessage());
        }
    }

    @Transactional
    public PaymentWebhookEvent linkOrder(Long eventId, String orderCode, String note, String adminUsername) {
        PaymentWebhookEvent event = eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy sự kiện thanh toán với ID: " + eventId));

        validateResolvable(event);

        OrderTable order = orderRepository.findByOrderCodeForUpdate(orderCode)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng với mã: " + orderCode));

        if (!"PENDING".equals(order.getStatus())) {
            throw new IllegalStateException("Chỉ được ghép giao dịch vào đơn hàng đang chờ thanh toán (PENDING)");
        }

        if (event.getAmount().compareTo(order.getTotalAmount()) < 0) {
            throw new IllegalArgumentException("Số tiền giao dịch (" + event.getAmount() + "đ) không đủ để thanh toán đơn hàng (" + order.getTotalAmount() + "đ)");
        }

        BigDecimal surplus = event.getAmount().subtract(order.getTotalAmount());
        if (surplus.signum() > 0 && order.getCustomerTelegramId() == null) {
            throw new IllegalStateException("Không thể tự động hoàn tiền dư vì đơn hàng không có Telegram ID của khách");
        }

        event.setStatus("RESOLVING");
        OrderService.ConfirmPaymentResult result = orderService.confirmPayment(orderCode);

        if (result == OrderService.ConfirmPaymentResult.ALREADY_PROCESSED) {
            throw new IllegalStateException("Đơn hàng đã được xử lý bởi một giao dịch khác");
        }

        event.setReferenceCode(orderCode);
        if (result == OrderService.ConfirmPaymentResult.REVIEW_REQUIRED) {
            // The payment was consumed by the order, but delivery needs intervention. Never
            // credit the full event again because that would create a double liability.
            event.setStatus("PAYMENT_APPLIED_REVIEW_REQUIRED");
            event.setErrorCode("ORDER_DELIVERY_REVIEW_REQUIRED");
            event.setResolutionNote(note != null ? note : "Thanh toán đã áp dụng; cần kiểm tra giao hàng");
            return eventRepository.save(event);
        }

        if (surplus.signum() > 0) {
            walletService.deposit(order.getCustomerTelegramId(), surplus,
                    "PAYMENT_EVENT_" + event.getId() + "_SURPLUS",
                    "PAYMENT_EVENT_" + event.getId() + "_SURPLUS");
        }

        event.setStatus("RESOLVED_LINKED_ORDER");
        event.setErrorCode(null);
        event.setResolvedBy(adminUsername != null ? adminUsername : "ADMIN");
        event.setResolvedAt(LocalDateTime.now());
        event.setResolutionNote(note != null ? (note + " -> " + result.name()) : result.name());

        return eventRepository.save(event);
    }
}
