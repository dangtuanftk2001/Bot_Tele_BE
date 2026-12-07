package com.botshop.product.service;

import com.botshop.account.dto.AccountDto;
import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.account.service.AccountService;
import com.botshop.bot.BroadcastService;
import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.product.dto.ProductDto;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SharedAutoStockPoolTest {

    @Mock ProductRepository productRepository;
    @Mock CategoryRepository categoryRepository;
    @Mock OrderItemRepository orderItemRepository;
    @Mock PaymentConfigRepository paymentConfigRepository;
    @Mock AccountRepository accountRepository;
    @Mock ApplicationEventPublisher eventPublisher;
    @Mock BroadcastService broadcastService;
    @Mock StepUpAuthService stepUpAuthService;

    @InjectMocks ProductService productService;

    @Test
    void linkedAutoProductReadsAvailableAndReservedStockFromRootWarehouse() {
        Product linked = Product.builder()
                .id(20L)
                .deliveryMode("AUTO")
                .sharedStockProductId(10L)
                .stockCount(0)
                .build();

        when(accountRepository.countByProductIdAndStatus(10L, "AVAILABLE")).thenReturn(8L);
        when(accountRepository.countByProductIdAndStatus(10L, "RESERVED")).thenReturn(2L);

        assertEquals(8, productService.getAvailableStock(linked));
        assertEquals(2, productService.getReservedStock(linked));
        verify(accountRepository, never()).countByProductIdAndStatus(20L, "AVAILABLE");
    }

    @Test
    void createProductRejectsChainedSharedStockOrNonAutoTarget() {
        Category cat = new Category();
        cat.setId(1L);

        ProductDto dto = new ProductDto();
        dto.setCategoryId(1L);
        dto.setName("ChatGPT BH Full");
        dto.setSlug("chatgpt-bh-full");
        dto.setPrice(new BigDecimal("150000"));
        dto.setDeliveryMode("AUTO");
        dto.setSharedStockProductId(15L);

        when(productRepository.existsBySlug("chatgpt-bh-full")).thenReturn(false);
        when(categoryRepository.findById(1L)).thenReturn(Optional.of(cat));

        Product alreadyLinked = Product.builder()
                .id(15L).name("Child").deliveryMode("AUTO").sharedStockProductId(10L).build();
        when(productRepository.findById(15L)).thenReturn(Optional.of(alreadyLinked));
        assertThrows(BusinessException.class, () -> productService.createProduct(dto));

        Product manualTarget = Product.builder()
                .id(15L).name("Manual").deliveryMode("MANUAL").build();
        when(productRepository.findById(15L)).thenReturn(Optional.of(manualTarget));
        assertThrows(BusinessException.class, () -> productService.createProduct(dto));
    }

    @Test
    void updateProductRejectsSharedStockWhenOwnAccountsExist() {
        try {
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken("admin", "pw", List.of(new SimpleGrantedAuthority("ADMIN"))));

            Category cat = new Category();
            cat.setId(1L);
            Product existing = Product.builder()
                    .id(20L).category(cat).name("SP B").slug("sp-b").deliveryMode("AUTO").price(new BigDecimal("100000")).build();
            Product root = Product.builder()
                    .id(10L).category(cat).name("SP A").slug("sp-a").deliveryMode("AUTO").build();

            ProductDto req = new ProductDto();
            req.setCategoryId(1L);
            req.setName("SP B");
            req.setSlug("sp-b");
            req.setPrice(new BigDecimal("100000"));
            req.setDeliveryMode("AUTO");
            req.setSharedStockProductId(10L);

            when(productRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(existing));
            when(categoryRepository.findById(1L)).thenReturn(Optional.of(cat));
            when(productRepository.findById(10L)).thenReturn(Optional.of(root));
            when(productRepository.existsBySharedStockProductId(20L)).thenReturn(false);
            when(accountRepository.countByProductIdAndStatus(20L, "AVAILABLE")).thenReturn(3L);

            assertThrows(BusinessException.class, () -> productService.updateProduct(20L, req));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void accountServiceRoutesImportToRootWarehouseAndSyncsLinkedProducts() {
        AccountService accountService = new AccountService(
                accountRepository, productRepository, eventPublisher, broadcastService, stepUpAuthService);

        Product root = Product.builder().id(10L).name("ChatGPT BH 24h").deliveryMode("AUTO").stockCount(0).build();
        Product linked = Product.builder().id(20L).name("ChatGPT BH Full").deliveryMode("AUTO").sharedStockProductId(10L).stockCount(0).build();

        when(productRepository.findById(20L)).thenReturn(Optional.of(linked));
        when(productRepository.findById(10L)).thenReturn(Optional.of(root));
        when(accountRepository.existsByProductIdAndCredentialFingerprint(eq(10L), anyString())).thenReturn(false);
        when(accountRepository.save(any(Account.class))).thenAnswer(inv -> {
            Account a = inv.getArgument(0);
            a.setId(99L);
            return a;
        });
        when(accountRepository.countByProductIdAndStatus(10L, "AVAILABLE")).thenReturn(1L);
        when(productRepository.findBySharedStockProductId(10L)).thenReturn(List.of(linked));

        AccountDto dto = new AccountDto();
        dto.setProductId(20L);
        dto.setAccountData(List.of("acc@test.com", "pw123"));

        accountService.addSingleAccount(dto);

        ArgumentCaptor<Account> savedAcc = ArgumentCaptor.forClass(Account.class);
        verify(accountRepository).save(savedAcc.capture());
        assertEquals(10L, savedAcc.getValue().getProduct().getId());
        assertEquals(1, root.getStockCount());
        assertEquals(1, linked.getStockCount());
        verify(productRepository).saveAll(List.of(linked));
    }
}
