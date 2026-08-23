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
        try {
            return processor.processCheckoutInTransaction(telegramId, productId, quantity, paymentMethod, checkoutRequestId, voucherCode);
        } catch (DataIntegrityViolationException ex) {
            if (checkoutRequestId != null) {
                OrderTable existingOrder = orderRepository.findByCheckoutRequestId(checkoutRequestId.trim()).orElse(null);
                if (existingOrder != null) {
                    log.info("Duplicate checkout request caught safely: checkoutRequestId={}, returning existing order {}",
                            checkoutRequestId, existingOrder.getOrderCode());
                    return existingOrder;
                }
            }
            throw ex;
        }
    }
}
