package com.botshop.order.dto.manual;

import jakarta.validation.constraints.NotNull;

public record ReserveAccountRequest(
    @NotNull(message = "accountId không được để trống")
    Long accountId
) {}
