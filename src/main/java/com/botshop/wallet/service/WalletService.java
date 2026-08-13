package com.botshop.wallet.service;

import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.service.OrderService;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.repository.WalletTransactionRepository;
import com.botshop.wallet.entity.Wallet;
import com.botshop.wallet.repository.WalletRepository;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;
import com.botshop.wallet.dto.WalletDto;

@Service
public class WalletService {

    private final WalletRepository walletRepository;
    private final WalletTransactionRepository transactionRepository;
    private final TelegramCustomerRepository customerRepository;
    private final OrderService orderService;
    private final NotificationService notificationService;

    public WalletService(WalletRepository walletRepository,
                         WalletTransactionRepository transactionRepository,
                         TelegramCustomerRepository customerRepository,
                         @Lazy OrderService orderService,
                         NotificationService notificationService) {
        this.walletRepository = walletRepository;
        this.transactionRepository = transactionRepository;
        this.customerRepository = customerRepository;
        this.orderService = orderService;
        this.notificationService = notificationService;
    }

    @Transactional
    public Wallet getOrCreateWallet(TelegramCustomer customer) {
        return walletRepository.findByCustomerId(customer.getId())
                .orElseGet(() -> {
                    Wallet wallet = new Wallet();
                    wallet.setCustomer(customer);
                    wallet.setBalance(BigDecimal.ZERO);
                    return walletRepository.save(wallet);
                });
    }

    @Transactional
    public void createDepositRequest(Long telegramId, BigDecimal amount, String referenceCode) {
        TelegramCustomer customer = customerRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new RuntimeException("Customer not found"));
        
        Wallet wallet = getOrCreateWallet(customer);
        
        WalletTransaction transaction = new WalletTransaction();
        transaction.setWallet(wallet);
        transaction.setType("DEPOSIT_REQUEST");
        transaction.setAmount(amount);
        transaction.setBalanceBefore(wallet.getBalance());
        transaction.setBalanceAfter(wallet.getBalance());
        transaction.setReferenceCode(referenceCode);
        transaction.setDescription("Yêu cầu nạp tiền: " + referenceCode);
        transactionRepository.save(transaction);
        
        notificationService.createNotification(
            "Yêu cầu nạp tiền",
            "Khách hàng @" + customer.getUsername() + " yêu cầu nạp " + amount + "đ.",
            "DEPOSIT",
            referenceCode
        );
    }

    @Transactional
    public void deposit(Long telegramId, BigDecimal amount, String referenceCode) {
        TelegramCustomer customer = customerRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new RuntimeException("Customer not found"));
        
        Wallet wallet = getOrCreateWallet(customer);
        
        BigDecimal balanceBefore = wallet.getBalance();
        BigDecimal balanceAfter = balanceBefore.add(amount);
        
        wallet.setBalance(balanceAfter);
        walletRepository.save(wallet);
        
        WalletTransaction transaction = new WalletTransaction();
        transaction.setWallet(wallet);
        transaction.setType("DEPOSIT");
        transaction.setAmount(amount);
        transaction.setBalanceBefore(balanceBefore);
        transaction.setBalanceAfter(balanceAfter);
        transaction.setReferenceCode(referenceCode);
        transaction.setDescription("Nạp tiền vào ví qua chuyển khoản: " + referenceCode);
        transactionRepository.save(transaction);
    }

    @Transactional
    public boolean purchase(Long telegramId, BigDecimal amount, OrderTable order) {
        TelegramCustomer customer = customerRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new RuntimeException("Customer not found"));
        
        Wallet wallet = getOrCreateWallet(customer);
        
        if (wallet.getBalance().compareTo(amount) < 0) {
            return false; // Not enough balance
        }
        
        BigDecimal balanceBefore = wallet.getBalance();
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
        transactionRepository.save(transaction);
        
        // Kích hoạt giao hàng
        orderService.confirmPayment(order.getOrderCode());
        
        return true;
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
