package com.botshop.order.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import com.botshop.order.entity.OrderTable;
import com.botshop.customer.dto.TelegramCustomerDto;

@Getter
@Setter
@Builder
public class OrderListDto {
    private Long id;
    private String orderCode;
    private TelegramCustomerDto customer;
    private BigDecimal subtotalAmount;
    private BigDecimal feeAmount;
    private BigDecimal totalAmount;
    private String status;
    private String deliveryMode;
    private String paymentMethod;
    private String adminNote;
    private LocalDateTime createdAt;
    
    public static OrderListDto fromEntity(OrderTable entity) {
        if (entity == null) return null;
        return OrderListDto.builder()
                .id(entity.getId())
                .orderCode(entity.getOrderCode())
                .customer(TelegramCustomerDto.fromEntity(entity.getCustomer()))
                .subtotalAmount(entity.getSubtotalAmount())
                .feeAmount(entity.getFeeAmount())
                .totalAmount(entity.getTotalAmount())
                .status(entity.getStatus())
                .deliveryMode(entity.getDeliveryMode())
                .paymentMethod(entity.getPaymentMethod())
                .adminNote(entity.getAdminNote())
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
