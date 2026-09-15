package com.botshop.product.service;

import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.product.dto.ProductDto;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductServiceCategoryTest {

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
    private org.springframework.context.ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private ProductService productService;

    @BeforeEach
    void loginAsAdmin() {
        loginAs("ADMIN");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void loginAs(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role.toLowerCase(), null, List.of(new SimpleGrantedAuthority(role))));
    }

    private Category createCategory(Long id, String name, String slug) {
        Category cat = new Category();
        cat.setId(id);
        cat.setName(name);
        cat.setSlug(slug);
        cat.setIsActive(true);
        cat.setSortOrder(0);
        return cat;
    }

    private Product createProduct(Long id, String name, String slug, BigDecimal price, Category category) {
        Product p = new Product();
        p.setId(id);
        p.setName(name);
        p.setSlug(slug);
        p.setPrice(price);
        p.setCategory(category);
        p.setDeliveryMode("AUTO");
        p.setStockCount(0);
        p.setIsActive(true);
        return p;
    }

    @Test
    void createProduct_withNullCategoryId_shouldAssignDefaultCategory() {
        Category defaultCategory = createCategory(1L, "Sản phẩm khác", Category.DEFAULT_SLUG);

        when(productRepository.existsBySlug("test-prod")).thenReturn(false);
        when(categoryRepository.findBySlug(Category.DEFAULT_SLUG)).thenReturn(Optional.of(defaultCategory));
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> {
            Product p = invocation.getArgument(0);
            p.setId(100L);
            return p;
        });

        ProductDto dto = new ProductDto();
        dto.setName("Test Product");
        dto.setSlug("test-prod");
        dto.setPrice(BigDecimal.valueOf(50000));
        dto.setCategoryId(null);

        ProductDto result = productService.createProduct(dto);

        assertNotNull(result);
        assertEquals(1L, result.getCategoryId());

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).save(captor.capture());
        assertEquals("other", captor.getValue().getCategory().getSlug());
    }

    @Test
    void createProduct_withValidCategoryId_shouldAssignSpecificCategory() {
        Category specificCategory = createCategory(5L, "Netflix", "netflix");

        when(productRepository.existsBySlug("netflix-1m")).thenReturn(false);
        when(categoryRepository.findById(5L)).thenReturn(Optional.of(specificCategory));
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> {
            Product p = invocation.getArgument(0);
            p.setId(101L);
            return p;
        });

        ProductDto dto = new ProductDto();
        dto.setName("Netflix 1 Month");
        dto.setSlug("netflix-1m");
        dto.setPrice(BigDecimal.valueOf(65000));
        dto.setCategoryId(5L);

        ProductDto result = productService.createProduct(dto);

        assertNotNull(result);
        assertEquals(5L, result.getCategoryId());
    }

    @Test
    void createProduct_whenDefaultCategoryNotExists_shouldThrowBusinessException() {
        when(productRepository.existsBySlug("test-prod")).thenReturn(false);
        when(categoryRepository.findBySlug(Category.DEFAULT_SLUG)).thenReturn(Optional.empty());

        ProductDto dto = new ProductDto();
        dto.setName("Test Product");
        dto.setSlug("test-prod");
        dto.setPrice(BigDecimal.valueOf(50000));
        dto.setCategoryId(null);

        BusinessException ex = assertThrows(BusinessException.class, () -> productService.createProduct(dto));
        assertTrue(ex.getMessage().contains("Danh mục mặc định chưa được khởi tạo"));
        verify(productRepository, never()).save(any(Product.class));
    }

    @Test
    void updateProduct_withNullCategoryId_shouldFallbackToDefaultCategory() {
        Category oldCategory = createCategory(5L, "Netflix", "netflix");
        Category defaultCategory = createCategory(1L, "Sản phẩm khác", Category.DEFAULT_SLUG);

        Product existingProduct = createProduct(10L, "Netflix 1 Month", "netflix-1m", BigDecimal.valueOf(65000), oldCategory);

        when(productRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(existingProduct));
        when(categoryRepository.findBySlug(Category.DEFAULT_SLUG)).thenReturn(Optional.of(defaultCategory));
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ProductDto updateDto = new ProductDto();
        updateDto.setName("Netflix 1 Month (Other)");
        updateDto.setSlug("netflix-1m");
        updateDto.setPrice(BigDecimal.valueOf(60000));
        updateDto.setCategoryId(null); // Không chọn category -> fallback sang default

        ProductDto result = productService.updateProduct(10L, updateDto);

        assertNotNull(result);
        assertEquals(1L, result.getCategoryId());
        assertEquals(1L, existingProduct.getCategory().getId());
    }

    @Test
    void updateProduct_manualWithoutStockField_shouldLockRowAndKeepStock() {
        Category category = createCategory(5L, "Canva", "canva");
        Product existingProduct = createProduct(10L, "Canva Pro", "canva-pro", BigDecimal.valueOf(50000), category);
        existingProduct.setDeliveryMode("MANUAL");
        existingProduct.setStockCount(7);

        when(productRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(existingProduct));
        when(categoryRepository.findById(5L)).thenReturn(Optional.of(category));
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ProductDto updateDto = new ProductDto();
        updateDto.setName("Canva Pro (giá mới)");
        updateDto.setSlug("canva-pro");
        updateDto.setPrice(BigDecimal.valueOf(45000));
        updateDto.setCategoryId(5L);
        updateDto.setDeliveryMode("MANUAL");
        updateDto.setStockCount(null); // Admin không đụng ô tồn kho

        productService.updateProduct(10L, updateDto);

        verify(productRepository).findByIdForUpdate(10L);
        verify(productRepository, never()).findById(10L);
        verify(orderItemRepository, never()).existsActiveOrdersByProductId(any(), any());
        assertEquals(7, existingProduct.getStockCount());
    }

    private ProductDto sameAsExisting(Product p) {
        ProductDto dto = new ProductDto();
        dto.setName(p.getName());
        dto.setSlug(p.getSlug());
        dto.setPrice(p.getPrice());
        dto.setCategoryId(p.getCategory().getId());
        dto.setDeliveryMode(p.getDeliveryMode());
        return dto;
    }

    @Test
    void updateProduct_staffChangesPrice_shouldBeRejected() {
        loginAs("STAFF");
        Category category = createCategory(5L, "Canva", "canva");
        Product existingProduct = createProduct(10L, "Canva Pro", "canva-pro", BigDecimal.valueOf(50000), category);
        when(productRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(existingProduct));
        when(categoryRepository.findById(5L)).thenReturn(Optional.of(category));

        ProductDto updateDto = sameAsExisting(existingProduct);
        updateDto.setPrice(BigDecimal.valueOf(1000));

        BusinessException ex = assertThrows(BusinessException.class, () -> productService.updateProduct(10L, updateDto));
        assertTrue(ex.getMessage().contains("giá"));
        assertEquals(0, BigDecimal.valueOf(50000).compareTo(existingProduct.getPrice()));
        verify(productRepository, never()).save(any(Product.class));
    }

    @Test
    void updateProduct_staffChangesDeliveryMode_shouldBeRejected() {
        loginAs("STAFF");
        Category category = createCategory(5L, "Canva", "canva");
        Product existingProduct = createProduct(10L, "Canva Pro", "canva-pro", BigDecimal.valueOf(50000), category);
        when(productRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(existingProduct));
        when(categoryRepository.findById(5L)).thenReturn(Optional.of(category));

        ProductDto updateDto = sameAsExisting(existingProduct);
        updateDto.setDeliveryMode("MANUAL");

        assertThrows(BusinessException.class, () -> productService.updateProduct(10L, updateDto));
        assertEquals("AUTO", existingProduct.getDeliveryMode());
    }

    @Test
    void updateProduct_staffActivatesProduct_shouldBeRejected() {
        loginAs("STAFF");
        Category category = createCategory(5L, "Canva", "canva");
        Product existingProduct = createProduct(10L, "Canva Pro", "canva-pro", BigDecimal.valueOf(50000), category);
        existingProduct.setIsActive(false);
        when(productRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(existingProduct));
        when(categoryRepository.findById(5L)).thenReturn(Optional.of(category));

        ProductDto updateDto = sameAsExisting(existingProduct);
        updateDto.setIsActive(true);

        assertThrows(BusinessException.class, () -> productService.updateProduct(10L, updateDto));
        assertEquals(false, existingProduct.getIsActive());
    }
}
