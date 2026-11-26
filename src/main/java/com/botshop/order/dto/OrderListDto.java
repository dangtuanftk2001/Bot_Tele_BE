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
    private BigDecimal discountAmount;
    private String voucherCode;
    private String status;
    private String deliveryMode;
    private String orderType;
    private BigDecimal supplierCostTotal;
    private String externalOrderRef;
    private String paymentMethod;
    private String adminNote;
    private LocalDateTime createdAt;
    
    public static OrderListDto fromEntity(OrderTable entity) {
        if (entity == null) return null;
        TelegramCustomerDto customerDto = null;
        if (entity.getCustomer() != null) {
            customerDto = TelegramCustomerDto.fromEntity(entity.getCustomer());
        } else if (entity.getCustomerTelegramId() != null || entity.getCustomerUsername() != null || entity.getCustomerFullName() != null) {
            customerDto = TelegramCustomerDto.builder()
                    .telegramId(entity.getCustomerTelegramId())
                    .username(entity.getCustomerUsername())
                    .firstName(entity.getCustomerFullName())
                    .isDeleted(true)
                    .build();
        }

        return OrderListDto.builder()
                .id(entity.getId())
                .orderCode(entity.getOrderCode())
                .customer(customerDto)
                .subtotalAmount(entity.getSubtotalAmount())
                .feeAmount(entity.getFeeAmount())
                .totalAmount(entity.getTotalAmount())
                .discountAmount(entity.getDiscountAmount())
                .voucherCode(entity.getVoucherCode())
                .status(entity.getStatus())
                .deliveryMode(entity.getDeliveryMode())
                .orderType(entity.getOrderType())
                .supplierCostTotal(entity.getSupplierCostTotal())
                .externalOrderRef(entity.getExternalOrderRef())
                .paymentMethod(entity.getPaymentMethod())
                .adminNote(entity.getAdminNote())
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
