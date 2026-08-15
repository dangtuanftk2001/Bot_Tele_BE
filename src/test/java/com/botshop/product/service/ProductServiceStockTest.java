package com.botshop.product.service;

import com.botshop.account.repository.AccountRepository;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductServiceStockTest {

    @Mock ProductRepository productRepository;
    @Mock CategoryRepository categoryRepository;
    @Mock OrderItemRepository orderItemRepository;
    @Mock PaymentConfigRepository paymentConfigRepository;
    @Mock AccountRepository accountRepository;

    @InjectMocks ProductService productService;

    @Test
    void autoStockComesFromAvailableAccountsOnly() {
        Product product = new Product();
        product.setId(10L);
        product.setDeliveryMode("AUTO");
        product.setStockCount(999);
        when(accountRepository.countByProductIdAndStatus(10L, "AVAILABLE")).thenReturn(3L);

        assertEquals(3, productService.getAvailableStock(product));
    }

    @Test
    void manualStockComesFromAtomicProductCounter() {
        Product product = new Product();
        product.setId(11L);
        product.setDeliveryMode("MANUAL");
        product.setStockCount(7);

        assertEquals(7, productService.getAvailableStock(product));
        verify(accountRepository, never()).countByProductIdAndStatus(11L, "AVAILABLE");
    }

    @Test
    void negativeManualStockIsNeverExposed() {
        Product product = new Product();
        product.setDeliveryMode("MANUAL");
        product.setStockCount(-1);

        assertEquals(0, productService.getAvailableStock(product));
    }
}
