package com.botshop.account.service;

import com.botshop.account.dto.AccountBulkImportRequest;
import com.botshop.account.dto.AccountDto;
import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.bot.BroadcastService;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountServiceCostPriceTest {

    @Mock private AccountRepository accountRepository;
    @Mock private ProductRepository productRepository;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private BroadcastService broadcastService;
    @Mock private StepUpAuthService stepUpAuthService;

    private AccountService accountService;

    @BeforeEach
    void setUp() {
        accountService = new AccountService(
                accountRepository,
                productRepository,
                eventPublisher,
                broadcastService,
                stepUpAuthService
        );
    }

    @Test
    void addSingleAccountInheritsProductDefaultCostWhenBlank() {
        Product product = Product.builder()
                .id(1L)
                .name("Netflix 1M")
                .deliveryMode("AUTO")
                .costPrice(new BigDecimal("45000"))
                .build();
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        when(accountRepository.existsByProductIdAndCredentialFingerprint(eq(1L), any())).thenReturn(false);
        when(accountRepository.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));
        when(accountRepository.countByProductIdAndStatus(1L, "AVAILABLE")).thenReturn(1L);

        AccountDto dto = new AccountDto();
        dto.setProductId(1L);
        dto.setAccountData(List.of("user@test.com", "secret"));
        dto.setCostPrice(null);

        AccountDto result = accountService.addSingleAccount(dto);

        assertEquals(0, new BigDecimal("45000").compareTo(result.getCostPrice()));
    }

    @Test
    void addSingleAccountOverridesProductDefaultCostWhenProvided() {
        Product product = Product.builder()
                .id(1L)
                .name("Netflix 1M")
                .deliveryMode("AUTO")
                .costPrice(new BigDecimal("45000"))
                .build();
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        when(accountRepository.existsByProductIdAndCredentialFingerprint(eq(1L), any())).thenReturn(false);
        when(accountRepository.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));
        when(accountRepository.countByProductIdAndStatus(1L, "AVAILABLE")).thenReturn(1L);

        AccountDto dto = new AccountDto();
        dto.setProductId(1L);
        dto.setAccountData(List.of("user2@test.com", "secret2"));
        dto.setCostPrice(new BigDecimal("38000"));

        AccountDto result = accountService.addSingleAccount(dto);

        assertEquals(0, new BigDecimal("38000").compareTo(result.getCostPrice()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void addBulkAccountsAppliesOverrideCostOrFallsBackToProductCost() {
        Product product = Product.builder()
                .id(2L)
                .name("Spotify")
                .deliveryMode("AUTO")
                .costPrice(new BigDecimal("25000"))
                .build();
        when(productRepository.findById(2L)).thenReturn(Optional.of(product));
        when(accountRepository.findExistingFingerprints(eq(2L), anyList())).thenReturn(List.of());
        when(accountRepository.countByProductIdAndStatus(2L, "AVAILABLE")).thenReturn(2L);

        AccountBulkImportRequest req = new AccountBulkImportRequest();
        req.setProductId(2L);
        req.setCostPrice(new BigDecimal("20000"));
        req.setAccountDataList(List.of(
                List.of("a@test.com", "p1"),
                List.of("b@test.com", "p2")
        ));

        int added = accountService.addBulkAccounts(req);
        assertEquals(2, added);

        ArgumentCaptor<List<Account>> captor = ArgumentCaptor.forClass(List.class);
        verify(accountRepository).saveAll(captor.capture());
        List<Account> saved = captor.getValue();
        assertEquals(2, saved.size());
        assertEquals(0, new BigDecimal("20000").compareTo(saved.get(0).getCostPrice()));
        assertEquals(0, new BigDecimal("20000").compareTo(saved.get(1).getCostPrice()));
    }
}
