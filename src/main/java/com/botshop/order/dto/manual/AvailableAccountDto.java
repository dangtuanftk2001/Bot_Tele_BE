package com.botshop.order.dto.manual;

import java.util.List;

public record AvailableAccountDto(
    Long id,
    List<String> fieldNames,
    List<String> maskedValues
) {}
