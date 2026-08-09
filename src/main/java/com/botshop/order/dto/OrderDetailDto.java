package com.botshop.order.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;
import com.botshop.customer.entity.TelegramCustomer;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@Setter
@Builder
public class OrderDetailDto {
    private Long id;
    private String orderCode;
    private TelegramCustomer customer;
    private BigDecimal totalAmount;
    private String status;
    private String deliveryMode;
    private String paymentMethod;
    private String adminNote;
    private LocalDateTime createdAt;
    private List<OrderItemDto> items;
}
