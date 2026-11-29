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
    private BigDecimal discountAmount;
    private String voucherCode;
    private String status;
    private String deliveryMode;
    private String orderType;
    private String buffOrdersText;
    private Integer buffTotalBillions;
    private String inviteEmails;
    private String renewTargetOrderRef;
    private Integer renewMonths;
    private BigDecimal expectedSupplierCost;
    private BigDecimal supplierCostTotal;
    private BigDecimal costTotal;
    private String externalOrderRef;
    private String paymentMethod;
    private String adminNote;
    private com.botshop.order.enums.DeliverySource deliverySource;
    private String manualDeliveryContent;
    private String manuallyDeliveredBy;
    private LocalDateTime manuallyDeliveredAt;
    private String deliveryOutboxStatus;
    private String deliveryOutboxError;

    // Lần gửi trước không rõ kết quả: khách CÓ THỂ đang giữ credential. Admin phải thấy trước khi hoàn tiền.
    private Boolean deliveryUncertain;
    private LocalDateTime deliveryUncertainAt;
    private String deliveryUncertainReason;
    private LocalDateTime createdAt;
    private List<OrderItemDto> items;

    public static OrderDetailDto fromEntity(OrderTable entity) {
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
        
        return OrderDetailDto.builder()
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
                .buffOrdersText(entity.getBuffOrdersText())
                .buffTotalBillions(entity.getBuffTotalBillions())
                .inviteEmails(entity.getInviteEmails())
                .renewTargetOrderRef(entity.getRenewTargetOrderRef())
                .renewMonths(entity.getRenewMonths())
                .expectedSupplierCost(entity.getExpectedSupplierCost())
                .supplierCostTotal(entity.getSupplierCostTotal())
                .costTotal(entity.getCostTotal())
                .externalOrderRef(entity.getExternalOrderRef())
                .paymentMethod(entity.getPaymentMethod())
                .deliverySource(entity.getDeliverySource())
                .manualDeliveryContent(entity.getManualDeliveryContent())
                .manuallyDeliveredBy(entity.getManuallyDeliveredBy())
                .manuallyDeliveredAt(entity.getManuallyDeliveredAt())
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
