package com.botshop.order.dto.manual;

import com.botshop.order.enums.DeliverySource;
import jakarta.validation.constraints.NotNull;

public record CompleteManualDeliveryRequest(
    @NotNull(message = "Nguồn giao không được để trống")
    DeliverySource source,
    String content,
    boolean releaseExistingReservations,
    // null = mặc định true: bot tự gửi nội dung bàn giao cho khách qua Telegram
    Boolean notifyCustomer
) {
    public boolean shouldNotifyCustomer() {
        return notifyCustomer == null || notifyCustomer;
    }
}
