package com.botshop.order.repository.projection;

import java.math.BigDecimal;

public interface TimelineBucketProjection {
    String getBucketKey();
    BigDecimal getRevenue();
    BigDecimal getCost();
    Long getOrderCount();
}
