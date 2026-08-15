package com.botshop.account.service;

import com.botshop.account.specification.AccountSpecification;
import com.botshop.account.dto.AccountBulkImportRequest;
import com.botshop.account.dto.AccountDto;
import com.botshop.account.entity.Account;
import com.botshop.product.entity.Product;
import com.botshop.account.repository.AccountRepository;
import com.botshop.product.repository.ProductRepository;
import com.botshop.common.exception.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import com.botshop.common.dto.PageResponse;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class AccountService {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private ProductRepository productRepository;

    @Transactional(readOnly = true)
    public PageResponse<AccountDto> getAccounts(String keyword, Long productId, String status, int page, int size) {
        Specification<Account> spec = Specification.where(AccountSpecification.searchByKeyword(keyword))
                .and(AccountSpecification.filterByProduct(productId))
                .and(AccountSpecification.filterByStatus(status));
                
        Pageable pageable = PageRequest.of(page, size);
        Page<Account> accountPage = accountRepository.findAll(spec, pageable);
        
        PageResponse<AccountDto> response = new PageResponse<>();
        response.setContent(accountPage.getContent().stream().map(this::mapToDto).collect(Collectors.toList()));
        response.setPageNumber(accountPage.getNumber());
        response.setPageSize(accountPage.getSize());
        response.setTotalElements(accountPage.getTotalElements());
        response.setTotalPages(accountPage.getTotalPages());
        response.setLast(accountPage.isLast());
        
        return response;
    }
    
    @Transactional(readOnly = true)
    public List<AccountDto> getAccountsByProductId(Long productId, String status) {
        return accountRepository.findByProductIdAndStatus(productId, status)
                .stream().map(this::mapToDto).collect(Collectors.toList());
    }

    @Transactional
    public AccountDto addSingleAccount(AccountDto accountDto) {
        Product product = productRepository.findById(accountDto.getProductId())
                .orElseThrow(() -> new ResourceNotFoundException("Product not found"));

        Account account = Account.builder()
                .product(product)
                .accountData(accountDto.getAccountData())
                .status("AVAILABLE")
                .importSource("MANUAL")
                .build();

        account = accountRepository.save(account);
        updateProductStock(product);
        return mapToDto(account);
    }

    @Transactional
    public int addBulkAccounts(AccountBulkImportRequest request) {
        Product product = productRepository.findById(request.getProductId())
                .orElseThrow(() -> new ResourceNotFoundException("Product not found"));

        List<Account> accounts = request.getAccountDataList().stream()
                .filter(data -> data != null && !data.isEmpty())
                .map(data -> Account.builder()
                        .product(product)
                        .accountData(data)
                        .status("AVAILABLE")
                        .importSource("TEXT")
                        .build())
                .collect(Collectors.toList());

        accountRepository.saveAll(accounts);
        updateProductStock(product);
        return accounts.size();
    }

    @Transactional
    public void deleteAccount(Long id) {
        Account account = accountRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        Product product = account.getProduct();
        accountRepository.delete(account);
        updateProductStock(product);
    }
    
    public void updateProductStock(Product product) {
        int count = accountRepository.findByProductIdAndStatus(product.getId(), "AVAILABLE").size();
        product.setStockCount(count);
        productRepository.save(product);
    }

    private AccountDto mapToDto(Account account) {
        if (account == null) return null;
        AccountDto dto = new AccountDto();
        dto.setId(account.getId());
        if (account.getProduct() != null) {
            dto.setProductId(account.getProduct().getId());
        }
        dto.setAccountData(account.getAccountData());
        dto.setStatus(account.getStatus());
        dto.setImportSource(account.getImportSource());
        if (account.getOrderItem() != null && account.getOrderItem().getOrder() != null) {
            dto.setOrderCode(account.getOrderItem().getOrder().getOrderCode());
        }
        dto.setSoldAt(account.getSoldAt());
        return dto;
    }
}


