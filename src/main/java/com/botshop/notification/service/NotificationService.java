package com.botshop.notification.service;

import com.botshop.common.dto.PageResponse;
import com.botshop.notification.dto.AppNotificationDto;
import com.botshop.notification.entity.AppNotification;
import com.botshop.notification.entity.UserNotificationRead;
import com.botshop.notification.repository.NotificationRepository;
import com.botshop.notification.repository.UserNotificationReadRepository;
import com.botshop.security.SecurityUtil;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final UserNotificationReadRepository userNotificationReadRepository;
    private final UserRepository userRepository;
    private final NotificationSseService notificationSseService;

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public AppNotificationDto createNotificationInNewTransaction(String title, String message, String type, String referenceId) {
        AppNotification notification = new AppNotification();
        notification.setTitle(title);
        notification.setMessage(message);
        notification.setType(type);
        notification.setReferenceId(referenceId);
        notification = notificationRepository.saveAndFlush(notification);

        AppNotificationDto dto = AppNotificationDto.fromEntity(notification);
        dto.setRead(false);
        return dto;
    }

    @Transactional
    public void createNotification(String title, String message, String type, String referenceId) {
        AppNotification notification = new AppNotification();
        notification.setTitle(title);
        notification.setMessage(message);
        notification.setType(type);
        notification.setReferenceId(referenceId);
        notification = notificationRepository.save(notification);

        AppNotificationDto dto = AppNotificationDto.fromEntity(notification);
        dto.setRead(false);

        // Bắn SSE real-time xuống toàn bộ Admin online
        notificationSseService.broadcast(dto);
        log.info("Broadcasted notification [{}] to online admins via SSE", notification.getId());
    }

    @Transactional(readOnly = true)
    public PageResponse<AppNotificationDto> getNotifications(boolean unreadOnly, int page, int size) {
        Long userId = SecurityUtil.getCurrentUserId();
        Pageable pageable = PageRequest.of(page, size);

        if (userId == null) {
            Page<AppNotification> result = notificationRepository.findAllByOrderByCreatedAtDesc(pageable);
            return PageResponse.of(result.map(AppNotificationDto::fromEntity));
        }

        Set<Long> readIds = userNotificationReadRepository.findReadNotificationIdsByUserId(userId);

        Page<AppNotification> result = unreadOnly
                ? notificationRepository.findUnreadByUserId(userId, pageable)
                : notificationRepository.findAllByOrderByCreatedAtDesc(pageable);

        Page<AppNotificationDto> dtoPage = result.map(n -> {
            AppNotificationDto dto = AppNotificationDto.fromEntity(n);
            dto.setRead(readIds.contains(n.getId()));
            return dto;
        });

        return PageResponse.of(dtoPage);
    }

    @Transactional(readOnly = true)
    public long getUnreadCount() {
        Long userId = SecurityUtil.getCurrentUserId();
        if (userId == null) {
            return 0;
        }
        long totalCount = notificationRepository.count();
        long readCount = userNotificationReadRepository.countByUserId(userId);
        return Math.max(0, totalCount - readCount);
    }

    @Transactional
    public void markAsRead(Long id) {
        Long userId = SecurityUtil.getCurrentUserId();
        if (userId == null || id == null) {
            return;
        }

        if (!userNotificationReadRepository.existsByUserIdAndNotificationId(userId, id)) {
            User user = userRepository.findById(userId).orElse(null);
            AppNotification notif = notificationRepository.findById(id).orElse(null);
            if (user != null && notif != null) {
                UserNotificationRead readRecord = UserNotificationRead.builder()
                        .user(user)
                        .notification(notif)
                        .build();
                userNotificationReadRepository.save(readRecord);
            }
        }
    }

    @Transactional
    public int markAllAsRead() {
        Long userId = SecurityUtil.getCurrentUserId();
        if (userId == null) {
            return 0;
        }

        User user = userRepository.findById(userId).orElse(null);
        if (user == null) {
            return 0;
        }

        Set<Long> readIds = userNotificationReadRepository.findReadNotificationIdsByUserId(userId);
        List<AppNotification> allNotifs = notificationRepository.findAll();

        List<UserNotificationRead> newReads = allNotifs.stream()
                .filter(n -> !readIds.contains(n.getId()))
                .map(n -> UserNotificationRead.builder().user(user).notification(n).build())
                .toList();

        if (!newReads.isEmpty()) {
            userNotificationReadRepository.saveAll(newReads);
        }

        return newReads.size();
    }
}
