package com.botshop.order.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.List;

@Getter
@Setter
@Builder
public class OrderItemDto {
    private Long id;
    private Long productId;
    private String productName;
    private int quantity;
    private BigDecimal unitPrice;
    private BigDecimal subtotal;
    private List<List<String>> deliveredAccounts;
    private List<com.botshop.order.dto.manual.ReservedAccountDto> reservedAccounts;
}
