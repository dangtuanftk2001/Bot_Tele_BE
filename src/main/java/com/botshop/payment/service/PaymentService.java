package com.botshop.payment.service;

import com.botshop.bot.BotShopTelegramBot;
import com.botshop.order.service.OrderService;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.repository.WalletTransactionRepository;
import com.botshop.wallet.service.WalletService;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.botshop.bot.BotMessageSender;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class PaymentService {

    private final PaymentConfigRepository paymentConfigRepository;
    private final WalletService walletService;
    private final WalletTransactionRepository walletTransactionRepository;
    private final OrderService orderService;
    private final BotShopTelegramBot bot;
    private final BotMessageSender messageSender;

    public PaymentService(PaymentConfigRepository paymentConfigRepository,
                          WalletService walletService,
                          WalletTransactionRepository walletTransactionRepository,
                          OrderService orderService,
                          @Lazy BotShopTelegramBot bot,
                          BotMessageSender messageSender) {
        this.paymentConfigRepository = paymentConfigRepository;
        this.walletService = walletService;
        this.walletTransactionRepository = walletTransactionRepository;
        this.orderService = orderService;
        this.bot = bot;
        this.messageSender = messageSender;
    }

    public PaymentConfig getDefaultPaymentConfig() {
        return paymentConfigRepository.findByIsDefaultTrue().orElse(null);
    }

    @Transactional
    public void processWebhook(BigDecimal amount, String content) {
        if (content == null || content.trim().isEmpty()) {
            return;
        }

        // Tự động tìm mã NAP_ hoặc ORD_ trong nội dung (cho phép khách gõ thiếu dấu gạch dưới)
        String upperContent = content.toUpperCase();
        
        // Match NAP_ hoặc NAP
        Matcher napMatcher = Pattern.compile("NAP_?([A-Z0-9]+)").matcher(upperContent);
        if (napMatcher.find()) {
            String napCode = "NAP_" + napMatcher.group(1);
            WalletTransaction tx = walletTransactionRepository.findByReferenceCode(napCode).orElse(null);
            if (tx != null && "DEPOSIT_REQUEST".equals(tx.getType())) {
                walletService.deposit(tx.getWallet().getCustomer().getTelegramId(), amount, napCode);
                
                // Update original tx
                tx.setType("DEPOSIT_COMPLETED");
                walletTransactionRepository.save(tx);
                
                messageSender.sendMessageToUser(bot, tx.getWallet().getCustomer().getTelegramId(), "✅ Đã nạp thành công **" + amount + "đ** vào ví của bạn (Mã: " + napCode + ")");
            }
        }
        
        // Match ORD_ hoặc ORD
        Matcher ordMatcher = Pattern.compile("ORD_?([A-Z0-9]+)").matcher(upperContent);
        if (ordMatcher.find()) {
            String ordCode = "ORD_" + ordMatcher.group(1);
            orderService.confirmPayment(ordCode);
        }
    }
}
