package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.account.util.CredentialMasker;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.exception.ResourceNotFoundException;
import com.botshop.common.dto.PageResponse;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.customer.entity.TelegramCustomer;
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
import com.botshop.bot.BotMessageSender;
import com.botshop.notification.service.NotificationService;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.service.WalletService;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class OrderService {

    public enum ConfirmPaymentResult {
        DELIVERY_PENDING,
        SUPPLIER_PENDING,
        MANUAL_PENDING,
        REVIEW_REQUIRED,
        ALREADY_PROCESSED
    }

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final AccountRepository accountRepository;
    private final ProductRepository productRepository;
    private final DeliveryOutboxRepository deliveryOutboxRepository;
    private final WalletService walletService;
    private final NotificationService notificationService;
    private final BotMessageSender messageSender;
    private final com.botshop.account.service.AccountReservationService accountReservationService;
    private final TelegramCustomerRepository customerRepository;
    private final com.botshop.voucher.service.VoucherService voucherService;
    private final DeliveryContentBuilder deliveryContentBuilder;
    private final com.botshop.common.security.StepUpAuthService stepUpAuthService;
    private final com.botshop.supplier.repository.SupplierFulfillmentOutboxRepository supplierFulfillmentOutboxRepository;
    private final com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository;
    private final AdminOrderTelegramNotifier adminOrderTelegramNotifier;
    private final com.botshop.wallet.service.WalletTelegramNotifier walletTelegramNotifier;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.botshop.crypto.repository.UsdtPaymentRequestRepository usdtPaymentRequestRepository;

    public OrderService(OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        AccountRepository accountRepository,
                        ProductRepository productRepository,
                        DeliveryOutboxRepository deliveryOutboxRepository,
                        WalletService walletService,
                        NotificationService notificationService,
                        BotMessageSender messageSender,
                        com.botshop.account.service.AccountReservationService accountReservationService,
                        TelegramCustomerRepository customerRepository,
                        com.botshop.voucher.service.VoucherService voucherService,
                        DeliveryContentBuilder deliveryContentBuilder,
                        com.botshop.common.security.StepUpAuthService stepUpAuthService) {
        this(orderRepository, orderItemRepository, accountRepository, productRepository, deliveryOutboxRepository,
                walletService, notificationService, messageSender, accountReservationService, customerRepository,
                voucherService, deliveryContentBuilder, stepUpAuthService, null, null, null, null);
    }

    public OrderService(OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        AccountRepository accountRepository,
                        ProductRepository productRepository,
                        DeliveryOutboxRepository deliveryOutboxRepository,
                        WalletService walletService,
                        NotificationService notificationService,
                        BotMessageSender messageSender,
                        com.botshop.account.service.AccountReservationService accountReservationService,
                        TelegramCustomerRepository customerRepository,
                        com.botshop.voucher.service.VoucherService voucherService,
                        DeliveryContentBuilder deliveryContentBuilder,
                        com.botshop.common.security.StepUpAuthService stepUpAuthService,
                        com.botshop.supplier.repository.SupplierFulfillmentOutboxRepository supplierFulfillmentOutboxRepository,
                        com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository) {
        this(orderRepository, orderItemRepository, accountRepository, productRepository, deliveryOutboxRepository,
                walletService, notificationService, messageSender, accountReservationService, customerRepository,
                voucherService, deliveryContentBuilder, stepUpAuthService, supplierFulfillmentOutboxRepository,
                supplierConfigRepository, null, null);
    }

    public OrderService(OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        AccountRepository accountRepository,
                        ProductRepository productRepository,
                        DeliveryOutboxRepository deliveryOutboxRepository,
                        WalletService walletService,
                        NotificationService notificationService,
                        BotMessageSender messageSender,
                        com.botshop.account.service.AccountReservationService accountReservationService,
                        TelegramCustomerRepository customerRepository,
                        com.botshop.voucher.service.VoucherService voucherService,
                        DeliveryContentBuilder deliveryContentBuilder,
                        com.botshop.common.security.StepUpAuthService stepUpAuthService,
                        com.botshop.supplier.repository.SupplierFulfillmentOutboxRepository supplierFulfillmentOutboxRepository,
                        com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository,
                        AdminOrderTelegramNotifier adminOrderTelegramNotifier) {
        this(orderRepository, orderItemRepository, accountRepository, productRepository, deliveryOutboxRepository,
                walletService, notificationService, messageSender, accountReservationService, customerRepository,
                voucherService, deliveryContentBuilder, stepUpAuthService, supplierFulfillmentOutboxRepository,
                supplierConfigRepository, adminOrderTelegramNotifier, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OrderService(OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        AccountRepository accountRepository,
                        ProductRepository productRepository,
                        DeliveryOutboxRepository deliveryOutboxRepository,
                        WalletService walletService,
                        NotificationService notificationService,
                        BotMessageSender messageSender,
                        com.botshop.account.service.AccountReservationService accountReservationService,
                        TelegramCustomerRepository customerRepository,
                        com.botshop.voucher.service.VoucherService voucherService,
                        DeliveryContentBuilder deliveryContentBuilder,
                        com.botshop.common.security.StepUpAuthService stepUpAuthService,
                        @org.springframework.beans.factory.annotation.Autowired(required = false)
                        com.botshop.supplier.repository.SupplierFulfillmentOutboxRepository supplierFulfillmentOutboxRepository,
                        @org.springframework.beans.factory.annotation.Autowired(required = false)
                        com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository,
                        @org.springframework.beans.factory.annotation.Autowired(required = false)
                        AdminOrderTelegramNotifier adminOrderTelegramNotifier,
                        @org.springframework.beans.factory.annotation.Autowired(required = false)
                        com.botshop.wallet.service.WalletTelegramNotifier walletTelegramNotifier) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.accountRepository = accountRepository;
        this.productRepository = productRepository;
        this.deliveryOutboxRepository = deliveryOutboxRepository;
        this.walletService = walletService;
        this.notificationService = notificationService;
        this.messageSender = messageSender;
        this.accountReservationService = accountReservationService;
        this.customerRepository = customerRepository;
        this.voucherService = voucherService;
        this.deliveryContentBuilder = deliveryContentBuilder;
        this.stepUpAuthService = stepUpAuthService;
        this.supplierFulfillmentOutboxRepository = supplierFulfillmentOutboxRepository;
        this.supplierConfigRepository = supplierConfigRepository;
        this.adminOrderTelegramNotifier = adminOrderTelegramNotifier;
        this.walletTelegramNotifier = walletTelegramNotifier;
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
    public OrderDetailDto getOrderById(Long id, boolean revealSecrets) {
        OrderTable order = orderRepository.findById(id).orElseThrow(() -> new RuntimeException("Order not found"));
        return convertToDetailDto(order, revealSecrets);
    }

    // revealSecrets=false (STAFF): che credential để không đọc được kho qua chi tiết đơn
    private OrderDetailDto convertToDetailDto(OrderTable order, boolean revealSecrets) {
        List<OrderItemDto> itemDtos = new ArrayList<>();
        List<OrderItem> items = orderItemRepository.findByOrderIdOrderByIdAsc(order.getId());
        for (OrderItem item : items) {
            List<Account> accounts = accountRepository.findByOrderItemId(item.getId());

            // 1. deliveredAccounts: Chỉ lấy các tài khoản đã SOLD
            List<List<String>> deliveredData = accounts.stream()
                    .filter(acc -> "SOLD".equals(acc.getStatus()))
                    .map(acc -> revealSecrets ? acc.getAccountData() : CredentialMasker.maskAllButFirst(acc.getAccountData()))
                    .collect(java.util.stream.Collectors.toList());

            // 2. reservedAccounts: Lấy các tài khoản đang RESERVED
            List<String> schema = CredentialMasker.schemaOf(item.getProduct() != null ? item.getProduct().getAccountFormat() : null);

            List<com.botshop.order.dto.manual.ReservedAccountDto> reservedDtos = accounts.stream()
                    .filter(acc -> "RESERVED".equals(acc.getStatus()))
                    .map(acc -> new com.botshop.order.dto.manual.ReservedAccountDto(
                            acc.getId(),
                            item.getId(),
                            schema,
                            revealSecrets ? acc.getAccountData() : CredentialMasker.maskSecretFields(acc.getAccountData(), schema),
                            "RESERVED"
                    ))
                    .collect(java.util.stream.Collectors.toList());

            itemDtos.add(OrderItemDto.builder()
                    .id(item.getId())
                    .productId(item.getProduct().getId())
                    .productName(item.getProduct().getName())
                    .quantity(item.getQuantity())
                    .unitPrice(item.getUnitPrice())
                    .subtotal(item.getSubtotal())
                    .deliveredAccounts(deliveredData)
                    .reservedAccounts(reservedDtos)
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

        DeliveryOutbox outbox = deliveryOutboxRepository.findByOrderId(order.getId()).orElse(null);

        return OrderDetailDto.builder()
                .id(order.getId())
                .deliveryOutboxStatus(outbox != null ? outbox.getStatus() : null)
                .deliveryOutboxError(outbox != null ? outbox.getLastError() : null)
                .deliveryUncertain(outbox != null ? outbox.getDeliveryUncertain() : null)
                .deliveryUncertainAt(outbox != null ? outbox.getDeliveryUncertainAt() : null)
                .deliveryUncertainReason(outbox != null ? outbox.getDeliveryUncertainReason() : null)
                .orderCode(order.getOrderCode())
                .customer(customerDto)
                .subtotalAmount(order.getSubtotalAmount())
                .feeAmount(order.getFeeAmount())
                .totalAmount(order.getTotalAmount())
                .discountAmount(order.getDiscountAmount())
                .voucherCode(order.getVoucherCode())
                .status(order.getStatus())
                .deliveryMode(order.getDeliveryMode())
                .orderType(order.getOrderType())
                .buffOrdersText(order.getBuffOrdersText())
                .buffTotalBillions(order.getBuffTotalBillions())
                .inviteEmails(order.getInviteEmails())
                .renewTargetOrderRef(order.getRenewTargetOrderRef())
                .renewMonths(order.getRenewMonths())
                .expectedSupplierCost(order.getExpectedSupplierCost())
                .supplierCostTotal(order.getSupplierCostTotal())
                .costTotal(order.getCostTotal())
                .externalOrderRef(order.getExternalOrderRef())
                .paymentMethod(order.getPaymentMethod())
                .deliverySource(order.getDeliverySource())
                .manualDeliveryContent(order.getManualDeliveryContent())
                .manuallyDeliveredBy(order.getManuallyDeliveredBy())
                .manuallyDeliveredAt(order.getManuallyDeliveredAt())
                .adminNote(order.getAdminNote())
                .createdAt(order.getCreatedAt())
                .items(itemDtos)
                .build();
    }

    @Transactional
    public ConfirmPaymentResult confirmPayment(String orderCode) {
        OrderTable order = orderRepository.findByOrderCodeForUpdate(orderCode)
                .orElseThrow(() -> new RuntimeException("Order not found: " + orderCode));

        if (!"PENDING".equals(order.getStatus())) {
            return ConfirmPaymentResult.ALREADY_PROCESSED;
        }

        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        boolean isBuffToken = "BUFF_TOKEN".equalsIgnoreCase(order.getOrderType());
        boolean isQuangTrucRenew = "QUANGTRUC_RENEW".equalsIgnoreCase(order.getOrderType());
        boolean isExternalApi = isBuffToken || isQuangTrucRenew || "EXTERNAL_API".equalsIgnoreCase(order.getDeliveryMode());
        boolean isAuto = "AUTO".equalsIgnoreCase(order.getDeliveryMode());

        if (isExternalApi) {
            if (supplierFulfillmentOutboxRepository == null || supplierConfigRepository == null) {
                order.setStatus("SUPPLIER_REVIEW_REQUIRED");
                orderRepository.save(order);
                return ConfirmPaymentResult.REVIEW_REQUIRED;
            }
            Long supplierId = null;
            if (!isBuffToken && !items.isEmpty() && items.get(0).getProduct() != null) {
                supplierId = items.get(0).getProduct().getSupplierId();
            }
            if (supplierId == null) {
                supplierId = (isBuffToken
                        ? supplierConfigRepository.findFirstByIsActiveTrueAndBuffEnabledTrueOrderByIdAsc()
                                .or(() -> supplierConfigRepository.findFirstByIsActiveTrueOrderByIdAsc())
                        : supplierConfigRepository.findFirstByIsActiveTrueOrderByIdAsc())
                        .or(() -> supplierConfigRepository.findFirstByOrderByIdAsc())
                        .map(com.botshop.supplier.entity.SupplierConfig::getId)
                        .orElse(null);
            }
            if (supplierId == null) {
                order.setStatus("SUPPLIER_REVIEW_REQUIRED");
                orderRepository.save(order);
                if (adminOrderTelegramNotifier != null) {
                    adminOrderTelegramNotifier.notifyOrderIssueAfterCommit(
                            order, "CẦN KIỂM TRA ĐƠN NGUỒN API",
                            "Đơn đã thanh toán nhưng chưa tìm thấy cấu hình nguồn hàng API.");
                }
                return ConfirmPaymentResult.REVIEW_REQUIRED;
            }

            BigDecimal expectedCost = order.getExpectedSupplierCost();
            if (expectedCost == null) {
                expectedCost = order.getTotalAmount() != null ? order.getTotalAmount() : BigDecimal.ZERO;
            }

            order.setStatus("SUPPLIER_PENDING");
            orderRepository.save(order);

            final Long resolvedSupplierId = supplierId;
            final BigDecimal resolvedExpectedCost = expectedCost;
            final String fulfillmentType = isBuffToken
                    ? "BUFF_TOKEN"
                    : (isQuangTrucRenew ? "RENEW_ACCOUNT" : "BUY_PRODUCT");

            com.botshop.supplier.entity.SupplierFulfillmentOutbox supOutbox = supplierFulfillmentOutboxRepository
                    .findByOrderId(order.getId())
                    .orElseGet(() -> com.botshop.supplier.entity.SupplierFulfillmentOutbox.builder()
                            .orderId(order.getId())
                            .supplierId(resolvedSupplierId)
                            .fulfillmentType(fulfillmentType)
                            .expectedMaxCostVnd(resolvedExpectedCost)
                            .soldTotalVnd(order.getTotalAmount() != null ? order.getTotalAmount() : BigDecimal.ZERO)
                            .status("PENDING")
                            .build());
            supOutbox.setStatus("PENDING");
            supplierFulfillmentOutboxRepository.save(supOutbox);

            Long customerTelegramId = order.getCustomerTelegramId();
            if (customerTelegramId == null && order.getCustomer() != null) {
                customerTelegramId = order.getCustomer().getTelegramId();
            }
            if (customerTelegramId != null) {
                updateCustomerMetricsOnPayment(customerTelegramId, order.getTotalAmount());
                if (order.getVoucherId() != null && order.getDiscountAmount() != null && order.getDiscountAmount().compareTo(BigDecimal.ZERO) > 0) {
                    Long custId = order.getCustomer() != null ? order.getCustomer().getId() : null;
                    if (custId != null) {
                        voucherService.recordUsageWithLock(order.getVoucherId(), custId, order.getId(), order.getDiscountAmount());
                    }
                }
            }
            return ConfirmPaymentResult.SUPPLIER_PENDING;
        }

        if (isAuto) {
            StringBuilder credentialBuilder = new StringBuilder(deliveryContentBuilder.orderHeader(order));
            for (OrderItem item : items) {
                // Lấy CHÍNH XÁC các account đã được RESERVED cho orderItem này khi checkout
                List<Account> reservedAccounts = accountRepository.findReservedByOrderItemIdForUpdate(item.getId());

                if (reservedAccounts.size() != item.getQuantity()) {
                    log.error("Order {}: reserved accounts count ({}) does not match quantity ({})",
                            orderCode, reservedAccounts.size(), item.getQuantity());
                    order.setStatus("PAID_REVIEW_REQUIRED");
                    orderRepository.save(order);
                    if (adminOrderTelegramNotifier != null) {
                        adminOrderTelegramNotifier.notifyOrderIssueAfterCommit(
                                order, "CẦN KIỂM TRA ĐƠN TỰ ĐỘNG",
                                "Đơn đã thanh toán nhưng số tài khoản giữ chỗ (" + reservedAccounts.size()
                                        + ") không khớp số lượng đặt (" + item.getQuantity() + ").");
                    }
                    return ConfirmPaymentResult.REVIEW_REQUIRED;
                }

                for (Account acc : reservedAccounts) {
                    acc.setStatus("SOLD");
                    acc.setSoldAt(LocalDateTime.now());
                    accountRepository.save(acc);
                }

                credentialBuilder.append(deliveryContentBuilder.buildItemBlock(item, reservedAccounts));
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

                updateCustomerMetricsOnPayment(customerTelegramId, order.getTotalAmount());
                if (order.getVoucherId() != null && order.getDiscountAmount() != null && order.getDiscountAmount().compareTo(BigDecimal.ZERO) > 0) {
                    Long custId = order.getCustomer() != null ? order.getCustomer().getId() : null;
                    if (custId != null) {
                        voucherService.recordUsageWithLock(order.getVoucherId(), custId, order.getId(), order.getDiscountAmount());
                    }
                }
                return ConfirmPaymentResult.DELIVERY_PENDING;
            } else {
                order.setStatus("DELIVERY_REVIEW_REQUIRED");
                orderRepository.save(order);
                if (adminOrderTelegramNotifier != null) {
                    adminOrderTelegramNotifier.notifyOrderIssueAfterCommit(
                            order, "CẦN KIỂM TRA GIAO HÀNG",
                            "Đơn đã thanh toán nhưng không có Telegram ID của khách để gửi tự động.");
                }
                return ConfirmPaymentResult.REVIEW_REQUIRED;
            }
        } else {
            order.setStatus("PAID_MANUAL_PENDING");
            orderRepository.save(order);

            Long customerTelegramId = order.getCustomerTelegramId();
            if (customerTelegramId == null && order.getCustomer() != null) {
                customerTelegramId = order.getCustomer().getTelegramId();
            }
            if (customerTelegramId != null) {
                updateCustomerMetricsOnPayment(customerTelegramId, order.getTotalAmount());
                if (order.getVoucherId() != null && order.getDiscountAmount() != null && order.getDiscountAmount().compareTo(BigDecimal.ZERO) > 0) {
                    Long custId = order.getCustomer() != null ? order.getCustomer().getId() : null;
                    if (custId != null) {
                        voucherService.recordUsageWithLock(order.getVoucherId(), custId, order.getId(), order.getDiscountAmount());
                    }
                }
                sendManualOrderPaidTelegramNotification(customerTelegramId, order, items);
            }

            notificationService.createNotification(
                    "Đơn hàng thủ công mới",
                    "Đơn hàng #" + order.getOrderCode() + " đã thanh toán " + String.format("%,d", order.getTotalAmount().longValue()) + "đ. Vui lòng giao hàng cho khách!",
                    "ORDER_MANUAL",
                    order.getOrderCode()
            );

            if (adminOrderTelegramNotifier != null) {
                adminOrderTelegramNotifier.notifyManualOrderPaidAfterCommit(order, items);
            }

            return ConfirmPaymentResult.MANUAL_PENDING;
        }
    }

    // Duyệt tay "đã nhận tiền" (chỉ web Admin, đã qua step-up): bắt buộc mã GD ngân hàng unique + lý do + audit,
    // chỉ cho đơn chuyển khoản
    @Transactional
    public ConfirmPaymentResult confirmPaymentManually(String orderCode, String reason, String bankTransactionRef,
                                                       String adminUsername) {
        String normalizedRef = bankTransactionRef != null ? bankTransactionRef.trim().toUpperCase() : "";
        if (normalizedRef.isEmpty()) {
            throw new BusinessException("Vui lòng nhập mã giao dịch ngân hàng đã đối chiếu");
        }

        // Khóa UsdtPaymentRequest TRƯỚC OrderTable (đúng thứ tự khóa của UsdtPaymentService) để triệt tiêu nguy cơ deadlock
        com.botshop.crypto.entity.UsdtPaymentRequest lockedUsdtReq = usdtPaymentRequestRepository != null
                ? usdtPaymentRequestRepository.findByOrderCodeForUpdate(orderCode).orElse(null)
                : null;

        OrderTable order = orderRepository.findByOrderCodeForUpdate(orderCode)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn " + orderCode));
        if (!"BANK_TRANSFER".equals(order.getPaymentMethod()) && !"USDT".equals(order.getPaymentMethod())) {
            throw new BusinessException("Chỉ được duyệt tay đơn chuyển khoản ngân hàng hoặc USDT");
        }
        // Kiểm tra sớm để báo lỗi rõ ràng; uk_order_manual_payment_ref là chốt chặn cuối khi 2 Admin duyệt đồng thời
        if (orderRepository.existsByManualPaymentRef(normalizedRef)) {
            throw new BusinessException("Mã giao dịch " + normalizedRef + " đã được dùng để duyệt một đơn khác");
        }

        // Đánh dấu trước confirmPayment: giao dịch ngân hàng/USDT đến sau sẽ đi đối soát thay vì tự cộng ví 2 lần
        order.setPaymentConfirmedManually(true);
        order.setManualPaymentRef(normalizedRef);

        if (lockedUsdtReq != null && ("PENDING".equals(lockedUsdtReq.getStatus()) || "EXPIRED".equals(lockedUsdtReq.getStatus()))) {
            lockedUsdtReq.setStatus("MANUALLY_CONFIRMED");
            lockedUsdtReq.setAdminNote("Admin " + adminUsername + " duyệt tay đơn với mã GD: " + normalizedRef);
            usdtPaymentRequestRepository.save(lockedUsdtReq);
        }

        // Cùng transaction + cùng persistence context: confirmPayment lock lại đúng entity này
        ConfirmPaymentResult result = confirmPayment(orderCode);
        if (result == ConfirmPaymentResult.ALREADY_PROCESSED) {
            throw new BusinessException("Đơn không còn ở trạng thái chờ thanh toán");
        }

        String trimmedReason = reason != null ? reason.trim() : "";
        String note = "[DUYỆT TAY] " + adminUsername + " xác nhận đã nhận tiền. Mã GD: " + normalizedRef
                + ". Lý do: " + trimmedReason;
        String existing = order.getAdminNote();
        order.setAdminNote(existing == null || existing.isBlank() ? note : existing + "\n\n" + note);
        orderRepository.save(order);

        if (walletTelegramNotifier != null) {
            walletTelegramNotifier.notifyBankOrderPaymentAfterCommit(order, order.getTotalAmount(), normalizedRef, true);
        }

        stepUpAuthService.audit(adminUsername, "CONFIRM_ORDER_PAYMENT", orderCode,
                String.format("Tổng %,dđ. Mã GD: %s. Kết quả: %s. Lý do: %s",
                        order.getTotalAmount().longValue(), normalizedRef, result.name(), trimmedReason));
        return result;
    }

    @Transactional
    public OrderTable refundPaidOrder(Long orderId, String reason, String adminUsername) {
        return refundPaidOrder(orderId, reason, adminUsername, false);
    }

    @Transactional
    public OrderTable refundPaidOrder(Long orderId, String reason, String adminUsername,
                                      boolean acceptPotentialCredentialLoss) {
        // 1. Lock DeliveryOutbox FIRST (matching lock ordering of worker and other services)
        DeliveryOutbox outbox = deliveryOutboxRepository.findByOrderIdForUpdate(orderId).orElse(null);

        // 2. Lock OrderTable SECOND
        OrderTable order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng với ID: " + orderId));

        String currentStatus = order.getStatus();
        if ("REFUNDED".equals(currentStatus)) {
            throw new IllegalStateException("Đơn hàng này đã được hoàn tiền trước đó");
        }

        // 3. Reject refund if Outbox is in active or delivered state
        if (outbox != null) {
            String outboxStatus = outbox.getStatus();
            if ("PENDING".equals(outboxStatus) || "PROCESSING".equals(outboxStatus) || "SENT".equals(outboxStatus)
                    || "SENT_REVIEW_REQUIRED".equals(outboxStatus) || "PARTIAL_SENT_REVIEW_REQUIRED".equals(outboxStatus)) {
                throw new IllegalStateException("Không thể hoàn tiền khi giao dịch gửi hàng đang ở trạng thái: " + outboxStatus + ". Vui lòng chờ hoàn tất hoặc kiểm tra lại!");
            }
        }

        boolean outboxFailed = outbox != null && "FAILED".equals(outbox.getStatus());

        // 3b. Từng có lần gửi không rõ kết quả: Telegram có thể đã giao credential -> không cho hoàn 100%.
        // Admin vẫn có thể ép hoàn, nhưng phải chấp nhận tường minh rằng credential KHÔNG thu hồi được.
        boolean deliveryUncertain = outboxFailed && Boolean.TRUE.equals(outbox.getDeliveryUncertain());
        if (deliveryUncertain && !acceptPotentialCredentialLoss) {
            throw new IllegalStateException("Lần gửi hàng trước không rõ kết quả nên khách CÓ THỂ đã nhận tài khoản. "
                    + "Hãy kiểm tra chat với khách rồi Gửi lại hoặc Đánh dấu đã giao tay. "
                    + "Nếu chắc chắn khách chưa nhận, tick xác nhận chấp nhận rủi ro mất tài khoản rồi hoàn lại.");
        }
        if (deliveryUncertain) {
            String trimmedReason = reason != null ? reason.trim() : "";
            if (trimmedReason.isEmpty()) {
                throw new IllegalStateException("Phải nhập lý do khi hoàn tiền đơn có khả năng khách đã nhận tài khoản");
            }
        }

        // 4. Validate refundable order statuses (DELIVERY_PENDING is strictly excluded)
        List<String> refundableStatuses = List.of(
                "PAID_REVIEW_REQUIRED",
                "DELIVERY_FAILED",
                "PAID_MANUAL_PENDING",
                "DELIVERY_REVIEW_REQUIRED",
                "SUPPLIER_REVIEW_REQUIRED"
        );

        // Đơn MANUAL được chốt COMPLETED trước khi bot gửi; gửi thất bại hẳn (không uncertain) = khách chưa nhận hàng
        boolean manualCompletedUndelivered = "MANUAL".equalsIgnoreCase(order.getDeliveryMode())
                && "COMPLETED".equals(currentStatus) && outboxFailed;

        if (!refundableStatuses.contains(currentStatus) && !manualCompletedUndelivered) {
            throw new IllegalStateException("Không thể hoàn tiền đơn hàng đang ở trạng thái: " + currentStatus);
        }

        // 5. Additional check for AUTO mode
        boolean isAuto = "AUTO".equalsIgnoreCase(order.getDeliveryMode());
        if (isAuto) {
            boolean isOutboxFailed = outboxFailed;
            boolean isReviewWithoutOutbox = (outbox == null && ("PAID_REVIEW_REQUIRED".equals(currentStatus) || "DELIVERY_REVIEW_REQUIRED".equals(currentStatus)));
            if (!isOutboxFailed && !isReviewWithoutOutbox) {
                throw new IllegalStateException("Đơn hàng AUTO chỉ được hoàn tiền khi gửi hàng thất bại (FAILED) hoặc đơn ở diện kiểm tra chưa khởi tạo gửi");
            }
        }

        Long customerTelegramId = order.getCustomerTelegramId();
        if (customerTelegramId == null && order.getCustomer() != null) {
            customerTelegramId = order.getCustomer().getTelegramId();
        }

        if (customerTelegramId == null) {
            throw new IllegalStateException("Không tìm thấy Telegram ID của khách hàng để hoàn tiền vào ví");
        }

        // 6. Disable Delivery Outbox if present
        if (outbox != null) {
            outbox.setStatus("CANCELLED_REFUNDED");
            outbox.setLockToken(null);
            outbox.setLockedUntil(null);
            deliveryOutboxRepository.save(outbox);
        }

        // 7. Reconcile Stock / Credentials
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        boolean isExternalApi = "EXTERNAL_API".equalsIgnoreCase(order.getDeliveryMode());
        if (items != null) {
            for (OrderItem item : items) {
                if (isAuto || isExternalApi || manualCompletedUndelivered) {
                    // manualCompletedUndelivered: credential đã nằm trong nội dung gửi (SOLD) -> cách ly, không hoàn tồn kho số
                    List<Account> accounts = accountRepository.findByOrderItemIdForUpdate(item.getId());
                    for (Account acc : accounts) {
                        if ("SOLD".equals(acc.getStatus())) {
                            // Credential đã từng kích hoạt luồng gửi nhưng outbox thất bại => chuyển QUARANTINED để đảm bảo an toàn
                            acc.setStatus("QUARANTINED");
                            accountRepository.save(acc);
                        } else if ("RESERVED".equals(acc.getStatus())) {
                            // Chưa từng kích hoạt gửi hàng => an toàn để trả về AVAILABLE
                            acc.setStatus("AVAILABLE");
                            acc.setOrderItem(null);
                            accountRepository.save(acc);
                        }
                    }
                } else if ("MANUAL".equalsIgnoreCase(order.getDeliveryMode())) {
                    if (item.getProduct() != null) {
                        productRepository.releaseManualStock(item.getProduct().getId(), item.getQuantity());
                    }
                    accountReservationService.releaseReservedAccounts(List.of(item));
                }
            }
        }

        // 7b. Hoàn lại lượt dùng voucher (đơn bị hoàn tiền do lỗi phía shop, khách không được mất lượt)
        int releasedVoucherUsages = voucherService.releaseUsageForOrder(order.getId());
        String releasedVoucherCode = releasedVoucherUsages > 0 ? order.getVoucherCode() : null;

        // 8. Hoàn trả 100% số tiền đơn hàng vào ví của khách
        BigDecimal refundAmount = order.getTotalAmount();
        String idempotencyKey = "REFUND_ORDER_" + order.getId();
        String refundReason = "Hoàn tiền đơn " + order.getOrderCode() + (reason != null && !reason.trim().isEmpty() ? (": " + reason.trim()) : " (Bởi Admin " + (adminUsername != null ? adminUsername : "") + ")");

        // Đơn 0đ (voucher miễn phí): không có tiền để hoàn nhưng vẫn phải hoàn kho + lượt voucher
        boolean hasMoneyToRefund = refundAmount != null && refundAmount.signum() > 0;
        WalletTransaction refundTx = hasMoneyToRefund
                ? walletService.refundToWallet(customerTelegramId, refundAmount, order, idempotencyKey, refundReason)
                : null;
        if (!hasMoneyToRefund) {
            refundAmount = BigDecimal.ZERO;
        }

        order.setStatus("REFUNDED");
        String refundNote = reason != null && !reason.trim().isEmpty() ? reason.trim() : "Đã hoàn tiền vào ví bởi " + (adminUsername != null ? adminUsername : "Admin");
        if (releasedVoucherUsages > 0) {
            refundNote += " | Đã hoàn lượt voucher " + (releasedVoucherCode != null ? releasedVoucherCode : "");
        }
        if (deliveryUncertain) {
            refundNote += " | CHẤP NHẬN RỦI RO: lần gửi trước không rõ kết quả ("
                    + outbox.getDeliveryUncertainReason() + " lúc " + outbox.getDeliveryUncertainAt()
                    + "), khách CÓ THỂ đang giữ tài khoản. Credential đã cách ly nhưng KHÔNG thu hồi được.";
            log.warn("REFUND_ACCEPT_CREDENTIAL_LOSS order={} admin={} reason={} uncertainReason={} uncertainAt={}",
                    order.getOrderCode(), adminUsername, reason,
                    outbox.getDeliveryUncertainReason(), outbox.getDeliveryUncertainAt());
        }
        order.setAdminNote(refundNote);
        order = orderRepository.save(order);

        // Giảm lại metric tổng chi tiêu khi đơn hàng bị hoàn tiền
        updateCustomerMetricsOnRefund(customerTelegramId, refundAmount);

        // 9. Tạo thông báo nội bộ
        notificationService.createNotification(
                "Hoàn tiền đơn hàng",
                "Đơn hàng " + order.getOrderCode() + " đã được hoàn " + String.format("%,d", refundAmount.longValue()) + "đ vào ví khách hàng.",
                "REFUND",
                order.getOrderCode()
        );

        // 10. Gửi thông báo Telegram cho khách
        sendRefundTelegramNotification(customerTelegramId, order.getOrderCode(), refundAmount, reason, refundTx,
                releasedVoucherUsages > 0, releasedVoucherCode);

        stepUpAuthService.audit(adminUsername,
                deliveryUncertain ? "REFUND_ORDER_ACCEPT_CREDENTIAL_LOSS" : "REFUND_ORDER",
                order.getOrderCode(),
                String.format("Hoàn %,dđ vào ví telegramId %d. Lý do: %s%s", refundAmount.longValue(), customerTelegramId, reason,
                        deliveryUncertain ? " | Chấp nhận rủi ro mất tài khoản (" + outbox.getDeliveryUncertainReason() + ")" : ""));
        return order;
    }

    private void updateCustomerMetricsOnPayment(Long customerTelegramId, BigDecimal amount) {
        if (customerTelegramId == null) {
            return;
        }
        try {
            customerRepository.findByTelegramId(customerTelegramId).ifPresent(c -> {
                BigDecimal currentSpent = c.getTotalSpent() != null ? c.getTotalSpent() : BigDecimal.ZERO;
                BigDecimal addAmount = (amount != null && amount.signum() > 0) ? amount : BigDecimal.ZERO;
                c.setTotalSpent(currentSpent.add(addAmount));
                c.setTotalOrders((c.getTotalOrders() != null ? c.getTotalOrders() : 0) + 1);
                customerRepository.save(c);
            });
        } catch (Exception ex) {
            log.error("Không thể cập nhật metrics thanh toán cho customer {}: {}", customerTelegramId, ex.getMessage());
        }
    }

    private void updateCustomerMetricsOnRefund(Long customerTelegramId, BigDecimal refundAmount) {
        if (customerTelegramId == null || refundAmount == null || refundAmount.signum() <= 0) {
            return;
        }
        try {
            customerRepository.findByTelegramId(customerTelegramId).ifPresent(c -> {
                BigDecimal currentSpent = c.getTotalSpent() != null ? c.getTotalSpent() : BigDecimal.ZERO;
                BigDecimal updatedSpent = currentSpent.subtract(refundAmount);
                c.setTotalSpent(updatedSpent.compareTo(BigDecimal.ZERO) >= 0 ? updatedSpent : BigDecimal.ZERO);
                customerRepository.save(c);
            });
        } catch (Exception ex) {
            log.error("Không thể cập nhật metrics hoàn tiền cho customer {}: {}", customerTelegramId, ex.getMessage());
        }
    }

    private void sendRefundTelegramNotification(Long customerTelegramId,
                                                String orderCode,
                                                BigDecimal refundAmount,
                                                String reason,
                                                WalletTransaction refundTx,
                                                boolean voucherReleased,
                                                String voucherCode) {
        if (customerTelegramId == null || messageSender == null) {
            return;
        }
        try {
            BigDecimal currentBalance = (refundTx != null && refundTx.getBalanceAfter() != null)
                    ? refundTx.getBalanceAfter()
                    : walletService.getBalance(customerTelegramId);

            String reasonBlock = (reason != null && !reason.trim().isEmpty())
                    ? ("• *Lý do:* " + reason.trim() + "\n")
                    : "";
            if (voucherReleased) {
                reasonBlock += "• 🎟️ *Mã giảm giá* " + (voucherCode != null ? "`" + voucherCode + "` " : "")
                        + "đã được hoàn lại lượt sử dụng\n";
            }

            String message = String.format(
                    "💰 *HOÀN TIỀN ĐƠN HÀNG THÀNH CÔNG!*\n\n"
                            + "• *Mã đơn hàng:* `%s`\n"
                            + "• *Số tiền hoàn:* *%,d đ*\n"
                            + "%s\n"
                            + "👉 Số tiền đã được hoàn trả trực tiếp vào *Ví Bot* của bạn.\n"
                            + "💵 *Số dư ví hiện tại:* *%,d đ*\n\n"
                            + "_Bạn có thể sử dụng số dư ví để mua các sản phẩm khác trên Shop!_",
                    orderCode,
                    refundAmount.longValue(),
                    reasonBlock,
                    currentBalance.longValue()
            );
            messageSender.sendMessageToUser(customerTelegramId, message);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo Refund cho customer {}: {}", customerTelegramId, ex.getMessage());
        }
    }

    private void sendManualOrderPaidTelegramNotification(Long customerTelegramId, OrderTable order, List<OrderItem> items) {
        if (customerTelegramId == null || messageSender == null) {
            return;
        }
        try {
            StringBuilder productInfo = new StringBuilder();
            if (items != null) {
                for (OrderItem item : items) {
                    productInfo.append("• *")
                            .append(item.getProduct().getName())
                            .append("* (x").append(item.getQuantity()).append(")\n");
                }
            }

            String message = String.format(
                    "✅ *THANH TOÁN ĐƠN HÀNG THÀNH CÔNG!*\n\n"
                            + "• *Mã đơn hàng:* `%s`\n"
                            + "• *Sản phẩm:*\n%s"
                            + "• *Tổng tiền:* *%,d đ*\n"
                            + "• *Hình thức:* Giao hàng thủ công\n\n"
                            + "⏳ _Đơn hàng của bạn đã được tiếp nhận và đang được xử lý. Admin sẽ gửi tài khoản trực tiếp qua tin nhắn này trong thời gian sớm nhất!_\n\n"
                            + "📞 _Nếu cần hỗ trợ gấp hoặc gửi thông tin đơn hàng, bạn có thể bấm nút liên hệ Admin bên dưới:_",
                    order.getOrderCode(),
                    productInfo.toString(),
                    order.getTotalAmount().longValue()
            );

            InlineKeyboardMarkup markup = messageSender.buildAdminContactKeyboard();
            messageSender.sendMessageWithMarkup(customerTelegramId, message, markup);
        } catch (Exception ex) {
            log.error("Không thể gửi tin nhắn Telegram thông báo đơn hàng thủ công cho customer {}: {}", customerTelegramId, ex.getMessage());
        }
    }
}
