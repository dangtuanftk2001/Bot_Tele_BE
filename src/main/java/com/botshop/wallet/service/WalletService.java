package com.botshop.wallet.service;

import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.OrderTable;
import com.botshop.wallet.dto.WalletDto;
import com.botshop.wallet.entity.Wallet;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.repository.WalletRepository;
import com.botshop.wallet.repository.WalletTransactionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
public class WalletService {

    static final String ADMIN_ADJUST_KEY_PREFIX = "ADMIN_ADJUST:";
    // Cột idempotency_key VARCHAR(100) = prefix + requestId
    static final int ADMIN_ADJUST_REQUEST_ID_MAX = 100 - ADMIN_ADJUST_KEY_PREFIX.length();

    private final WalletRepository walletRepository;
    private final WalletTransactionRepository transactionRepository;
    private final TelegramCustomerRepository customerRepository;
    private final NotificationService notificationService;
    private final WalletTelegramNotifier walletTelegramNotifier;

    public WalletService(WalletRepository walletRepository,
                         WalletTransactionRepository transactionRepository,
                         TelegramCustomerRepository customerRepository,
                         NotificationService notificationService) {
        this(walletRepository, transactionRepository, customerRepository, notificationService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WalletService(WalletRepository walletRepository,
                         WalletTransactionRepository transactionRepository,
                         TelegramCustomerRepository customerRepository,
                         NotificationService notificationService,
                         @org.springframework.beans.factory.annotation.Autowired(required = false)
                         WalletTelegramNotifier walletTelegramNotifier) {
        this.walletRepository = walletRepository;
        this.transactionRepository = transactionRepository;
        this.customerRepository = customerRepository;
        this.notificationService = notificationService;
        this.walletTelegramNotifier = walletTelegramNotifier;
    }

    @Transactional
    public Wallet getOrCreateWalletLocked(Long telegramId) {
        TelegramCustomer customer = customerRepository.findByTelegramIdForUpdate(telegramId)
                .orElseThrow(() -> new RuntimeException("Customer not found with telegramId: " + telegramId));

        return walletRepository.findByCustomerIdForUpdate(customer.getId())
                .orElseGet(() -> {
                    Wallet wallet = new Wallet();
                    wallet.setCustomer(customer);
                    wallet.setBalance(BigDecimal.ZERO);
                    return walletRepository.save(wallet);
                });
    }

    @Transactional
    public void createDepositRequest(Long telegramId, BigDecimal amount, String referenceCode) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Deposit amount must be positive");
        }
        Wallet wallet = getOrCreateWalletLocked(telegramId);

        WalletTransaction transaction = new WalletTransaction();
        transaction.setWallet(wallet);
        transaction.setType("DEPOSIT_REQUEST");
        transaction.setAmount(amount);
        transaction.setBalanceBefore(wallet.getBalance());
        transaction.setBalanceAfter(wallet.getBalance());
        transaction.setReferenceCode(referenceCode);
        transaction.setDescription("Yêu cầu nạp tiền: " + referenceCode);
        // saveAndFlush: vi phạm uk_wallet_tx_deposit_request_code phải nổi lên ngay trong biên
        // transaction này để DepositRequestCoordinator bắt được và sinh mã khác.
        transactionRepository.saveAndFlush(transaction);

        notificationService.createNotification(
            "Yêu cầu nạp tiền",
            "Khách hàng @" + wallet.getCustomer().getUsername() + " yêu cầu nạp " + amount + "đ.",
            "DEPOSIT",
            referenceCode
        );
    }

    @Transactional
    public WalletTransaction deposit(Long telegramId, BigDecimal amount, String referenceCode) {
        return deposit(telegramId, amount, referenceCode, null);
    }

