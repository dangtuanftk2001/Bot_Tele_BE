package com.botshop.order.repository.projection;

import java.math.BigDecimal;

public interface PaymentMethodProjection {
    String getPaymentMethod();
    Long getOrderCount();
    BigDecimal getRevenue();
}
