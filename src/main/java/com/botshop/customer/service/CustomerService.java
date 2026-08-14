package com.botshop.customer.service;

import com.botshop.common.dto.PageResponse;
import com.botshop.customer.dto.TelegramCustomerDto;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.customer.specification.CustomerSpecification;
import com.botshop.wallet.repository.WalletRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerService {

    private final TelegramCustomerRepository customerRepository;
    private final WalletRepository walletRepository;

    @Transactional
    public TelegramCustomer saveOrUpdateCustomer(Long telegramId, String username, String firstName, String lastName) {
        if (telegramId == null) {
            return null;
        }
        return customerRepository.findByTelegramId(telegramId)
                .map(customer -> {
                    if (username != null && !username.isEmpty()) {
                        customer.setUsername(username);
                    }
                    if (firstName != null && !firstName.isEmpty()) {
                        customer.setFirstName(firstName);
                    }
                    if (lastName != null && !lastName.isEmpty()) {
                        customer.setLastName(lastName);
                    }
                    customer.setLastSeen(LocalDateTime.now());
                    if (Boolean.TRUE.equals(customer.getIsDeleted())) {
                        customer.setIsDeleted(false);
                        customer.setDeletedAt(null);
                    }
                    return customerRepository.save(customer);
                })
                .orElseGet(() -> {
                    TelegramCustomer newCustomer = TelegramCustomer.builder()
                            .telegramId(telegramId)
                            .username(username)
                            .firstName(firstName)
                            .lastName(lastName)
                            .totalOrders(0)
                            .totalSpent(java.math.BigDecimal.ZERO)
                            .isDeleted(false)
                            .build();
                    return customerRepository.save(newCustomer);
                });
    }

    @Transactional(readOnly = true)
    public PageResponse<TelegramCustomerDto> getCustomers(String keyword, Boolean isDeleted, int page, int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "lastSeen"));
        
        Specification<TelegramCustomer> spec = Specification.where(CustomerSpecification.searchByKeyword(keyword))
                .and(CustomerSpecification.filterByDeleted(isDeleted));

        Page<TelegramCustomer> customerPage = customerRepository.findAll(spec, pageable);
        Page<TelegramCustomerDto> dtoPage = customerPage.map(TelegramCustomerDto::fromEntity);
        return PageResponse.of(dtoPage);
    }

    @Transactional(readOnly = true)
    public TelegramCustomerDto getCustomerById(Long id) {
        TelegramCustomer customer = customerRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + id));
        return TelegramCustomerDto.fromEntity(customer);
    }

    @Transactional
    public void softDeleteCustomer(Long id) {
        TelegramCustomer customer = customerRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + id));
        customer.setIsDeleted(true);
        customer.setDeletedAt(LocalDateTime.now());
        customerRepository.save(customer);
        log.info("Soft deleted telegram customer ID: {}, TelegramID: {}", id, customer.getTelegramId());
    }

    @Transactional
    public void softDeleteCustomersBatch(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        List<TelegramCustomer> customers = customerRepository.findAllById(ids);
        LocalDateTime now = LocalDateTime.now();
        customers.forEach(c -> {
            c.setIsDeleted(true);
            c.setDeletedAt(now);
        });
        customerRepository.saveAll(customers);
        log.info("Batch soft deleted {} telegram customers", customers.size());
    }

    @Transactional
    public void restoreCustomer(Long id) {
        TelegramCustomer customer = customerRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + id));
        customer.setIsDeleted(false);
        customer.setDeletedAt(null);
        customerRepository.save(customer);
        log.info("Restored telegram customer ID: {}", id);
    }

    @Transactional
    public void restoreCustomersBatch(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        List<TelegramCustomer> customers = customerRepository.findAllById(ids);
        customers.forEach(c -> {
            c.setIsDeleted(false);
            c.setDeletedAt(null);
        });
        customerRepository.saveAll(customers);
        log.info("Batch restored {} telegram customers", customers.size());
    }

    @Transactional
    public void hardDeleteCustomer(Long id) {
        TelegramCustomer customer = customerRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + id));
        
        // Xóa wallet nếu có liên kết
        walletRepository.findByCustomerId(id).ifPresent(walletRepository::delete);
        
        customerRepository.delete(customer);
        log.warn("Hard deleted telegram customer ID: {}, TelegramID: {}", id, customer.getTelegramId());
    }
}
