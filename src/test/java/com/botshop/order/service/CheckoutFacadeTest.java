package com.botshop.order.service;

import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutFacadeTest {

    @Mock private CheckoutProcessor processor;
    @Mock private OrderRepository orderRepository;

    @InjectMocks
    private CheckoutFacade facade;

    @Test
    @DisplayName("Checkout mới: duplicate=false")
    void newCheckout_shouldNotBeDuplicate() {
        OrderTable order = OrderTable.builder().orderCode("ORD_1").build();
        when(processor.processCheckoutInTransaction(1L, 2L, 1, "WALLET", "CHK_1_n", null)).thenReturn(order);

        CheckoutFacade.CheckoutResult result = facade.checkoutOnce(1L, 2L, 1, "WALLET", "CHK_1_n", null);

        assertFalse(result.duplicate());
        assertSame(order, result.order());
    }

    @Test
    @DisplayName("Trùng checkoutRequestId: trả đơn đã có với duplicate=true")
    void duplicateCheckoutRequest_shouldReturnExistingOrderAsDuplicate() {
        OrderTable existing = OrderTable.builder().orderCode("ORD_1").build();
        when(processor.processCheckoutInTransaction(anyLong(), anyLong(), anyInt(), anyString(), anyString(), any()))
                .thenThrow(new DataIntegrityViolationException("uk_order_checkout_request"));
        when(orderRepository.findByCheckoutRequestId("CHK_1_n")).thenReturn(Optional.of(existing));

        CheckoutFacade.CheckoutResult result = facade.checkoutOnce(1L, 2L, 1, "WALLET", "CHK_1_n", null);

        assertTrue(result.duplicate());
        assertSame(existing, result.order());
    }
}
