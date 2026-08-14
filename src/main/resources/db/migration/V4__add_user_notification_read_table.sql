CREATE TABLE `user_notification_read` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `user_id` BIGINT NOT NULL,
    `notification_id` BIGINT NOT NULL,
    `read_at` TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY `uk_user_notification` (`user_id`, `notification_id`),
    FOREIGN KEY (`user_id`) REFERENCES `user`(`id`) ON DELETE CASCADE,
    FOREIGN KEY (`notification_id`) REFERENCES `app_notifications`(`id`) ON DELETE CASCADE
);
