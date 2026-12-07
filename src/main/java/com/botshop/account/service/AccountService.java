package com.botshop.account.service;

import com.botshop.account.dto.AccountBulkImportRequest;
import com.botshop.account.dto.AccountBulkDeleteResponse;
import com.botshop.account.dto.AccountDeleteConflictDto;
import com.botshop.account.dto.AccountDto;
import com.botshop.account.entity.Account;
import com.botshop.account.exception.AccountBulkDeleteConflictException;
import com.botshop.account.repository.AccountRepository;
import com.botshop.account.specification.AccountSpecification;
import com.botshop.account.util.CredentialMasker;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.common.dto.PageResponse;
import com.botshop.common.exception.ResourceNotFoundException;
import com.botshop.common.exception.BusinessException;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class AccountService {

    private final AccountRepository accountRepository;
    private final ProductRepository productRepository;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;
    private final com.botshop.bot.BroadcastService broadcastService;
    private final StepUpAuthService stepUpAuthService;

    public AccountService(AccountRepository accountRepository,
                          ProductRepository productRepository,
                          org.springframework.context.ApplicationEventPublisher eventPublisher,
                          com.botshop.bot.BroadcastService broadcastService,
                          StepUpAuthService stepUpAuthService) {
        this.accountRepository = accountRepository;
        this.productRepository = productRepository;
        this.eventPublisher = eventPublisher;
        this.broadcastService = broadcastService;
        this.stepUpAuthService = stepUpAuthService;
    }

    public static String calculateFingerprint(List<String> data) {
        if (data == null || data.isEmpty()) return null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            // Length-prefix every normalized field so values containing separators cannot collide.
            for (String value : data) {
                byte[] bytes = (value != null ? value.trim() : "").getBytes(StandardCharsets.UTF_8);
                md.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                md.update(bytes);
            }
            byte[] hash = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException("Lỗi tính mã băm tài khoản", e);
        }
    }

    // revealSecrets=false (STAFF): chỉ giữ cột đầu để nhận diện, tránh chép được credential của kho
    @Transactional(readOnly = true)
    public PageResponse<AccountDto> getAccounts(Long productId, String status, String keyword, int page, int size, boolean revealSecrets) {
        Long effectiveProductId = productId != null
                ? productRepository.findById(productId).map(Product::resolveWarehouseProductId).orElse(productId)
                : null;
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Specification<Account> spec = Specification.where(AccountSpecification.hasProductId(effectiveProductId))
                .and(AccountSpecification.hasStatus(status))
                .and(AccountSpecification.searchKeyword(keyword));

        Page<Account> accountPage = accountRepository.findAll(spec, pageable);
        PageResponse<AccountDto> response = new PageResponse<>();
        response.setContent(accountPage.getContent().stream().map(acc -> mapToDto(acc, revealSecrets)).collect(Collectors.toList()));
        response.setPageNumber(accountPage.getNumber());
        response.setPageSize(accountPage.getSize());
        response.setTotalElements(accountPage.getTotalElements());
        response.setTotalPages(accountPage.getTotalPages());
        response.setLast(accountPage.isLast());
        return response;
    }

    @Transactional(readOnly = true)
    public PageResponse<AccountDto> getAccounts(String keyword, Long productId, String status, int page, int size, boolean revealSecrets) {
        return getAccounts(productId, status, keyword, page, size, revealSecrets);
    }

    @Transactional(readOnly = true)
    public List<AccountDto> getAccountsByProductId(Long productId, String status) {
        return accountRepository.findByProductIdAndStatus(productId, status)
                .stream().map(acc -> mapToDto(acc, true)).collect(Collectors.toList());
    }

    public Product resolveWarehouseProduct(Product product) {
        if (product != null && "AUTO".equalsIgnoreCase(product.getDeliveryMode())
                && product.getSharedStockProductId() != null) {
            return productRepository.findById(product.getSharedStockProductId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Không tìm thấy sản phẩm kho gốc #" + product.getSharedStockProductId()));
        }
        return product;
    }

    @Transactional
    public AccountDto addSingleAccount(AccountDto accountDto) {
        Product product = productRepository.findById(accountDto.getProductId())
                .orElseThrow(() -> new ResourceNotFoundException("Product not found"));
        Product warehouse = resolveWarehouseProduct(product);

        String fingerprint = calculateFingerprint(accountDto.getAccountData());
        if (fingerprint != null && accountRepository.existsByProductIdAndCredentialFingerprint(warehouse.getId(), fingerprint)) {
            throw new IllegalArgumentException("Tài khoản này đã tồn tại trong kho của sản phẩm!");
        }

        Account account = Account.builder()
                .product(warehouse)
                .accountData(accountDto.getAccountData())
                .credentialFingerprint(fingerprint)
                .status("AVAILABLE")
                .importSource("MANUAL")
                .costPrice(resolveEffectiveCostPrice(accountDto.getCostPrice(), product))
                .build();

        account = accountRepository.save(account);
        updateProductStock(warehouse);

        eventPublisher.publishEvent(new com.botshop.notification.event.AdminNotificationEvent(
                "Nhập kho thành công",
                "Đã thêm 1 tài khoản vào sản phẩm \"" + warehouse.getName() + "\"",
                "INVENTORY",
                String.valueOf(warehouse.getId())
        ));

        return mapToDto(account, true);
    }

    static final int FINGERPRINT_LOOKUP_BATCH_SIZE = 500;

    static Set<String> findExistingFingerprintsInChunks(
            AccountRepository repository,
            Long productId,
            Collection<String> candidateFingerprints) {
        if (candidateFingerprints == null || candidateFingerprints.isEmpty()) {
            return Collections.emptySet();
        }
        List<String> uniqueCandidates = new ArrayList<>(new LinkedHashSet<>(candidateFingerprints));
        Set<String> existing = new HashSet<>();
        for (int i = 0; i < uniqueCandidates.size(); i += FINGERPRINT_LOOKUP_BATCH_SIZE) {
            int end = Math.min(i + FINGERPRINT_LOOKUP_BATCH_SIZE, uniqueCandidates.size());
            List<String> chunk = uniqueCandidates.subList(i, end);
            List<String> found = repository.findExistingFingerprints(productId, chunk);
            if (found != null) {
                existing.addAll(found);
            }
        }
        return existing;
    }

    @Transactional
    public int addBulkAccounts(AccountBulkImportRequest request) {
        Product product = productRepository.findById(request.getProductId())
                .orElseThrow(() -> new ResourceNotFoundException("Product not found"));
        Product warehouse = resolveWarehouseProduct(product);

        List<List<String>> rawDataList = request.getAccountDataList();
        if (rawDataList == null || rawDataList.isEmpty()) {
            return 0;
        }

        String[] fingerprints = new String[rawDataList.size()];
        Set<String> candidateFingerprints = new LinkedHashSet<>();
        for (int i = 0; i < rawDataList.size(); i++) {
            List<String> data = rawDataList.get(i);
            if (data == null || data.isEmpty()) continue;
            String fingerprint = calculateFingerprint(data);
            fingerprints[i] = fingerprint;
            if (fingerprint != null) {
                candidateFingerprints.add(fingerprint);
            }
        }

        Set<String> existingFingerprints = findExistingFingerprintsInChunks(
                accountRepository, warehouse.getId(), candidateFingerprints);

        Set<String> batchFingerprints = new HashSet<>();
        List<Account> accounts = new ArrayList<>();
        BigDecimal effectiveCostPrice = resolveEffectiveCostPrice(request.getCostPrice(), product);

        for (int i = 0; i < rawDataList.size(); i++) {
            List<String> data = rawDataList.get(i);
            if (data == null || data.isEmpty()) continue;
            String fingerprint = fingerprints[i];
            if (fingerprint != null) {
                if (existingFingerprints.contains(fingerprint) || !batchFingerprints.add(fingerprint)) {
                    continue; // Bỏ qua bản ghi trùng
                }
            }
            accounts.add(Account.builder()
                    .product(warehouse)
                    .accountData(data)
                    .credentialFingerprint(fingerprint)
                    .status("AVAILABLE")
                    .importSource("TEXT")
                    .costPrice(effectiveCostPrice)
                    .build());
        }

        if (!accounts.isEmpty()) {
            accountRepository.saveAll(accounts);
            updateProductStock(warehouse);

            eventPublisher.publishEvent(new com.botshop.notification.event.AdminNotificationEvent(
                    "Nhập kho thành công",
                    "Đã nạp thêm " + accounts.size() + " tài khoản vào sản phẩm \"" + warehouse.getName() + "\"",
                    "INVENTORY",
                    String.valueOf(warehouse.getId())
            ));

            if (Boolean.TRUE.equals(request.getNotifyCustomers())) {
                broadcastService.sendProductStockNotification(product, accounts.size(), request.getCustomMessage());
            }
        }
        return accounts.size();
    }

    @Transactional
    public AccountBulkDeleteResponse deleteAccountsBulk(List<Long> requestedIds, String adminUsername) {
        LinkedHashSet<Long> accountIds = normalizeBulkDeleteIds(requestedIds);
        List<Account> lockedAccounts = accountRepository.findAllByIdsForUpdate(accountIds);

        Map<Long, Account> accountsById = lockedAccounts.stream()
                .collect(Collectors.toMap(Account::getId, Function.identity()));
        List<Long> missingIds = accountIds.stream()
                .filter(id -> !accountsById.containsKey(id))
                .toList();
        List<AccountDeleteConflictDto> conflicts = lockedAccounts.stream()
                .filter(account -> !"AVAILABLE".equals(account.getStatus()))
                .map(account -> new AccountDeleteConflictDto(
                        account.getId(),
                        account.getStatus(),
                        bulkDeleteConflictReason(account.getStatus())
                ))
                .toList();

        if (!missingIds.isEmpty() || !conflicts.isEmpty()) {
            throw new AccountBulkDeleteConflictException(missingIds, conflicts);
        }

        Set<Long> affectedProductIds = lockedAccounts.stream()
                .map(account -> account.getProduct().getId())
                .collect(Collectors.toSet());
        List<Long> deletedIds = lockedAccounts.stream().map(Account::getId).toList();

        accountRepository.deleteAll(lockedAccounts);
        accountRepository.flush();

        List<Product> affectedProducts = productRepository.findAllById(affectedProductIds);
        if (affectedProducts.size() != affectedProductIds.size()) {
            throw new BusinessException("Không tìm thấy đầy đủ sản phẩm cần cập nhật tồn kho");
        }
        affectedProducts.forEach(this::updateProductStock);

        stepUpAuthService.audit(
                adminUsername,
                "BULK_DELETE_ACCOUNTS",
                deletedIds.stream().map(String::valueOf).collect(Collectors.joining(",")),
                "Xóa hàng loạt " + deletedIds.size() + " account AVAILABLE khỏi kho"
        );

        return new AccountBulkDeleteResponse(deletedIds.size(), deletedIds);
    }

    private LinkedHashSet<Long> normalizeBulkDeleteIds(List<Long> requestedIds) {
        if (requestedIds == null || requestedIds.isEmpty()) {
            throw new BusinessException("Phải chọn ít nhất một account");
        }
        if (requestedIds.size() > 500) {
            throw new BusinessException("Chỉ được xóa tối đa 500 account mỗi lần");
        }
        if (requestedIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new BusinessException("Danh sách chứa ID account không hợp lệ");
        }
        return new LinkedHashSet<>(requestedIds);
    }

    private String bulkDeleteConflictReason(String status) {
        return switch (status) {
            case "RESERVED" -> "Account đang được giữ cho đơn hàng";
            case "SOLD" -> "Account đã được bán";
            case "QUARANTINED" -> "Account đang bị cách ly để kiểm tra";
            default -> "Account không ở trạng thái có thể xóa";
        };
    }

    @Transactional
    public void deleteAccount(Long id, String adminUsername) {
        // Khóa dòng: tránh xóa đúng account mà checkout vừa chuyển sang RESERVED
        Account account = accountRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));

        if (!"AVAILABLE".equals(account.getStatus())) {
            throw new IllegalStateException("Chỉ được xóa tài khoản chưa bán và chưa giữ chỗ (AVAILABLE)");
        }

        Product product = account.getProduct();
        accountRepository.delete(account);
        updateProductStock(product);

        stepUpAuthService.audit(adminUsername, "DELETE_ACCOUNT", String.valueOf(id),
                "Xóa account khỏi kho sản phẩm #" + product.getId() + " (" + product.getName() + ")");
    }
    
    public void updateProductStock(Product product) {
        if (product == null || !"AUTO".equalsIgnoreCase(product.getDeliveryMode())) {
            return;
        }
        long count = accountRepository.countByProductIdAndStatus(product.getId(), "AVAILABLE");
        int stockInt = Math.toIntExact(count);
        product.setStockCount(stockInt);
        productRepository.save(product);

        List<Product> linkedProducts = productRepository.findBySharedStockProductId(product.getId());
        if (linkedProducts != null && !linkedProducts.isEmpty()) {
            for (Product linked : linkedProducts) {
                if ("AUTO".equalsIgnoreCase(linked.getDeliveryMode())) {
                    linked.setStockCount(stockInt);
                }
            }
            productRepository.saveAll(linkedProducts);
        }
    }

    static BigDecimal resolveEffectiveCostPrice(BigDecimal requestedCost, Product product) {
        if (requestedCost != null) {
            return requestedCost;
        }
        return product != null ? product.getCostPrice() : null;
    }

    private AccountDto mapToDto(Account account, boolean revealSecrets) {
        if (account == null) return null;
        AccountDto dto = new AccountDto();
        dto.setId(account.getId());
        if (account.getProduct() != null) {
            dto.setProductId(account.getProduct().getId());
            dto.setProductName(account.getProduct().getName());
        }
        dto.setAccountData(revealSecrets ? account.getAccountData() : CredentialMasker.maskAllButFirst(account.getAccountData()));
        dto.setStatus(account.getStatus());
        dto.setImportSource(account.getImportSource());
        dto.setCostPrice(account.getCostPrice());
        dto.setCreatedAt(account.getCreatedAt());
        dto.setSoldAt(account.getSoldAt());
        return dto;
    }
}
