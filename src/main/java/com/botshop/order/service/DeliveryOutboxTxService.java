package com.botshop.order.service;

import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeliveryOutboxTxService {

    public record ClaimedOutbox(Long id, Long orderId, Long customerTelegramId, String credentialContent, String lockToken) {}

    private final DeliveryOutboxRepository outboxRepository;
    private final OrderRepository orderRepository;
    private final NotificationService notificationService;

    @Transactional
    public List<ClaimedOutbox> claimBatch(String lockToken) {
        LocalDateTime now = LocalDateTime.now();
        List<DeliveryOutbox> list = outboxRepository.findClaimableForUpdate(now, PageRequest.of(0, 10));
        List<ClaimedOutbox> claims = new ArrayList<>();
        for (DeliveryOutbox item : list) {
            item.setStatus("PROCESSING");
            item.setLockToken(lockToken);
            item.setLockedUntil(now.plusMinutes(2));
            outboxRepository.save(item);
            claims.add(new ClaimedOutbox(item.getId(), item.getOrderId(), item.getCustomerTelegramId(), item.getCredentialContent(), lockToken));
        }
        return claims;
    }

    @Transactional
    public void completeDelivery(Long outboxId, String lockToken, boolean success, Long telegramMessageId, String error) {
        DeliveryOutbox outbox = outboxRepository.findByIdForUpdate(outboxId).orElse(null);
        if (outbox == null || !"PROCESSING".equals(outbox.getStatus()) || !lockToken.equals(outbox.getLockToken())) {
            return;
        }

        if (success) {
            outbox.setStatus("SENT");
            outbox.setLockToken(null);
            outbox.setLockedUntil(null);
            outbox.setTelegramMessageId(telegramMessageId);
            outboxRepository.save(outbox);

            OrderTable order = orderRepository.findByIdForUpdate(outbox.getOrderId()).orElse(null);
            if (order != null) {
                if ("DELIVERY_PENDING".equals(order.getStatus())) {
                    order.setStatus("COMPLETED");
                } else {
                    outbox.setStatus("SENT_REVIEW_REQUIRED");
                    outboxRepository.save(outbox);
                }
                orderRepository.save(order);
            }
        } else {
            outbox.setRetryCount(outbox.getRetryCount() + 1);
            outbox.setLastError(error);
            outbox.setLockToken(null);
            outbox.setLockedUntil(null);

            if (outbox.getRetryCount() >= 5) {
                outbox.setStatus("FAILED");
                OrderTable order = orderRepository.findByIdForUpdate(outbox.getOrderId()).orElse(null);
                if (order != null) {
                    order.setStatus("DELIVERY_FAILED");
                    orderRepository.save(order);

                    notificationService.createNotification(
                        "Cảnh báo giao hàng thất bại",
                        "Đơn hàng " + order.getOrderCode() + " đã gửi thất bại 5 lần liên tiếp. Vui lòng kiểm tra và xử lý thủ công!",
                        "DELIVERY_FAILED",
                        order.getOrderCode()
                    );
                }
            } else {
                outbox.setStatus("PENDING");
                outbox.setNextAttemptAt(LocalDateTime.now().plusSeconds(10L * outbox.getRetryCount()));
            }
            outboxRepository.save(outbox);
        }
    }

    @Transactional
    public void retryDelivery(Long orderId) {
        // Keep lock ordering consistent with the worker: outbox first, then order.
        DeliveryOutbox outbox = outboxRepository.findByOrderIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy outbox của đơn hàng #" + orderId));
        if (!"FAILED".equals(outbox.getStatus())) {
            throw new IllegalStateException("Chỉ được retry outbox đang ở trạng thái FAILED");
        }

        OrderTable order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng #" + orderId));
        if (!"AUTO".equalsIgnoreCase(order.getDeliveryMode()) || !"DELIVERY_FAILED".equals(order.getStatus())) {
            throw new IllegalStateException("Chỉ được gửi lại đơn AUTO đang ở trạng thái DELIVERY_FAILED");
        }

        outbox.setStatus("PENDING");
        outbox.setRetryCount(0);
        outbox.setLastError(null);
        outbox.setNextAttemptAt(LocalDateTime.now());
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        outboxRepository.save(outbox);

        order.setStatus("DELIVERY_PENDING");
        orderRepository.save(order);
    }

    @Transactional
    public void markManuallyDelivered(Long orderId, String note) {
        // AUTO orders have an outbox, so lock it before the order just like the worker does.
        DeliveryOutbox outbox = outboxRepository.findByOrderIdForUpdate(orderId).orElse(null);
        OrderTable order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng #" + orderId));

        boolean validAutoFailure = "AUTO".equalsIgnoreCase(order.getDeliveryMode())
                && "DELIVERY_FAILED".equals(order.getStatus())
                && outbox != null
                && "FAILED".equals(outbox.getStatus());
        boolean validManualDelivery = "MANUAL".equalsIgnoreCase(order.getDeliveryMode())
                && "PAID_MANUAL_PENDING".equals(order.getStatus())
                && outbox == null;

        if (!validAutoFailure && !validManualDelivery) {
            throw new IllegalStateException("Trạng thái đơn hàng không hợp lệ để đánh dấu đã giao thủ công");
        }

        if (validAutoFailure) {
            outbox.setStatus("MANUALLY_DELIVERED");
            outbox.setLockToken(null);
            outbox.setLockedUntil(null);
            outboxRepository.save(outbox);
        }

        order.setStatus("COMPLETED");
        if (note != null && !note.trim().isEmpty()) {
            order.setAdminNote((order.getAdminNote() != null ? order.getAdminNote() + " | " : "") + note.trim());
        }
        orderRepository.save(order);
    }
}
