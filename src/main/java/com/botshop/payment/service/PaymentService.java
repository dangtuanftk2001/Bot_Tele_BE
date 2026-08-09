package com.botshop.payment;

import com.botshop.bot.BotShopTelegramBot;
import com.botshop.order.service.OrderService;
import com.botshop.wallet.WalletService;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class PaymentService {

    private final PaymentConfigRepository paymentConfigRepository;
    private final WalletService walletService;
    private final com.botshop.wallet.WalletTransactionRepository walletTransactionRepository;
    private final OrderService orderService;
    private final BotShopTelegramBot bot;

    public PaymentService(PaymentConfigRepository paymentConfigRepository, 
                          WalletService walletService, 
                          com.botshop.wallet.WalletTransactionRepository walletTransactionRepository,
                          OrderService orderService, 
                          @Lazy BotShopTelegramBot bot) {
        this.paymentConfigRepository = paymentConfigRepository;
        this.walletService = walletService;
        this.walletTransactionRepository = walletTransactionRepository;
        this.orderService = orderService;
        this.bot = bot;
    }

    public PaymentConfig getDefaultPaymentConfig() {
        return paymentConfigRepository.findByIsDefaultTrue().orElse(null);
    }

    public void processWebhook(BigDecimal amount, String content) {
        if (content == null || content.trim().isEmpty()) {
            return;
        }

        // Tự động tìm mã NAP_ hoặc ORD_ trong nội dung
        String upperContent = content.toUpperCase();
        
        // Match NAP_
        Matcher napMatcher = Pattern.compile("(NAP_[A-Z0-9]+)").matcher(upperContent);
        if (napMatcher.find()) {
            String napCode = napMatcher.group(1);
            com.botshop.wallet.WalletTransaction tx = walletTransactionRepository.findByReferenceCode(napCode).orElse(null);
            if (tx != null && "DEPOSIT_REQUEST".equals(tx.getType())) {
                walletService.deposit(tx.getWallet().getCustomer().getTelegramId(), amount, napCode);
                
                // Update original tx
                tx.setType("DEPOSIT_COMPLETED");
                walletTransactionRepository.save(tx);
                
                bot.sendMessageToUser(tx.getWallet().getCustomer().getTelegramId(), "✅ Đã nạp thành công **" + amount + "đ** vào ví của bạn (Mã: " + napCode + ")");
            }
        }
        
        // Match ORD_
        Matcher ordMatcher = Pattern.compile("(ORD_[A-Z0-9]+)").matcher(upperContent);
        if (ordMatcher.find()) {
            String ordCode = ordMatcher.group(1);
            orderService.confirmPayment(ordCode);
        }
    }
}
