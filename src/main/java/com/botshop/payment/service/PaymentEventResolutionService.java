package com.botshop.payment.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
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
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentEventResolutionService {

    // Chỉ các trạng thái mà tiền CHƯA được áp vào đâu mới cho xử lý thủ công.
    // PAYMENT_APPLIED_REVIEW_REQUIRED (tiền đã vào đơn) phải xử lý ở tab Đơn hàng, không được cộng ví lần nữa.
    private static final Set<String> RESOLVABLE_STATUSES = Set.of("REVIEW_REQUIRED", "UNMATCHED");
    private static final String SURPLUS_REVIEW_STATUS = "SURPLUS_REVIEW_REQUIRED";

    private final PaymentWebhookEventRepository eventRepository;
    private final WalletService walletService;
    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final BotMessageSender messageSender;
    private final TelegramCustomerRepository customerRepository;
    private final StepUpAuthService stepUpAuthService;

    private void validateResolvable(PaymentWebhookEvent event, boolean allowSurplusOnly) {
        String status = event.getStatus();
        if (RESOLVABLE_STATUSES.contains(status)) {
            return;
        }
        if (allowSurplusOnly && SURPLUS_REVIEW_STATUS.equals(status)) {
            return;
        }
        throw new BusinessException("Sự kiện này không thể xử lý thủ công ở trạng thái: " + status);
    }

    @Transactional
    public PaymentWebhookEvent creditWallet(Long eventId, Long telegramId, String note, String adminUsername) {
        PaymentWebhookEvent event = eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy sự kiện thanh toán với ID: " + eventId));

        validateResolvable(event, true);

        // Validate tại đây, không sửa WalletService.getOrCreateWalletLocked (dùng chung với checkout)
        TelegramCustomer customer = customerRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khách hàng với Telegram ID " + telegramId
                        + ". Khách cần bấm /start với Bot trước."));

        BigDecimal creditAmount = event.getAmount();
        if (SURPLUS_REVIEW_STATUS.equals(event.getStatus())) {
            // Phần tổng đơn đã được áp vào đơn khi webhook xử lý, chỉ được cộng phần thừa
            OrderTable order = orderRepository.findByOrderCodeForUpdate(event.getReferenceCode())
                    .orElseThrow(() -> new BusinessException("Không tìm thấy đơn gốc của giao dịch thừa tiền"));
            creditAmount = event.getAmount().subtract(order.getTotalAmount());
            if (creditAmount.signum() <= 0) {
                throw new BusinessException("Giao dịch không có phần tiền thừa để cộng ví");
            }
        }

        event.setStatus("RESOLVING");
        WalletTransaction creditTx = walletService.deposit(telegramId, creditAmount,
                "PAYMENT_EVENT_" + event.getId(), "PAYMENT_EVENT_CREDIT_" + event.getId());

        event.setStatus("RESOLVED_CREDITED");
        event.setResolvedBy(adminUsername != null ? adminUsername : "ADMIN");
        event.setResolvedAt(LocalDateTime.now());
        event.setResolutionNote(note);

        PaymentWebhookEvent saved = eventRepository.save(event);

        String customerDisplay = customer.getUsername() != null ? "@" + customer.getUsername() : "khách";
        stepUpAuthService.audit(adminUsername, "PAYMENT_EVENT_CREDIT_WALLET", String.valueOf(event.getId()),
                String.format("Cộng %,dđ vào %s (telegramId %d). Ghi chú: %s",
                        creditAmount.longValue(), customerDisplay, telegramId, note));
        sendCreditedTelegramNotification(telegramId, creditAmount, creditTx);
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
                .orElseThrow(() -> new BusinessException("Không tìm thấy sự kiện thanh toán với ID: " + eventId));

        validateResolvable(event, false);

        OrderTable order = orderRepository.findByOrderCodeForUpdate(orderCode)
                .orElseThrow(() -> new BusinessException("Không tìm thấy đơn hàng với mã: " + orderCode));

        if (!"PENDING".equals(order.getStatus())) {
            throw new BusinessException("Chỉ được ghép giao dịch vào đơn hàng đang chờ thanh toán (PENDING)");
        }

        if (event.getAmount().compareTo(order.getTotalAmount()) < 0) {
            throw new BusinessException("Số tiền giao dịch (" + event.getAmount() + "đ) không đủ để thanh toán đơn hàng (" + order.getTotalAmount() + "đ)");
        }

        BigDecimal surplus = event.getAmount().subtract(order.getTotalAmount());
        Long customerTelegramId = order.getCustomerTelegramId() != null
                ? order.getCustomerTelegramId()
                : (order.getCustomer() != null ? order.getCustomer().getTelegramId() : null);
        if (surplus.signum() > 0 && customerTelegramId == null) {
            throw new BusinessException("Không thể tự động hoàn tiền dư vì đơn hàng không có Telegram ID của khách");
        }

        event.setStatus("RESOLVING");
        OrderService.ConfirmPaymentResult result = orderService.confirmPayment(orderCode);

        if (result == OrderService.ConfirmPaymentResult.ALREADY_PROCESSED) {
            throw new BusinessException("Đơn hàng đã được xử lý bởi một giao dịch khác");
        }

        // Cộng tiền thừa TRƯỚC khi rẽ nhánh review: event REVIEW bị khóa (không resolvable) và hoàn đơn chỉ
        // hoàn totalAmount, nên nếu bỏ qua ở đây phần thừa của khách mất hẳn.
        if (surplus.signum() > 0) {
            walletService.deposit(customerTelegramId, surplus,
                    "PAYMENT_EVENT_" + event.getId() + "_SURPLUS",
                    "PAYMENT_EVENT_" + event.getId() + "_SURPLUS");
        }

        event.setReferenceCode(orderCode);
        if (result == OrderService.ConfirmPaymentResult.REVIEW_REQUIRED) {
            // The payment was consumed by the order, but delivery needs intervention. Never
            // credit the full event again because that would create a double liability.
            event.setStatus("PAYMENT_APPLIED_REVIEW_REQUIRED");
            event.setErrorCode("ORDER_DELIVERY_REVIEW_REQUIRED");
            String reviewNote = note != null ? note : "Thanh toán đã áp dụng; cần kiểm tra giao hàng";
            if (surplus.signum() > 0) {
                reviewNote += String.format(" | Đã cộng %,dđ tiền thừa vào ví khách", surplus.longValue());
            }
            event.setResolutionNote(reviewNote);
            stepUpAuthService.audit(adminUsername, "PAYMENT_EVENT_LINK_ORDER", String.valueOf(event.getId()),
                    "Ghép " + event.getAmount().toPlainString() + "đ vào đơn " + orderCode + " -> " + result.name());
            return eventRepository.save(event);
        }

        event.setStatus("RESOLVED_LINKED_ORDER");
        event.setErrorCode(null);
        event.setResolvedBy(adminUsername != null ? adminUsername : "ADMIN");
        event.setResolvedAt(LocalDateTime.now());
        event.setResolutionNote(note != null ? (note + " -> " + result.name()) : result.name());

        stepUpAuthService.audit(adminUsername, "PAYMENT_EVENT_LINK_ORDER", String.valueOf(event.getId()),
                "Ghép " + event.getAmount().toPlainString() + "đ vào đơn " + orderCode + " -> " + result.name());
        return eventRepository.save(event);
    }
}
