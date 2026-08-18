package com.botshop.order.dto.manual;

import java.util.List;

public record AvailableAccountPageDto(
    List<AvailableAccountDto> accounts,
    long availableCount,
    int page,
    int size,
    int totalPages
) {}
