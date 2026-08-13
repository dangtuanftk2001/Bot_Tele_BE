package com.botshop.notification.dto;

import lombok.Builder;
import lombok.Data;
import com.botshop.notification.entity.AppNotification;
import java.time.LocalDateTime;

@Data
@Builder
public class AppNotificationDto {
    private Long id;
    private String title;
    private String message;
    private String type;
    private String referenceId;
    private boolean isRead;
    private LocalDateTime createdAt;

    public static AppNotificationDto fromEntity(AppNotification entity) {
        if (entity == null) return null;
        return AppNotificationDto.builder()
                .id(entity.getId())
                .title(entity.getTitle())
                .message(entity.getMessage())
                .type(entity.getType())
                .referenceId(entity.getReferenceId())
                .isRead(entity.isRead())
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
