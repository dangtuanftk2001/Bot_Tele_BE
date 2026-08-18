package com.botshop.order.dto.manual;

import java.util.List;

public record ReservedAccountDto(
    Long accountId,
    Long orderItemId,
    List<String> fieldNames,
    List<String> accountData,
    String status
) {}
