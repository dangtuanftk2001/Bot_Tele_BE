package com.botshop.order.repository.projection;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public interface OrderTimeRecordProjection {
    LocalDateTime getCreatedAt();
    BigDecimal getTotalAmount();
}
