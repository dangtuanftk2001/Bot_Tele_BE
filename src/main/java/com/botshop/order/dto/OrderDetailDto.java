package com.botshop.order.dto;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;
import com.botshop.customer.dto.TelegramCustomerDto;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.entity.OrderItem;
import java.util.stream.Collectors;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@Setter
@Builder
public class OrderDetailDto {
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
    private List<OrderItemDto> items;

    public static OrderDetailDto fromEntity(OrderTable entity) {
        if (entity == null) return null;
        
        return OrderDetailDto.builder()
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
                .items(entity.getItems() == null ? null : entity.getItems().stream()
                        .map(item -> OrderItemDto.builder()
                                .id(item.getId())
                                .productId(item.getProduct().getId())
                                .productName(item.getProduct().getName())
                                .unitPrice(item.getUnitPrice())
                                .quantity(item.getQuantity())
                                .subtotal(item.getSubtotal())
                                .build())
                        .collect(Collectors.toList()))
                .build();
    }
}
