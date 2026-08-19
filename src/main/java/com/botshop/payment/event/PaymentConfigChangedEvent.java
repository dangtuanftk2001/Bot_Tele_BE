package com.botshop.payment.event;

import java.util.List;

public record PaymentConfigChangedEvent(
        String actor,
        Long configId,
        List<String> changedFields
) {}
