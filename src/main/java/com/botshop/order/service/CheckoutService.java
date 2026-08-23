package com.botshop.order.service;

import com.botshop.order.entity.OrderTable;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CheckoutService {

    private final CheckoutFacade checkoutFacade;

    public OrderTable checkout(Long telegramId, Long productId, int quantity, String paymentMethod, String checkoutRequestId) {
        return checkoutFacade.checkout(telegramId, productId, quantity, paymentMethod, checkoutRequestId);
    }

    public OrderTable checkout(Long telegramId, Long productId, int quantity, String paymentMethod, String checkoutRequestId, String voucherCode) {
        return checkoutFacade.checkout(telegramId, productId, quantity, paymentMethod, checkoutRequestId, voucherCode);
    }
}
