package com.botshop.order.service;

import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class CheckoutFacade {

    private final CheckoutProcessor processor;
    private final OrderRepository orderRepository;

    // Không @Transactional ở Facade để bắt lỗi trùng checkout_request_id sau rollback an toàn
    public OrderTable checkout(Long telegramId, Long productId, int quantity, String paymentMethod, String checkoutRequestId) {
        return checkout(telegramId, productId, quantity, paymentMethod, checkoutRequestId, null);
    }

    public OrderTable checkout(Long telegramId, Long productId, int quantity, String paymentMethod, String checkoutRequestId, String voucherCode) {
        return checkoutOnce(telegramId, productId, quantity, paymentMethod, checkoutRequestId, voucherCode).order();
    }

    // duplicate=true: request trùng checkoutRequestId (double-tap / retry) -> đơn đã do lượt xử lý khác tạo,
    // caller không được gửi QR / thông báo lần nữa
    public record CheckoutResult(OrderTable order, boolean duplicate) {}

    public CheckoutResult checkoutOnce(Long telegramId, Long productId, int quantity, String paymentMethod, String checkoutRequestId, String voucherCode) {
        return checkoutOnce(telegramId, productId, quantity, paymentMethod, checkoutRequestId, voucherCode, null);
    }

    public CheckoutResult checkoutOnce(Long telegramId, Long productId, int quantity, String paymentMethod, String checkoutRequestId, String voucherCode, String inviteEmails) {
        try {
            OrderTable created = (inviteEmails == null || inviteEmails.isBlank())
                    ? processor.processCheckoutInTransaction(telegramId, productId, quantity, paymentMethod, checkoutRequestId, voucherCode)
                    : processor.processCheckoutInTransaction(telegramId, productId, quantity, paymentMethod, checkoutRequestId, voucherCode, inviteEmails);
            return new CheckoutResult(created, false);
        } catch (DataIntegrityViolationException ex) {
            if (checkoutRequestId != null) {
                OrderTable existingOrder = orderRepository.findByCheckoutRequestId(checkoutRequestId.trim()).orElse(null);
                if (existingOrder != null) {
                    log.info("Duplicate checkout request caught safely: checkoutRequestId={}, returning existing order {}",
                            checkoutRequestId, existingOrder.getOrderCode());
                    return new CheckoutResult(existingOrder, true);
                }
            }
            throw ex;
        }
    }

    public CheckoutResult checkoutRenewalOnce(Long telegramId,
                                              Long productId,
                                              String email,
                                              String remoteOrderId,
                                              int months,
                                              java.math.BigDecimal expectedSupplierCostVnd,
                                              java.math.BigDecimal sellSubtotalVnd,
                                              String paymentMethod,
                                              String checkoutRequestId) {
        try {
            return new CheckoutResult(
                    processor.processRenewalCheckoutInTransaction(telegramId, productId, email, remoteOrderId, months,
                            expectedSupplierCostVnd, sellSubtotalVnd, paymentMethod, checkoutRequestId),
                    false);
        } catch (DataIntegrityViolationException ex) {
            if (checkoutRequestId != null) {
                OrderTable existingOrder = orderRepository.findByCheckoutRequestId(checkoutRequestId.trim()).orElse(null);
                if (existingOrder != null) {
                    log.info("Duplicate renewal checkout caught safely: checkoutRequestId={}, returning existing order {}",
                            checkoutRequestId, existingOrder.getOrderCode());
                    return new CheckoutResult(existingOrder, true);
                }
            }
            throw ex;
        }
    }

    public CheckoutResult checkoutBuffOnce(Long telegramId,
                                           String buffOrdersText,
                                           int totalBillions,
                                           java.math.BigDecimal expectedSupplierCostVnd,
                                           java.math.BigDecimal sellSubtotalVnd,
                                           String paymentMethod,
                                           String checkoutRequestId) {
        try {
            return new CheckoutResult(
                    processor.processBuffCheckoutInTransaction(telegramId, buffOrdersText, totalBillions,
                            expectedSupplierCostVnd, sellSubtotalVnd, paymentMethod, checkoutRequestId),
                    false);
        } catch (DataIntegrityViolationException ex) {
            if (checkoutRequestId != null) {
                OrderTable existingOrder = orderRepository.findByCheckoutRequestId(checkoutRequestId.trim()).orElse(null);
                if (existingOrder != null) {
                    log.info("Duplicate buff checkout request caught safely: checkoutRequestId={}, returning existing order {}",
                            checkoutRequestId, existingOrder.getOrderCode());
                    return new CheckoutResult(existingOrder, true);
                }
            }
            throw ex;
        }
    }
}
