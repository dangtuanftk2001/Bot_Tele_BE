package com.botshop.order.service;

import com.botshop.account.repository.AccountRepository;
import com.botshop.account.service.AccountReservationService;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.enums.DeliveryUncertainReason;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Bảo vệ hai bất biến chống thất thoát tiền:
 * - Bản ghi bị nhặt lại do lease hết hạn phải bị coi là "không rõ khách đã nhận credential chưa".
 * - Mất lease thì tuyệt đối không được gửi tiếp (khách nhận credential hai lần).
 */
@ExtendWith(MockitoExtension.class)
class DeliveryOutboxTxServiceClaimTest {

    @Mock private DeliveryOutboxRepository outboxRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private AccountRepository accountRepository;
    @Mock private AccountReservationService accountReservationService;
    @Mock private NotificationService notificationService;

    private DeliveryOutboxTxService service;

    @BeforeEach
    void setUp() {
        service = new DeliveryOutboxTxService(outboxRepository, orderRepository, orderItemRepository,
                accountRepository, accountReservationService, notificationService, new DeliveryContentBuilder());
    }

    private DeliveryOutbox outbox(String status) {
        return DeliveryOutbox.builder()
                .id(10L).orderId(1L).customerTelegramId(777L).credentialContent("user|pass")
                .status(status).build();
    }

