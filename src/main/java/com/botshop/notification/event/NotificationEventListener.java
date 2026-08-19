package com.botshop.notification.event;

import com.botshop.notification.dto.AppNotificationDto;
import com.botshop.notification.service.NotificationService;
import com.botshop.notification.service.NotificationSseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

    private final NotificationService notificationService;
    private final NotificationSseService notificationSseService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleAdminNotification(AdminNotificationEvent event) {
        try {
            // 1. Lưu DB trong Transaction REQUIRES_NEW và commit trước
            AppNotificationDto dto = notificationService.createNotificationInNewTransaction(
                    event.title(),
                    event.message(),
                    event.type(),
                    event.referenceId()
            );

            // 2. Chỉ broadcast SSE sau khi bản ghi đã tồn tại chắc chắn trong DB
            notificationSseService.broadcast(dto);
        } catch (Exception ex) {
            log.error("Lỗi khi tạo và broadcast notification sau commit: {}", ex.getMessage(), ex);
        }
    }
}
