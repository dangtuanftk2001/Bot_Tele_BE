package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.common.dto.PageResponse;
import com.botshop.customer.dto.TelegramCustomerDto;
import com.botshop.order.dto.OrderDetailDto;
import com.botshop.order.dto.OrderItemDto;
import com.botshop.order.dto.OrderListDto;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.specification.OrderSpecification;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class OrderService {

    public enum ConfirmPaymentResult {
        DELIVERY_PENDING,
        MANUAL_PENDING,
        REVIEW_REQUIRED,
        ALREADY_PROCESSED
    }

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final AccountRepository accountRepository;
    private final ProductRepository productRepository;
    private final DeliveryOutboxRepository deliveryOutboxRepository;

    public OrderService(OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        AccountRepository accountRepository,
                        ProductRepository productRepository,
                        DeliveryOutboxRepository deliveryOutboxRepository) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.accountRepository = accountRepository;
        this.productRepository = productRepository;
        this.deliveryOutboxRepository = deliveryOutboxRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderListDto> getOrders(String keyword, String status, int page, int size) {
        Specification<OrderTable> spec = Specification.where(OrderSpecification.searchByKeyword(keyword))
                .and(OrderSpecification.filterByStatus(status));

        Pageable pageable = PageRequest.of(page, size);
        Page<OrderTable> orderPage = orderRepository.findAll(spec, pageable);

        Page<OrderListDto> dtoPage = orderPage.map(OrderListDto::fromEntity);
        return PageResponse.of(dtoPage);
    }

    @Transactional(readOnly = true)
    public OrderDetailDto getOrderById(Long id) {
        OrderTable order = orderRepository.findById(id).orElseThrow(() -> new RuntimeException("Order not found"));
        return convertToDetailDto(order);
    }

    private OrderDetailDto convertToDetailDto(OrderTable order) {
        List<OrderItemDto> itemDtos = new ArrayList<>();
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        for (OrderItem item : items) {
            List<Account> accounts = accountRepository.findByOrderItemId(item.getId());
            List<List<String>> deliveredData = new ArrayList<>();
            for (Account acc : accounts) {
                deliveredData.add(acc.getAccountData());
            }
            itemDtos.add(OrderItemDto.builder()
                    .id(item.getId())
                    .productId(item.getProduct().getId())
                    .productName(item.getProduct().getName())
                    .quantity(item.getQuantity())
                    .unitPrice(item.getUnitPrice())
                    .subtotal(item.getSubtotal())
                    .deliveredAccounts(deliveredData)
                    .build());
        }

        TelegramCustomerDto customerDto = null;
        if (order.getCustomer() != null) {
            customerDto = TelegramCustomerDto.fromEntity(order.getCustomer());
        } else if (order.getCustomerTelegramId() != null || order.getCustomerUsername() != null || order.getCustomerFullName() != null) {
            customerDto = TelegramCustomerDto.builder()
                    .telegramId(order.getCustomerTelegramId())
                    .username(order.getCustomerUsername())
                    .firstName(order.getCustomerFullName())
                    .isDeleted(true)
                    .build();
        }

        return OrderDetailDto.builder()
                .id(order.getId())
                .orderCode(order.getOrderCode())
                .customer(customerDto)
                .subtotalAmount(order.getSubtotalAmount())
                .feeAmount(order.getFeeAmount())
                .totalAmount(order.getTotalAmount())
                .status(order.getStatus())
                .deliveryMode(order.getDeliveryMode())
                .paymentMethod(order.getPaymentMethod())
                .adminNote(order.getAdminNote())
                .createdAt(order.getCreatedAt())
                .items(itemDtos)
                .build();
    }

    private String escapeTelegramHtml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @Transactional
    public ConfirmPaymentResult confirmPayment(String orderCode) {
        OrderTable order = orderRepository.findByOrderCodeForUpdate(orderCode)
                .orElseThrow(() -> new RuntimeException("Order not found: " + orderCode));

        if (!"PENDING".equals(order.getStatus())) {
            return ConfirmPaymentResult.ALREADY_PROCESSED;
        }

        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        boolean isAuto = "AUTO".equalsIgnoreCase(order.getDeliveryMode());

        if (isAuto) {
            StringBuilder credentialBuilder = new StringBuilder();
            for (OrderItem item : items) {
                // Lấy CHÍNH XÁC các account đã được RESERVED cho orderItem này khi checkout
                List<Account> reservedAccounts = accountRepository.findReservedByOrderItemIdForUpdate(item.getId());

                if (reservedAccounts.size() != item.getQuantity()) {
                    log.error("Order {}: reserved accounts count ({}) does not match quantity ({})",
                            orderCode, reservedAccounts.size(), item.getQuantity());
                    order.setStatus("PAID_REVIEW_REQUIRED");
                    orderRepository.save(order);
                    return ConfirmPaymentResult.REVIEW_REQUIRED;
                }

                String formatString = item.getProduct().getAccountFormat();
                String[] schema = (formatString != null && !formatString.trim().isEmpty())
                        ? formatString.split("\\|")
                        : new String[]{"Tài khoản", "Mật khẩu"};

                credentialBuilder.append("📦 <b>").append(escapeTelegramHtml(item.getProduct().getName()))
                        .append("</b> (x").append(item.getQuantity()).append("):\n");

                for (Account acc : reservedAccounts) {
                    acc.setStatus("SOLD");
                    acc.setSoldAt(LocalDateTime.now());
                    accountRepository.save(acc);

                    List<String> dataList = acc.getAccountData() != null ? acc.getAccountData() : List.of();
                    for (int j = 0; j < dataList.size(); j++) {
                        String label = j < schema.length ? schema[j] : ("Trường " + (j + 1));
                        String val = dataList.get(j);
                        credentialBuilder.append("• <b>").append(escapeTelegramHtml(label)).append(":</b> <code>")
                                .append(escapeTelegramHtml(val)).append("</code>\n");
                    }
                    credentialBuilder.append("\n");
                }
            }

            order.setStatus("DELIVERY_PENDING");
            orderRepository.save(order);

            Long customerTelegramId = order.getCustomerTelegramId();
            if (customerTelegramId == null && order.getCustomer() != null) {
                customerTelegramId = order.getCustomer().getTelegramId();
            }

            if (customerTelegramId != null) {
                DeliveryOutbox outbox = deliveryOutboxRepository.findByOrderId(order.getId())
                        .orElseGet(() -> DeliveryOutbox.builder()
                                .orderId(order.getId())
                                .customerTelegramId(order.getCustomerTelegramId() != null ? order.getCustomerTelegramId() : order.getCustomer().getTelegramId())
                                .credentialContent(credentialBuilder.toString())
                                .status("PENDING")
                                .build());
                outbox.setCredentialContent(credentialBuilder.toString());
                outbox.setStatus("PENDING");
                deliveryOutboxRepository.save(outbox);
                return ConfirmPaymentResult.DELIVERY_PENDING;
            } else {
                order.setStatus("DELIVERY_REVIEW_REQUIRED");
                orderRepository.save(order);
                return ConfirmPaymentResult.REVIEW_REQUIRED;
            }
        } else {
            order.setStatus("PAID_MANUAL_PENDING");
            orderRepository.save(order);
            return ConfirmPaymentResult.MANUAL_PENDING;
        }
    }
}
