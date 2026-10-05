package com.botshop.account.service;

import com.botshop.account.dto.AccountBulkDeleteResponse;
import com.botshop.account.entity.Account;
import com.botshop.account.exception.AccountBulkDeleteConflictException;
import com.botshop.account.repository.AccountRepository;
import com.botshop.bot.BroadcastService;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountServiceBulkDeleteTest {

    @Mock
    private AccountRepository accountRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private BroadcastService broadcastService;
    @Mock
    private StepUpAuthService stepUpAuthService;

    @InjectMocks
    private AccountService accountService;

    @Test
    void deleteAccountsBulk_whenAllAccountsAvailable_deletesAndAudits() {
        Product product = Product.builder().id(10L).deliveryMode("AUTO").build();
        Account first = Account.builder().id(1L).product(product).status("AVAILABLE").build();
        Account second = Account.builder().id(2L).product(product).status("AVAILABLE").build();

        when(accountRepository.findAllByIdsForUpdate(any())).thenReturn(List.of(first, second));
        when(productRepository.findAllById(any())).thenReturn(List.of(product));
        when(accountRepository.countByProductIdAndStatus(10L, "AVAILABLE")).thenReturn(0L);

        AccountBulkDeleteResponse response = accountService.deleteAccountsBulk(List.of(1L, 2L), "admin");

        assertEquals(2, response.getDeletedCount());
        assertEquals(List.of(1L, 2L), response.getDeletedIds());
        verify(accountRepository).deleteAll(List.of(first, second));
        verify(accountRepository).flush();
        verify(stepUpAuthService).audit(eq("admin"), eq("BULK_DELETE_ACCOUNTS"), eq("1,2"), any());
    }

    @Test
    void deleteAccountsBulk_whenOneAccountIsReserved_rejectsEntireBatch() {
        Product product = Product.builder().id(10L).deliveryMode("AUTO").build();
        Account available = Account.builder().id(1L).product(product).status("AVAILABLE").build();
        Account reserved = Account.builder().id(2L).product(product).status("RESERVED").build();

        when(accountRepository.findAllByIdsForUpdate(any())).thenReturn(List.of(available, reserved));

        AccountBulkDeleteConflictException exception = assertThrows(
                AccountBulkDeleteConflictException.class,
                () -> accountService.deleteAccountsBulk(List.of(1L, 2L), "admin")
        );

        assertEquals(List.of(), exception.getMissingIds());
        assertEquals(1, exception.getConflicts().size());
        assertEquals(2L, exception.getConflicts().get(0).getId());
        verify(accountRepository, never()).deleteAll(any());
        verify(stepUpAuthService, never()).audit(any(), any(), any(), any());
    }
}
