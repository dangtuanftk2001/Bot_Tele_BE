package com.botshop.account.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.order.entity.OrderItem;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AccountReservationService {

    private final AccountRepository accountRepository;

    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseReservedAccounts(List<OrderItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        for (OrderItem item : items) {
            List<Account> accounts = accountRepository.findByOrderItemIdAndStatusForUpdate(item.getId(), "RESERVED");
            for (Account account : accounts) {
                account.setStatus("AVAILABLE");
                account.setOrderItem(null);
            }
        }
    }
}
