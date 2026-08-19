-- Migration V3: Chống Race Condition - Đảm bảo duy nhất 1 cấu hình mặc định ở tầng Database
ALTER TABLE `payment_config`
ADD COLUMN `default_guard` TINYINT
GENERATED ALWAYS AS (
    CASE WHEN `is_default` = TRUE THEN 1 ELSE NULL END
) STORED,
ADD UNIQUE KEY `uk_payment_config_single_default` (`default_guard`);
