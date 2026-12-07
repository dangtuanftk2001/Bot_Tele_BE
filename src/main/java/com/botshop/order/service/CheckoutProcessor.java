package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.client.LeHaiApiClient;
import com.botshop.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CheckoutProcessor {

    private static final Set<String> ALLOWED_METHODS = Set.of("BANK_TRANSFER", "WALLET", "USDT");

    private final ProductRepository productRepository;
    private final TelegramCustomerRepository customerRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderService orderService;
    private final WalletService walletService;
    private final PaymentConfigRepository paymentConfigRepository;
    private final AccountRepository accountRepository;
    private final com.botshop.voucher.service.VoucherService voucherService;
    private final com.botshop.voucher.repository.VoucherRepository voucherRepository;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderTable processCheckoutInTransaction(Long telegramId, Long productId, int quantity, String paymentMethod, String checkoutRequestId) {
        return processCheckoutInTransaction(telegramId, productId, quantity, paymentMethod, checkoutRequestId, null, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderTable processCheckoutInTransaction(Long telegramId, Long productId, int quantity, String paymentMethod, String checkoutRequestId, String voucherCode) {
        return processCheckoutInTransaction(telegramId, productId, quantity, paymentMethod, checkoutRequestId, voucherCode, null);
    }

    // READ_COMMITTED: các câu đếm lượt dùng voucher / đơn PENDING phải thấy dữ liệu đã commit SAU khi giữ lock
    // customer + voucher. Ở REPEATABLE READ chúng đọc snapshot cũ -> 2 request đồng thời cùng vượt giới hạn.
    // TiDB cần tidb_txn_mode = 'pessimistic' (optimistic sẽ lặng lẽ bỏ qua RC).
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderTable processCheckoutInTransaction(Long telegramId, Long productId, int quantity, String paymentMethod, String checkoutRequestId, String voucherCode, String inviteEmails) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("Số lượng phải lớn hơn 0");
        }
        if (checkoutRequestId == null || checkoutRequestId.trim().isEmpty()) {
            throw new IllegalArgumentException("Missing checkoutRequestId");
        }
        String method = paymentMethod != null ? paymentMethod.toUpperCase() : "BANK_TRANSFER";
        if (!ALLOWED_METHODS.contains(method)) {
            throw new IllegalArgumentException("Phương thức thanh toán không hợp lệ: " + paymentMethod);
        }

        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new RuntimeException("Sản phẩm không tồn tại"));
        if (!Boolean.TRUE.equals(product.getIsActive())) {
            throw new RuntimeException("Sản phẩm đã ngừng bán");
        }
        if (product.getPrice() == null || product.getPrice().signum() <= 0) {
            throw new RuntimeException("Giá sản phẩm phải lớn hơn 0");
        }

        TelegramCustomer customer = customerRepository.findByTelegramIdForUpdate(telegramId)
                .orElseGet(() -> {
                    TelegramCustomer newCustomer = TelegramCustomer.builder()
                            .telegramId(telegramId)
                            .isDeleted(false)
                            .totalOrders(0)
                            .totalSpent(BigDecimal.ZERO)
                            .build();
                    return customerRepository.save(newCustomer);
                });

        BigDecimal unitPrice = product.getPrice();
        BigDecimal subtotal = unitPrice.multiply(BigDecimal.valueOf(quantity));
        BigDecimal fee = BigDecimal.ZERO;
        PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);

        // ---- VOUCHER DISCOUNT ----
        // Áp giảm giá trước khi tính phí ngân hàng: đơn giảm 100% (<= 0đ) luôn là FREE_VOUCHER miễn phí, không thu phí CK.
        BigDecimal discount = BigDecimal.ZERO;
        Long appliedVoucherId = null;
        String appliedVoucherCode = null;
        if (voucherCode != null && !voucherCode.isBlank()) {
            discount = voucherService.validateAndCalculateDiscount(voucherCode, customer.getId(), telegramId, productId, subtotal);
            com.botshop.voucher.entity.Voucher v = voucherRepository.findByCode(voucherCode.toUpperCase().trim()).orElse(null);
            if (v != null) {
                appliedVoucherId = v.getId();
                appliedVoucherCode = v.getCode();
            }
        }
        BigDecimal afterDiscount = subtotal.subtract(discount);
        boolean isZeroAmountOrder = afterDiscount.compareTo(BigDecimal.ZERO) <= 0;

        // Mọi số tiền phải là đồng nguyên: bot hiển thị và ngân hàng chuyển số nguyên, webhook so sánh chính xác.
        // Tổng có phần lẻ (VD 29.999,70đ) khiến khách chuyển đúng số hiển thị vẫn bị hủy do thiếu tiền.
        if (!isZeroAmountOrder && "BANK_TRANSFER".equalsIgnoreCase(method)) {
            if (config != null && config.getBankFeeAmount() != null && config.getBankFeeAmount().signum() > 0) {
                if ("FIXED".equalsIgnoreCase(config.getBankFeeType())) {
                    fee = config.getBankFeeAmount().setScale(0, RoundingMode.CEILING);
                } else if ("PERCENT".equalsIgnoreCase(config.getBankFeeType())) {
                    fee = afterDiscount.multiply(config.getBankFeeAmount()).divide(BigDecimal.valueOf(100), 0, RoundingMode.CEILING);
                }
            }
        }
        BigDecimal total = isZeroAmountOrder ? BigDecimal.ZERO : afterDiscount.add(fee);
        // ---- END VOUCHER ----

        // Giới hạn số đơn chờ chuyển khoản mỗi khách để chống giữ kho ảo (spam đơn PENDING).
        // Chỉ áp cho chuyển khoản: đơn ví/miễn phí được xác nhận ngay trong giao dịch này, không nằm ở PENDING.
        // An toàn đồng thời vì dòng khách hàng đã bị khóa bởi findByTelegramIdForUpdate phía trên.
        int maxPending = (config != null && config.getMaxPendingOrdersPerCustomer() != null)
                ? config.getMaxPendingOrdersPerCustomer()
                : 0;
        if (maxPending > 0 && ("BANK_TRANSFER".equals(method) || "USDT".equals(method)) && !isZeroAmountOrder) {
            long pendingCount = orderRepository.countByCustomerTelegramIdAndStatus(telegramId, "PENDING");
            if (pendingCount >= maxPending) {
                throw new BusinessException("Bạn đang có " + pendingCount + " đơn chờ thanh toán (tối đa " + maxPending
                        + " đơn). Vui lòng thanh toán hoặc hủy bớt đơn cũ trước khi tạo đơn mới.");
            }
        }

        OrderTable order = new OrderTable();
        order.setOrderCode("ORD_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        order.setCheckoutRequestId(checkoutRequestId.trim());
        order.setCustomer(customer);
        order.setCustomerTelegramId(telegramId);
        order.setCustomerUsername(customer.getUsername());
        order.setCustomerFullName(customer.getFirstName());
        order.setSubtotalAmount(subtotal);
        order.setFeeAmount(fee);
        order.setTotalAmount(total);
        order.setPaymentMethod(isZeroAmountOrder ? "FREE_VOUCHER" : method);
        order.setDeliveryMode(product.getDeliveryMode());
        order.setStatus("PENDING");
        order.setVoucherId(appliedVoucherId);
        order.setVoucherCode(appliedVoucherCode);
        order.setDiscountAmount(discount);
        if (inviteEmails != null && !inviteEmails.isBlank()) {
            var parsed = com.botshop.supplier.client.QuangTrucApiClient.parseEmails(inviteEmails);
            if (!parsed.invalidTokens().isEmpty()) {
                throw new BusinessException("Danh sách email nhận lời mời có địa chỉ không hợp lệ");
            }
            java.util.Map<String, String> attrs = product.getAttributes();
            boolean isLeHaiBusiness = attrs != null
                    && "chatgpt_business".equalsIgnoreCase(attrs.get(LeHaiApiClient.ATTR_PURCHASE_TYPE));
            boolean isSingleCustomerEmail = !isLeHaiBusiness && attrs != null
                    && "true".equalsIgnoreCase(attrs.get(LeHaiApiClient.ATTR_REQUIRES_CUSTOMER_EMAIL));
            if (isSingleCustomerEmail) {
                if (parsed.validEmails().size() != 1) {
                    throw new BusinessException("Sản phẩm này chỉ yêu cầu đúng 1 địa chỉ email khách hàng");
                }
            } else {
                int maxEmails = isLeHaiBusiness
                        ? 100
                        : com.botshop.supplier.client.QuangTrucApiClient.MAX_EMAILS_PER_ORDER;
                if (parsed.validEmails().size() > maxEmails) {
                    throw new BusinessException("Mỗi đơn hàng chỉ hỗ trợ tối đa " + maxEmails + " email");
                }
                if (parsed.validEmails().size() != quantity) {
                    throw new BusinessException("Số lượng email nhận lời mời (" + parsed.validEmails().size()
                            + ") không khớp số lượng đặt mua (" + quantity + ")");
                }
            }
            order.setInviteEmails(String.join("\n", parsed.validEmails()));
        }

        order = orderRepository.saveAndFlush(order);

        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setProduct(product);
        item.setQuantity(quantity);
        item.setUnitPrice(unitPrice);
        item.setSubtotal(subtotal);
        item = orderItemRepository.saveAndFlush(item);
        List<OrderItem> itemList = new ArrayList<>();
        itemList.add(item);
        order.setItems(itemList);

        // Quản lý tồn kho & Reservation
        if ("AUTO".equalsIgnoreCase(product.getDeliveryMode())) {
            Long warehouseProductId = product.resolveWarehouseProductId();
            List<Account> availableAccounts = accountRepository.findByProductIdAndStatusOrderByIdAscForUpdate(
                    warehouseProductId, "AVAILABLE", PageRequest.of(0, quantity));
            if (availableAccounts.size() < quantity) {
                throw new RuntimeException("Sản phẩm không đủ tài khoản khả dụng");
            }
            BigDecimal itemCostTotal = BigDecimal.ZERO;
            boolean hasKnownCost = false;
            for (Account acc : availableAccounts) {
                acc.setStatus("RESERVED");
                acc.setOrderItem(item);
                BigDecimal unitCost = acc.getCostPrice() != null ? acc.getCostPrice() : product.getCostPrice();
                if (unitCost != null) {
                    itemCostTotal = itemCostTotal.add(unitCost);
                    hasKnownCost = true;
                }
            }
            accountRepository.flush();
            if (hasKnownCost) {
                item.setCostTotal(itemCostTotal);
                orderItemRepository.save(item);
                order.setCostTotal(itemCostTotal);
                orderRepository.save(order);
            }
        } else if ("MANUAL".equalsIgnoreCase(product.getDeliveryMode())) {
            int updated = productRepository.reserveManualStock(productId, quantity);
            if (updated <= 0) {
                throw new RuntimeException("Sản phẩm không đủ tồn kho khả dụng");
            }
            if (product.getCostPrice() != null) {
                BigDecimal manualCost = product.getCostPrice().multiply(BigDecimal.valueOf(quantity));
                item.setCostTotal(manualCost);
                orderItemRepository.save(item);
                order.setCostTotal(manualCost);
                orderRepository.save(order);
            }
        } else if ("EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode())) {
            if (quantity > 100) {
                throw new BusinessException("Mỗi đơn hàng sản phẩm nguồn API chỉ được mua tối đa 100 sản phẩm.");
            }
            int available = product.getStockCount() != null ? product.getStockCount() : 0;
            if (available < quantity) {
                throw new RuntimeException("Sản phẩm bên nguồn hiện chỉ còn " + available + " sản phẩm khả dụng");
            }
            BigDecimal expectedUnitCost = product.getSupplierCostPrice();
            if (product.getSupplierDiscountThreshold() != null && product.getSupplierDiscountThreshold() > 0
                    && quantity >= product.getSupplierDiscountThreshold()
                    && product.getSupplierDiscountPrice() != null && product.getSupplierDiscountPrice().signum() > 0) {
                expectedUnitCost = product.getSupplierDiscountPrice();
            }
            if (expectedUnitCost != null && expectedUnitCost.signum() > 0) {
                order.setExpectedSupplierCost(expectedUnitCost.multiply(BigDecimal.valueOf(quantity)));
                orderRepository.save(order);
            }
        }

        if (isZeroAmountOrder) {
            OrderService.ConfirmPaymentResult confirmResult = orderService.confirmPayment(order.getOrderCode());
            if (confirmResult == OrderService.ConfirmPaymentResult.REVIEW_REQUIRED) {
                log.warn("Zero amount order processed but requires review: orderCode={}", order.getOrderCode());
            }
        } else if ("WALLET".equalsIgnoreCase(method)) {
            boolean success = walletService.purchase(telegramId, total, order);
            if (!success) {
                throw new RuntimeException("Số dư ví không đủ để thanh toán");
            }
            OrderService.ConfirmPaymentResult confirmResult = orderService.confirmPayment(order.getOrderCode());
            if (confirmResult == OrderService.ConfirmPaymentResult.REVIEW_REQUIRED) {
                log.warn("Wallet payment processed but order requires review: orderCode={}", order.getOrderCode());
            }
        }

        return order;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderTable processBuffCheckoutInTransaction(Long telegramId,
                                                       String buffOrdersText,
                                                       int totalBillions,
                                                       BigDecimal expectedSupplierCostVnd,
                                                       BigDecimal sellSubtotalVnd,
                                                       String paymentMethod,
                                                       String checkoutRequestId) {
        if (buffOrdersText == null || buffOrdersText.isBlank() || totalBillions <= 0) {
            throw new IllegalArgumentException("Dữ liệu Buff Token không hợp lệ");
        }
        if (sellSubtotalVnd == null || sellSubtotalVnd.signum() <= 0) {
            throw new IllegalArgumentException("Giá đơn Buff Token phải lớn hơn 0");
        }
        if (checkoutRequestId == null || checkoutRequestId.trim().isEmpty()) {
            throw new IllegalArgumentException("Missing checkoutRequestId");
        }
        String method = paymentMethod != null ? paymentMethod.toUpperCase() : "BANK_TRANSFER";
        if (!ALLOWED_METHODS.contains(method)) {
            throw new IllegalArgumentException("Phương thức thanh toán không hợp lệ: " + paymentMethod);
        }

        TelegramCustomer customer = customerRepository.findByTelegramIdForUpdate(telegramId)
                .orElseGet(() -> {
                    TelegramCustomer newCustomer = TelegramCustomer.builder()
                            .telegramId(telegramId)
                            .isDeleted(false)
                            .totalOrders(0)
                            .totalSpent(BigDecimal.ZERO)
                            .build();
                    return customerRepository.save(newCustomer);
                });

        BigDecimal subtotal = sellSubtotalVnd.setScale(0, RoundingMode.CEILING);
        BigDecimal fee = BigDecimal.ZERO;
        PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);

        if ("BANK_TRANSFER".equalsIgnoreCase(method)) {
            if (config != null && config.getBankFeeAmount() != null && config.getBankFeeAmount().signum() > 0) {
                if ("FIXED".equalsIgnoreCase(config.getBankFeeType())) {
                    fee = config.getBankFeeAmount().setScale(0, RoundingMode.CEILING);
                } else if ("PERCENT".equalsIgnoreCase(config.getBankFeeType())) {
                    fee = subtotal.multiply(config.getBankFeeAmount()).divide(BigDecimal.valueOf(100), 0, RoundingMode.CEILING);
                }
            }
            int maxPending = (config != null && config.getMaxPendingOrdersPerCustomer() != null)
                    ? config.getMaxPendingOrdersPerCustomer() : 0;
            if (maxPending > 0) {
                long pendingCount = orderRepository.countByCustomerTelegramIdAndStatus(telegramId, "PENDING");
                if (pendingCount >= maxPending) {
                    throw new BusinessException("Bạn đang có " + pendingCount + " đơn chờ thanh toán (tối đa " + maxPending
                            + " đơn). Vui lòng thanh toán hoặc hủy bớt đơn cũ trước khi tạo đơn mới.");
                }
            }
        }

        BigDecimal total = subtotal.add(fee);

        OrderTable order = new OrderTable();
        order.setOrderCode("ORD_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        order.setCheckoutRequestId(checkoutRequestId.trim());
        order.setCustomer(customer);
        order.setCustomerTelegramId(telegramId);
        order.setCustomerUsername(customer.getUsername());
        order.setCustomerFullName(customer.getFirstName());
        order.setSubtotalAmount(subtotal);
        order.setFeeAmount(fee);
        order.setTotalAmount(total);
        order.setPaymentMethod(method);
        order.setDeliveryMode("EXTERNAL_API");
        order.setOrderType("BUFF_TOKEN");
        order.setBuffOrdersText(buffOrdersText.trim());
        order.setBuffTotalBillions(totalBillions);
        order.setExpectedSupplierCost(expectedSupplierCostVnd);
        order.setStatus("PENDING");
        order.setDiscountAmount(BigDecimal.ZERO);

        order = orderRepository.saveAndFlush(order);

        if ("WALLET".equalsIgnoreCase(method)) {
            boolean success = walletService.purchase(telegramId, total, order);
            if (!success) {
                throw new RuntimeException("Số dư ví không đủ để thanh toán");
            }
            OrderService.ConfirmPaymentResult confirmResult = orderService.confirmPayment(order.getOrderCode());
            if (confirmResult == OrderService.ConfirmPaymentResult.REVIEW_REQUIRED) {
                log.warn("Wallet buff payment processed but requires review: orderCode={}", order.getOrderCode());
            }
        }

        return order;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderTable processRenewalCheckoutInTransaction(Long telegramId,
                                                          Long productId,
                                                          String email,
                                                          String remoteOrderId,
                                                          int months,
                                                          BigDecimal expectedSupplierCostVnd,
                                                          BigDecimal sellSubtotalVnd,
                                                          String paymentMethod,
                                                          String checkoutRequestId) {
        if (months != 1 && months != 3 && months != 6) {
            throw new IllegalArgumentException("Chỉ hỗ trợ gia hạn 1, 3 hoặc 6 tháng");
        }
        if ((email == null || email.isBlank()) && (remoteOrderId == null || remoteOrderId.isBlank())) {
            throw new IllegalArgumentException("Thiếu email hoặc mã đơn cần gia hạn");
        }
        if (sellSubtotalVnd == null || sellSubtotalVnd.signum() <= 0) {
            throw new IllegalArgumentException("Giá gia hạn phải lớn hơn 0");
        }
        if (checkoutRequestId == null || checkoutRequestId.trim().isEmpty()) {
            throw new IllegalArgumentException("Missing checkoutRequestId");
        }
        String method = paymentMethod != null ? paymentMethod.toUpperCase() : "BANK_TRANSFER";
        if (!ALLOWED_METHODS.contains(method)) {
            throw new IllegalArgumentException("Phương thức thanh toán không hợp lệ: " + paymentMethod);
        }

        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy sản phẩm liên kết nguồn gia hạn"));

        TelegramCustomer customer = customerRepository.findByTelegramIdForUpdate(telegramId)
                .orElseGet(() -> {
                    TelegramCustomer newCustomer = TelegramCustomer.builder()
                            .telegramId(telegramId)
                            .isDeleted(false)
                            .totalOrders(0)
                            .totalSpent(BigDecimal.ZERO)
                            .build();
                    return customerRepository.save(newCustomer);
                });

        BigDecimal subtotal = sellSubtotalVnd.setScale(0, RoundingMode.CEILING);
        BigDecimal fee = BigDecimal.ZERO;
        PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);

        if ("BANK_TRANSFER".equalsIgnoreCase(method)) {
            if (config != null && config.getBankFeeAmount() != null && config.getBankFeeAmount().signum() > 0) {
                if ("FIXED".equalsIgnoreCase(config.getBankFeeType())) {
                    fee = config.getBankFeeAmount().setScale(0, RoundingMode.CEILING);
                } else if ("PERCENT".equalsIgnoreCase(config.getBankFeeType())) {
                    fee = subtotal.multiply(config.getBankFeeAmount()).divide(BigDecimal.valueOf(100), 0, RoundingMode.CEILING);
                }
            }
            int maxPending = (config != null && config.getMaxPendingOrdersPerCustomer() != null)
                    ? config.getMaxPendingOrdersPerCustomer() : 0;
            if (maxPending > 0) {
                long pendingCount = orderRepository.countByCustomerTelegramIdAndStatus(telegramId, "PENDING");
                if (pendingCount >= maxPending) {
                    throw new BusinessException("Bạn đang có " + pendingCount + " đơn chờ thanh toán (tối đa " + maxPending
                            + " đơn). Vui lòng thanh toán hoặc hủy bớt đơn cũ trước khi tạo đơn mới.");
                }
            }
        }

        BigDecimal total = subtotal.add(fee);
        OrderTable order = new OrderTable();
        order.setOrderCode("REN_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        order.setCheckoutRequestId(checkoutRequestId.trim());
        order.setCustomer(customer);
        order.setCustomerTelegramId(telegramId);
        order.setCustomerUsername(customer.getUsername());
        order.setCustomerFullName(customer.getFirstName());
        order.setSubtotalAmount(subtotal);
        order.setFeeAmount(fee);
        order.setTotalAmount(total);
        order.setDiscountAmount(BigDecimal.ZERO);
        order.setPaymentMethod(method);
        order.setDeliveryMode("EXTERNAL_API");
        order.setOrderType("QUANGTRUC_RENEW");
        order.setInviteEmails(email != null ? email.trim().toLowerCase() : null);
        order.setRenewTargetOrderRef(remoteOrderId != null ? remoteOrderId.trim() : null);
        order.setRenewMonths(months);
        order.setExpectedSupplierCost(expectedSupplierCostVnd);
        order.setStatus("PENDING");

        order = orderRepository.saveAndFlush(order);

        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setProduct(product);
        item.setQuantity(months);
        item.setUnitPrice(product.getPrice() != null
                ? product.getPrice()
                : subtotal.divide(BigDecimal.valueOf(months), 0, RoundingMode.CEILING));
        item.setSubtotal(subtotal);
        item = orderItemRepository.saveAndFlush(item);
        order.setItems(List.of(item));

        if ("WALLET".equalsIgnoreCase(method)) {
            boolean success = walletService.purchase(telegramId, total, order);
            if (!success) {
                throw new RuntimeException("Số dư ví không đủ để thanh toán");
            }
            OrderService.ConfirmPaymentResult confirmResult = orderService.confirmPayment(order.getOrderCode());
            if (confirmResult == OrderService.ConfirmPaymentResult.REVIEW_REQUIRED) {
                log.warn("Wallet renewal payment processed but requires review: orderCode={}", order.getOrderCode());
            }
        }

        return order;
    }
}
