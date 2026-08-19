package com.botshop.product.service;

import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.notification.event.AdminNotificationEvent;
import com.botshop.product.dto.ProductDto;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProductServiceNotificationTest {

    @Mock
    private ProductRepository productRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private com.botshop.order.repository.OrderItemRepository orderItemRepository;
    @Mock
    private com.botshop.account.repository.AccountRepository accountRepository;
    @Mock
    private com.botshop.payment.repository.PaymentConfigRepository paymentConfigRepository;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private ProductService productService;

    @Test
    @DisplayName("Tạo sản phẩm thành công -> Publish AdminNotificationEvent với type PRODUCT và đúng referenceId")
    void createProduct_success_shouldPublishNotificationEvent() {
        ProductDto dto = new ProductDto();
        dto.setName("Netflix Premium 1 Tháng");
        dto.setSlug("netflix-premium-1-thang");
        dto.setPrice(new BigDecimal("120000"));
        dto.setDeliveryMode("AUTO");
        dto.setCategoryId(1L);

        Category category = new Category();
        category.setId(1L);
        category.setName("Tài khoản");

        when(productRepository.existsBySlug("netflix-premium-1-thang")).thenReturn(false);
        when(categoryRepository.findById(1L)).thenReturn(Optional.of(category));
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> {
            Product p = invocation.getArgument(0);
            p.setId(99L);
            return p;
        });

        ProductDto result = productService.createProduct(dto);

        assertNotNull(result);
        assertEquals(99L, result.getId());

        ArgumentCaptor<AdminNotificationEvent> eventCaptor = ArgumentCaptor.forClass(AdminNotificationEvent.class);
        verify(eventPublisher, times(1)).publishEvent(eventCaptor.capture());

        AdminNotificationEvent event = eventCaptor.getValue();
        assertEquals("Sản phẩm mới", event.title());
        assertEquals("PRODUCT", event.type());
        assertEquals("99", event.referenceId());
        assertTrue(event.message().contains("Netflix Premium 1 Tháng"));
        assertTrue(event.message().contains("120.000đ"));
    }

    @Test
    @DisplayName("Trùng slug khi tạo sản phẩm -> Ném BusinessException và không publish event")
    void createProduct_duplicateSlug_shouldNotPublishEvent() {
        ProductDto dto = new ProductDto();
        dto.setName("Netflix Premium");
        dto.setSlug("netflix-premium");

        when(productRepository.existsBySlug("netflix-premium")).thenReturn(true);

        assertThrows(BusinessException.class, () -> productService.createProduct(dto));
        verify(eventPublisher, never()).publishEvent(any());
    }
}
