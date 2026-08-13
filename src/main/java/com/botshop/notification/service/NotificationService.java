package com.botshop.notification.service;

import com.botshop.common.dto.PageResponse;
import com.botshop.notification.entity.AppNotification;
import com.botshop.notification.repository.NotificationRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.Optional;
import com.botshop.notification.dto.AppNotificationDto;

@Service
public class NotificationService {

    private final NotificationRepository notificationRepository;

    public NotificationService(NotificationRepository notificationRepository) {
        this.notificationRepository = notificationRepository;
    }

    public void createNotification(String title, String message, String type, String referenceId) {
        AppNotification notification = new AppNotification();
        notification.setTitle(title);
        notification.setMessage(message);
        notification.setType(type);
        notification.setReferenceId(referenceId);
        notificationRepository.save(notification);
    }

    public PageResponse<AppNotificationDto> getNotifications(boolean unreadOnly, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        Page<AppNotification> result = unreadOnly 
            ? notificationRepository.findByIsReadFalseOrderByCreatedAtDesc(pageable)
            : notificationRepository.findAllByOrderByCreatedAtDesc(pageable);
            
        Page<AppNotificationDto> dtoPage = result.map(AppNotificationDto::fromEntity);
        return PageResponse.of(dtoPage);
    }

    public long getUnreadCount() {
        return notificationRepository.countByIsReadFalse();
    }

    public void markAsRead(Long id) {
        Optional<AppNotification> notifOpt = notificationRepository.findById(id);
        if (notifOpt.isPresent()) {
            AppNotification notif = notifOpt.get();
            notif.setRead(true);
            notificationRepository.save(notif);
        }
    }

    public int markAllAsRead() {
        return notificationRepository.markAllAsRead();
    }
}
