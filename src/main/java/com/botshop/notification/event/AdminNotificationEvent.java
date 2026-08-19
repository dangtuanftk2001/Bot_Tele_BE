package com.botshop.notification.event;

public record AdminNotificationEvent(
        String title,
        String message,
        String type,
        String referenceId
) {}