    @Transactional
    public WalletTransaction deposit(Long telegramId, BigDecimal amount, String referenceCode, String idempotencyKey) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Deposit amount must be positive");
        }

        String normalizedKey = (idempotencyKey != null && !idempotencyKey.trim().isEmpty()) ? idempotencyKey.trim() : null;
        if (normalizedKey != null) {
            WalletTransaction existing = transactionRepository.findByIdempotencyKey(normalizedKey).orElse(null);
            if (existing != null) {
                log.info("Idempotent deposit request already processed: idempotencyKey={}", normalizedKey);
                return requireSameOperation(existing, telegramId, "DEPOSIT", amount, normalizedKey);
            }
        }

        Wallet wallet = getOrCreateWalletLocked(telegramId);

        if (normalizedKey != null) {
            WalletTransaction existing = transactionRepository.findByIdempotencyKey(normalizedKey).orElse(null);
            if (existing != null) {
                log.info("Idempotent deposit request already processed after lock: idempotencyKey={}", normalizedKey);
                return requireSameOperation(existing, telegramId, "DEPOSIT", amount, normalizedKey);
            }
        }

        BigDecimal balanceBefore = wallet.getBalance() != null ? wallet.getBalance() : BigDecimal.ZERO;
        BigDecimal balanceAfter = balanceBefore.add(amount);

        wallet.setBalance(balanceAfter);
        walletRepository.save(wallet);

        WalletTransaction transaction = WalletTransaction.builder()
                .wallet(wallet)
                .type("DEPOSIT")
                .amount(amount)
                .balanceBefore(balanceBefore)
                .balanceAfter(balanceAfter)
                .referenceCode(referenceCode)
                .idempotencyKey(normalizedKey)
                .description("Nạp tiền vào ví: " + referenceCode)
                .build();
        WalletTransaction saved = transactionRepository.save(transaction);
        notifyWalletGroup(saved);
        return saved;
    }

    @Transactional
    public WalletTransaction refundToWallet(Long telegramId, BigDecimal amount, OrderTable order, String idempotencyKey, String reason) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Refund amount must be positive");
        }

        String normalizedKey = (idempotencyKey != null && !idempotencyKey.trim().isEmpty()) ? idempotencyKey.trim() : null;
        if (normalizedKey != null) {
            WalletTransaction existing = transactionRepository.findByIdempotencyKey(normalizedKey).orElse(null);
            if (existing != null) {
                log.info("Idempotent refund request already processed: idempotencyKey={}", normalizedKey);
                return requireSameOperation(existing, telegramId, "REFUND", amount, normalizedKey);
            }
        }

        Wallet wallet = getOrCreateWalletLocked(telegramId);

        if (normalizedKey != null) {
            WalletTransaction existing = transactionRepository.findByIdempotencyKey(normalizedKey).orElse(null);
            if (existing != null) {
                return requireSameOperation(existing, telegramId, "REFUND", amount, normalizedKey);
            }
        }

        BigDecimal balanceBefore = wallet.getBalance() != null ? wallet.getBalance() : BigDecimal.ZERO;
        BigDecimal balanceAfter = balanceBefore.add(amount);

        wallet.setBalance(balanceAfter);
        walletRepository.save(wallet);

        WalletTransaction transaction = WalletTransaction.builder()
                .wallet(wallet)
                .type("REFUND")
                .amount(amount)
                .balanceBefore(balanceBefore)
                .balanceAfter(balanceAfter)
                .referenceCode(order != null ? order.getOrderCode() : "REFUND")
                .idempotencyKey(normalizedKey)
                .order(order)
                .description(reason != null && !reason.trim().isEmpty() ? reason : ("Hoàn tiền đơn hàng: " + (order != null ? order.getOrderCode() : "")))
                .build();
        WalletTransaction saved = transactionRepository.save(transaction);
        notifyWalletGroup(saved);
        return saved;
    }

    @Transactional
    public boolean purchase(Long telegramId, BigDecimal amount, OrderTable order) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Purchase amount must be positive");
        }
        Wallet wallet = getOrCreateWalletLocked(telegramId);

        BigDecimal balanceBefore = wallet.getBalance() != null ? wallet.getBalance() : BigDecimal.ZERO;
        if (balanceBefore.compareTo(amount) < 0) {
            return false;
        }

        BigDecimal balanceAfter = balanceBefore.subtract(amount);
        wallet.setBalance(balanceAfter);
        walletRepository.save(wallet);

        WalletTransaction transaction = new WalletTransaction();
        transaction.setWallet(wallet);
        transaction.setType("PURCHASE");
        transaction.setAmount(amount.negate());
        transaction.setBalanceBefore(balanceBefore);
        transaction.setBalanceAfter(balanceAfter);
        transaction.setOrder(order);
        transaction.setDescription("Thanh toán đơn hàng: " + order.getOrderCode());
        WalletTransaction saved = transactionRepository.save(transaction);
        notifyWalletGroup(saved);

        return true;
    }

    @Transactional
    public WalletTransaction adminAdjust(Long customerId, BigDecimal signedAmount, String reason, String requestId) {
        if (signedAmount == null || signedAmount.signum() == 0) {
            throw new IllegalArgumentException("Số tiền điều chỉnh không được bằng 0");
        }

        if (requestId == null || requestId.trim().isEmpty()) {
            throw new IllegalArgumentException("requestId là bắt buộc để chống điều chỉnh ví trùng lặp");
        }
        String trimmedRequestId = requestId.trim();
        if (trimmedRequestId.length() > ADMIN_ADJUST_REQUEST_ID_MAX) {
            throw new IllegalArgumentException("requestId không được vượt quá " + ADMIN_ADJUST_REQUEST_ID_MAX + " ký tự");
        }
        // Namespace riêng: requestId do client gửi không được chiếm trước khóa hệ thống (REFUND_ORDER_<id>, SEPAY_DEP_<id>)
        String normalizedRequestId = ADMIN_ADJUST_KEY_PREFIX + trimmedRequestId;

        String expectedType = signedAmount.signum() > 0 ? "ADMIN_ADJUST_ADD" : "ADMIN_ADJUST_SUB";
        WalletTransaction existing = transactionRepository.findByIdempotencyKey(normalizedRequestId).orElse(null);
        if (existing != null) {
            validateExistingAdminAdjustment(existing, customerId, signedAmount, reason, expectedType);
            return existing;
        }

        TelegramCustomer customer = customerRepository.findByIdForUpdate(customerId)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + customerId));

        Wallet wallet = walletRepository.findByCustomerIdForUpdate(customerId)
                .orElseGet(() -> {
                    Wallet newWallet = new Wallet();
                    newWallet.setCustomer(customer);
                    newWallet.setBalance(BigDecimal.ZERO);
                    return walletRepository.save(newWallet);
                });

        // A retry for the same customer waits on the lock above. Re-check after acquiring it.
        existing = transactionRepository.findByIdempotencyKey(normalizedRequestId).orElse(null);
        if (existing != null) {
            validateExistingAdminAdjustment(existing, customerId, signedAmount, reason, expectedType);
            return existing;
        }

        BigDecimal balanceBefore = wallet.getBalance() != null ? wallet.getBalance() : BigDecimal.ZERO;
        BigDecimal balanceAfter = balanceBefore.add(signedAmount);
        if (balanceAfter.signum() < 0) {
            throw new RuntimeException("Số dư ví hiện tại (" + String.format("%,d", balanceBefore.longValue())
                    + "đ) không đủ để thực hiện trừ " + String.format("%,d", signedAmount.abs().longValue()) + "đ");
        }

        wallet.setBalance(balanceAfter);
        walletRepository.save(wallet);

        WalletTransaction tx = WalletTransaction.builder()
                .wallet(wallet)
                .type(expectedType)
                .amount(signedAmount)
                .balanceBefore(balanceBefore)
                .balanceAfter(balanceAfter)
                .referenceCode("ADMIN_ADJUST")
                .idempotencyKey(normalizedRequestId)
                .description(reason)
                .build();
        WalletTransaction saved = transactionRepository.saveAndFlush(tx);
        notifyWalletGroup(saved);
        return saved;
    }

    private void notifyWalletGroup(WalletTransaction tx) {
        if (walletTelegramNotifier != null && tx != null) {
            walletTelegramNotifier.notifyTransactionAfterCommit(tx);
        }
    }

    private void validateExistingAdminAdjustment(WalletTransaction existing,
                                                 Long customerId,
                                                 BigDecimal signedAmount,
                                                 String reason,
                                                 String expectedType) {
        Long existingCustomerId = existing.getWallet() != null && existing.getWallet().getCustomer() != null
                ? existing.getWallet().getCustomer().getId()
                : null;
        boolean sameOperation = customerId.equals(existingCustomerId)
                && expectedType.equals(existing.getType())
                && existing.getAmount() != null
                && existing.getAmount().compareTo(signedAmount) == 0
                && java.util.Objects.equals(existing.getDescription(), reason);
        if (!sameOperation) {
            throw new IllegalStateException("requestId đã được sử dụng cho một thao tác điều chỉnh ví khác");
        }
    }

    // Khóa trùng chỉ được trả lại giao dịch cũ khi đúng cùng thao tác; khác ví/loại/số tiền = khóa bị dùng sai
    private WalletTransaction requireSameOperation(WalletTransaction existing, Long telegramId, String expectedType,
                                                   BigDecimal amount, String idempotencyKey) {
        Long existingTelegramId = existing.getWallet() != null && existing.getWallet().getCustomer() != null
                ? existing.getWallet().getCustomer().getTelegramId()
                : null;
        boolean sameOperation = java.util.Objects.equals(existingTelegramId, telegramId)
                && expectedType.equals(existing.getType())
                && existing.getAmount() != null
                && existing.getAmount().compareTo(amount) == 0;
        if (!sameOperation) {
            log.error("IDEMPOTENCY_KEY_CONFLICT key={} expectedType={} existingType={} telegramId={} existingTelegramId={}",
                    idempotencyKey, expectedType, existing.getType(), telegramId, existingTelegramId);
            throw new IllegalStateException("Khóa chống trùng " + idempotencyKey + " đã được dùng cho một giao dịch ví khác");
        }
        return existing;
    }

    public BigDecimal getBalance(Long telegramId) {
        return walletRepository.findByCustomerTelegramId(telegramId)
                .map(Wallet::getBalance)
                .orElse(BigDecimal.ZERO);
    }

    @Transactional(readOnly = true)
    public List<WalletDto> getAllWallets() {
        return walletRepository.findAll().stream()
                .map(WalletDto::fromEntity)
                .collect(Collectors.toList());
    }
}