    @Test
    @DisplayName("Nhặt lại bản ghi PROCESSING (lease hết hạn): bật deliveryUncertain kèm lý do")
    void claimBatch_whenReclaimingStaleProcessing_shouldMarkUncertain() {
        DeliveryOutbox stale = outbox("PROCESSING");
        stale.setLockToken("worker-cu");
        when(outboxRepository.findClaimableForUpdate(any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(List.of(stale));

        List<DeliveryOutboxTxService.ClaimedOutbox> claims = service.claimBatch("worker-moi");

        assertEquals(1, claims.size());
        assertTrue(stale.getDeliveryUncertain());
        assertEquals(DeliveryUncertainReason.LOCK_EXPIRED_WHILE_PROCESSING, stale.getDeliveryUncertainReason());
        assertNotNull(stale.getDeliveryUncertainAt());
        assertEquals("worker-moi", stale.getLockToken());
        assertEquals("PROCESSING", stale.getStatus());
    }

    @Test
    @DisplayName("Nhặt bản ghi PENDING bình thường: KHÔNG bật uncertain oan")
    void claimBatch_whenClaimingPending_shouldNotMarkUncertain() {
        DeliveryOutbox pending = outbox("PENDING");
        when(outboxRepository.findClaimableForUpdate(any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(List.of(pending));

        service.claimBatch("worker-moi");

        assertFalse(pending.getDeliveryUncertain());
        assertNull(pending.getDeliveryUncertainReason());
        assertNull(pending.getDeliveryUncertainAt());
    }

    @Test
    @DisplayName("Lease được cấp dài hơn nhiều lần socket timeout của một message")
    void claimBatch_leaseShouldOutlastOneMessageTimeout() {
        DeliveryOutbox pending = outbox("PENDING");
        when(outboxRepository.findClaimableForUpdate(any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(List.of(pending));

        LocalDateTime before = LocalDateTime.now();
        service.claimBatch("worker");

        long leaseSeconds = java.time.Duration.between(before, pending.getLockedUntil()).getSeconds();
        assertTrue(leaseSeconds > 4 * 60,
                "Lease phải đủ dài để một message timeout 60s không làm worker khác cướp bản ghi");
    }

    @Test
    @DisplayName("renewLease: token khớp thì đẩy lockedUntil ra xa")
    void renewLease_whenTokenMatches_shouldExtend() {
        DeliveryOutbox owned = outbox("PROCESSING");
        owned.setLockToken("worker-a");
        owned.setLockedUntil(LocalDateTime.now().plusSeconds(5));
        when(outboxRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(owned));

        assertTrue(service.renewLease(10L, "worker-a"));
        assertTrue(owned.getLockedUntil().isAfter(LocalDateTime.now().plusMinutes(4)));
    }

    @Test
    @DisplayName("renewLease: bản ghi đã bị worker khác cướp thì trả false để caller dừng gửi")
    void renewLease_whenTokenStolen_shouldReturnFalse() {
        DeliveryOutbox stolen = outbox("PROCESSING");
        stolen.setLockToken("worker-b");
        when(outboxRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(stolen));

        assertFalse(service.renewLease(10L, "worker-a"));
    }

    @Test
    @DisplayName("renewLease: bản ghi đã rời PROCESSING thì trả false")
    void renewLease_whenNoLongerProcessing_shouldReturnFalse() {
        DeliveryOutbox sent = outbox("SENT");
        sent.setLockToken("worker-a");
        when(outboxRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(sent));

        assertFalse(service.renewLease(10L, "worker-a"));
    }

    @Test
    @DisplayName("completeDelivery uncertain: ghi lý do SEND_TIMEOUT_OR_5XX, không đè lý do nặng hơn")
    void completeDelivery_uncertain_shouldRecordReasonWithoutOverwriting() {
        DeliveryOutbox fresh = outbox("PROCESSING");
        fresh.setLockToken("worker-a");
        fresh.setRetryCount(0);
        when(outboxRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(fresh));

        service.completeDelivery(10L, "worker-a", false, null, "timeout", true);

        assertTrue(fresh.getDeliveryUncertain());
        assertEquals(DeliveryUncertainReason.SEND_TIMEOUT_OR_5XX, fresh.getDeliveryUncertainReason());

        // Bản ghi đã mang lý do nặng hơn (tiến trình chết) thì lần timeout sau không được ghi đè
        DeliveryOutbox crashed = outbox("PROCESSING");
        crashed.setLockToken("worker-a");
        crashed.setRetryCount(0);
        crashed.setDeliveryUncertain(true);
        crashed.setDeliveryUncertainReason(DeliveryUncertainReason.LOCK_EXPIRED_WHILE_PROCESSING);
        when(outboxRepository.findByIdForUpdate(11L)).thenReturn(Optional.of(crashed));

        service.completeDelivery(11L, "worker-a", false, null, "timeout", true);

        assertEquals(DeliveryUncertainReason.LOCK_EXPIRED_WHILE_PROCESSING, crashed.getDeliveryUncertainReason());
    }

    @Test
    @DisplayName("completeDelivery thất bại: áp dụng exponential backoff 10s -> 20s -> 40s -> 80s (tối đa 300s)")
    void completeDelivery_failure_shouldUseExponentialBackoff() {
        assertEquals(10L, DeliveryOutboxTxService.calculateRetryDelaySeconds(1));
        assertEquals(20L, DeliveryOutboxTxService.calculateRetryDelaySeconds(2));
        assertEquals(40L, DeliveryOutboxTxService.calculateRetryDelaySeconds(3));
        assertEquals(80L, DeliveryOutboxTxService.calculateRetryDelaySeconds(4));
        assertEquals(160L, DeliveryOutboxTxService.calculateRetryDelaySeconds(5));
        assertEquals(300L, DeliveryOutboxTxService.calculateRetryDelaySeconds(6));
        assertEquals(300L, DeliveryOutboxTxService.calculateRetryDelaySeconds(50));

        DeliveryOutbox retrying = outbox("PROCESSING");
        retrying.setLockToken("worker-a");
        retrying.setRetryCount(2); // lần lỗi thứ 3 -> delay 40s
        when(outboxRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(retrying));

        LocalDateTime before = LocalDateTime.now();
        service.completeDelivery(10L, "worker-a", false, null, "502 Bad Gateway", false);

        assertEquals("PENDING", retrying.getStatus());
        assertEquals(3, retrying.getRetryCount());
        long delaySeconds = java.time.Duration.between(before, retrying.getNextAttemptAt()).getSeconds();
        assertTrue(delaySeconds >= 39 && delaySeconds <= 42,
                "Expected ~40s backoff on 3rd retry, got " + delaySeconds + "s");
    }
}
