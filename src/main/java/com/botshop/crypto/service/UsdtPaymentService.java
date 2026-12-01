package com.botshop.crypto.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.common.exception.BusinessException;
import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.entity.UsdtPaymentRequest;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.botshop.crypto.repository.UsdtPaymentRequestRepository;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderCancellationService;
import com.botshop.order.service.OrderService;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.service.WalletService;
import com.botshop.wallet.service.WalletTelegramNotifier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

@Slf4j
@Service
public class UsdtPaymentService {

    public static final String PURPOSE_DEPOSIT = "DEPOSIT";
    public static final String PURPOSE_ORDER = "ORDER";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_PENDING_DEPOSITS_PER_CUSTOMER = 3;

    private final UsdtPaymentConfigService configService;
    private final UsdtPaymentRequestRepository requestRepository;
    private final WalletService walletService;
    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final OrderCancellationService cancellationService;
    private final NotificationService notificationService;
    private final BotMessageSender messageSender;
    private final WalletTelegramNotifier walletTelegramNotifier;

    @Autowired(required = false)
    private com.botshop.bot.i18n.BotLocaleService localeService;

    private boolean isEn(long chatId) {
        return localeService != null && localeService.isEnglish(chatId);
    }

    @Autowired
    public UsdtPaymentService(
            UsdtPaymentConfigService configService,
            UsdtPaymentRequestRepository requestRepository,
            WalletService walletService,
            @Lazy OrderService orderService,
            OrderRepository orderRepository,
            OrderCancellationService cancellationService,
            NotificationService notificationService,
            @Lazy BotMessageSender messageSender,
            @Autowired(required = false) WalletTelegramNotifier walletTelegramNotifier
    ) {
        this.configService = configService;
        this.requestRepository = requestRepository;
        this.walletService = walletService;
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.cancellationService = cancellationService;
        this.notificationService = notificationService;
        this.messageSender = messageSender;
        this.walletTelegramNotifier = walletTelegramNotifier;
    }

    public UsdtPaymentConfig getActiveConfig() {
        return configService.getActiveConfigEntity();
    }

    public List<UsdtNetwork> getAvailableNetworks() {
        UsdtPaymentConfig cfg = getActiveConfig();
        List<UsdtNetwork> list = new ArrayList<>();
        if (cfg.isBep20Ready()) list.add(UsdtNetwork.BEP20);
        if (cfg.isTrc20Ready()) list.add(UsdtNetwork.TRC20);
        if (cfg.isBinanceReady()) list.add(UsdtNetwork.BINANCE);
        return list;
    }

    @Transactional
    public UsdtPaymentRequest createDepositRequest(long chatId, UsdtNetwork network, BigDecimal desiredUsdtAmount) {
        UsdtPaymentConfig cfg = getActiveConfig();
        String destination = resolveDestinationOrThrow(cfg, network);

        BigDecimal minUsdt = cfg.getMinDepositUsdt() != null ? cfg.getMinDepositUsdt() : BigDecimal.ONE;
        if (desiredUsdtAmount == null || desiredUsdtAmount.compareTo(minUsdt) < 0) {
            throw new BusinessException("Số tiền nạp tối thiểu là " + minUsdt.stripTrailingZeros().toPlainString() + " USDT.");
        }

        long pendingDeposits = requestRepository.countByCustomerTelegramIdAndStatusAndPurpose(chatId, "PENDING", PURPOSE_DEPOSIT);
        if (pendingDeposits >= MAX_PENDING_DEPOSITS_PER_CUSTOMER) {
            throw new BusinessException("Bạn đang có " + pendingDeposits + " yêu cầu nạp USDT đang chờ thanh toán. Vui lòng hoàn tất hoặc hủy bớt trước khi tạo mới.");
        }

        BigDecimal rate = cfg.getExchangeRateVnd();
        BigDecimal baseUsdt = desiredUsdtAmount.setScale(2, RoundingMode.HALF_UP);
        BigDecimal vndAmount = baseUsdt.multiply(rate).setScale(0, RoundingMode.DOWN);
        BigDecimal uniqueUsdt = allocateUniqueUsdtAmount(network, baseUsdt);

        int timeoutMin = resolveTimeoutMinutes(cfg);
        UsdtPaymentRequest req = UsdtPaymentRequest.builder()
                .requestCode("USDT_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT))
                .purpose(PURPOSE_DEPOSIT)
                .customerTelegramId(chatId)
                .network(network.getCode())
                .walletAddress(destination)
                .vndAmount(vndAmount)
                .exchangeRateVnd(rate)
                .baseUsdtAmount(baseUsdt.setScale(4, RoundingMode.HALF_UP))
                .expectedUsdtAmount(uniqueUsdt)
                .status("PENDING")
                .expiresAt(LocalDateTime.now().plusMinutes(timeoutMin))
                .build();
        return requestRepository.save(req);
    }

    @Transactional
    public UsdtPaymentRequest createOrderPaymentRequest(long chatId, OrderTable order, UsdtNetwork network) {
        UsdtPaymentConfig cfg = getActiveConfig();
        String destination = resolveDestinationOrThrow(cfg, network);

        BigDecimal rate = cfg.getExchangeRateVnd();
        BigDecimal vndAmount = order.getTotalAmount();
        BigDecimal baseUsdt = vndAmount.divide(rate, 2, RoundingMode.CEILING);
        if (baseUsdt.compareTo(new BigDecimal("0.01")) < 0) {
            baseUsdt = new BigDecimal("0.01");
        }
        BigDecimal uniqueUsdt = allocateUniqueUsdtAmount(network, baseUsdt);

        int timeoutMin = resolveTimeoutMinutes(cfg);
        UsdtPaymentRequest req = UsdtPaymentRequest.builder()
                .requestCode("USDT_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT))
                .purpose(PURPOSE_ORDER)
                .orderCode(order.getOrderCode())
                .customerTelegramId(chatId)
                .network(network.getCode())
                .walletAddress(destination)
                .vndAmount(vndAmount)
                .exchangeRateVnd(rate)
                .baseUsdtAmount(baseUsdt.setScale(4, RoundingMode.HALF_UP))
                .expectedUsdtAmount(uniqueUsdt)
                .status("PENDING")
                .expiresAt(LocalDateTime.now().plusMinutes(timeoutMin))
                .build();
        return requestRepository.save(req);
    }

    @Transactional
    public void attachTelegramMessageId(Long requestId, Integer messageId) {
        if (requestId == null || messageId == null) return;
        requestRepository.findById(requestId).ifPresent(req -> {
            req.setTelegramMessageId(messageId);
            requestRepository.save(req);
        });
    }

    @Transactional
    public void cancelByOrderCode(String orderCode) {
        if (orderCode == null || orderCode.isBlank()) return;
        requestRepository.findByOrderCode(orderCode).ifPresent(req -> {
            if ("PENDING".equals(req.getStatus())) {
                req.setStatus("CANCELLED");
                requestRepository.save(req);
            }
        });
    }

    @Transactional
    public boolean cancelDepositRequest(String requestCode, long chatId) {
        UsdtPaymentRequest req = requestRepository.findByRequestCode(requestCode).orElse(null);
        if (req == null || !Objects.equals(req.getCustomerTelegramId(), chatId)) {
            return false;
        }
        if (!"PENDING".equals(req.getStatus())) {
            return false;
        }
        req.setStatus("CANCELLED");
        requestRepository.save(req);
        return true;
    }

    @Transactional
    public boolean settleMatchedTransaction(Long requestId, IncomingUsdtTx tx) {
        if (requestId == null || tx == null || tx.txHash() == null || tx.txHash().isBlank()) {
            return false;
        }
        if (requestRepository.existsByTxHash(tx.txHash())) {
            return false;
        }

        UsdtPaymentRequest req = requestRepository.findByIdForUpdate(requestId).orElse(null);
        if (req == null || !"PENDING".equals(req.getStatus())) {
            return false;
        }

        req.setStatus("PAID");
        req.setTxHash(tx.txHash());
        req.setReceivedUsdtAmount(tx.amountUsdt());
        req.setPaidAt(LocalDateTime.now());
        requestRepository.save(req);

        Long chatId = req.getCustomerTelegramId();
        Integer qrMsgId = req.getTelegramMessageId();
        String network = req.getNetwork();
        BigDecimal vndAmount = req.getVndAmount();
        String usdtStr = tx.amountUsdt().stripTrailingZeros().toPlainString();

        if (PURPOSE_DEPOSIT.equals(req.getPurpose())) {
            WalletTransaction depositTx = walletService.deposit(
                    chatId,
                    vndAmount,
                    req.getRequestCode(),
                    "USDT_" + network + "_" + tx.txHash()
            );

            notificationService.createNotification(
                    "Nạp USDT thành công",
                    "Khách ID " + chatId + " vừa nạp " + usdtStr + " USDT (" + network + ") → +"
                            + String.format("%,d", vndAmount.longValue()) + "đ vào ví.",
                    "DEPOSIT",
                    req.getRequestCode()
            );

            afterCommit(() -> {
                if (qrMsgId != null) {
                    messageSender.deleteMessage(null, chatId, qrMsgId);
                }
                BigDecimal newBalance = depositTx != null && depositTx.getBalanceAfter() != null
                        ? depositTx.getBalanceAfter()
                        : walletService.getBalance(chatId);
                boolean en = isEn(chatId);
                String msg = en
                        ? "✅ **USDT DEPOSIT SUCCESSFUL!**\n\n"
                                + "• Method: **" + network + "**\n"
                                + "• Received: **" + usdtStr + " USDT**\n"
                                + "• New wallet balance: **" + (localeService != null ? localeService.formatBalance(chatId, newBalance) : newBalance.toPlainString()) + "**\n"
                                + "• Reference: `" + req.getRequestCode() + "`"
                        : "✅ **NẠP USDT THÀNH CÔNG!**\n\n"
                                + "• Cổng thanh toán: **" + network + "**\n"
                                + "• Đã nhận: **" + usdtStr + " USDT**\n"
                                + "• Quy đổi cộng ví: **+" + String.format("%,d", vndAmount.longValue()) + "đ**\n"
                                + "• Số dư ví mới: **" + String.format("%,d", newBalance.longValue()) + "đ**\n"
                                + "• Mã giao dịch: `" + req.getRequestCode() + "`";
                messageSender.sendMessageToUser(null, chatId, msg);
            });
            return true;
        }

        if (PURPOSE_ORDER.equals(req.getPurpose()) && req.getOrderCode() != null) {
            OrderTable order = orderRepository.findByOrderCodeForUpdate(req.getOrderCode()).orElse(null);
            if (order == null || !"PENDING".equals(order.getStatus())) {
                // Nếu đơn đã hủy/hết hạn trước khi tiền tới -> tự động cộng vào ví khách để khách không mất tiền
                WalletTransaction fallbackTx = walletService.deposit(
                        chatId,
                        vndAmount,
                        req.getOrderCode() + "_USDT_LATE",
                        "USDT_LATE_" + network + "_" + tx.txHash()
                );
                notificationService.createNotification(
                        "Nhận USDT cho đơn đã hết hạn",
                        "Đơn #" + req.getOrderCode() + " nhận " + usdtStr + " USDT (" + network
                                + ") khi đã hết hạn. Đã tự động cộng +" + String.format("%,d", vndAmount.longValue()) + "đ vào ví khách.",
                        "ORDER",
                        req.getOrderCode()
                );
                afterCommit(() -> {
                    if (qrMsgId != null) {
                        messageSender.deleteMessage(null, chatId, qrMsgId);
                    }
                    BigDecimal newBalance = fallbackTx != null && fallbackTx.getBalanceAfter() != null
                            ? fallbackTx.getBalanceAfter()
                            : walletService.getBalance(chatId);
                    messageSender.sendMessageToUser(null, chatId,
                            "ℹ️ Hệ thống vừa nhận **" + usdtStr + " USDT** (" + network + ") cho đơn `" + req.getOrderCode()
                                    + "` nhưng đơn đã hết hạn/hủy.\n"
                                    + "💰 Tiền đã được tự động cộng **+" + String.format("%,d", vndAmount.longValue())
                                    + "đ** vào ví của bạn (Số dư mới: **" + String.format("%,d", newBalance.longValue()) + "đ**).");
                });
                return true;
            }

            OrderService.ConfirmPaymentResult result = orderService.confirmPayment(req.getOrderCode());
            if (walletTelegramNotifier != null
                    && (result == OrderService.ConfirmPaymentResult.DELIVERY_PENDING
                    || result == OrderService.ConfirmPaymentResult.SUPPLIER_PENDING
                    || result == OrderService.ConfirmPaymentResult.MANUAL_PENDING)) {
                walletTelegramNotifier.notifyBankOrderPaymentAfterCommit(
                        order,
                        vndAmount,
                        "USDT-" + network + " (" + usdtStr + " USDT) " + truncateHash(tx.txHash()),
                        false
                );
            }

            notificationService.createNotification(
                    "Thanh toán đơn USDT thành công",
                    "Đơn #" + req.getOrderCode() + " đã nhận " + usdtStr + " USDT (" + network + ").",
                    "ORDER",
                    req.getOrderCode()
            );

            afterCommit(() -> {
                if (qrMsgId != null) {
                    messageSender.deleteMessage(null, chatId, qrMsgId);
                }
            });
            return true;
        }

        return false;
    }

    @Transactional
    public int expireOverdueRequests() {
        // Cộng thêm 60 giây grace window sau expiresAt để giao dịch khách gửi phút cuối kịp confirm on-chain
        List<UsdtPaymentRequest> overdue = requestRepository.findByStatusAndExpiresAtBefore(
                "PENDING", LocalDateTime.now().minusSeconds(60));
        if (overdue.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (UsdtPaymentRequest req : overdue) {
            req.setStatus("EXPIRED");
            requestRepository.save(req);
            count++;

            Long chatId = req.getCustomerTelegramId();
            Integer qrMsgId = req.getTelegramMessageId();

            if (PURPOSE_ORDER.equals(req.getPurpose()) && req.getOrderCode() != null) {
                // Dùng cancelPendingOrder để nhả đầy đủ cả tài khoản giữ chỗ lẫn lượt dùng Voucher
                cancellationService.cancelPendingOrder(req.getOrderCode(), "EXPIRED");
            }

            afterCommit(() -> {
                if (qrMsgId != null) {
                    messageSender.deleteMessage(null, chatId, qrMsgId);
                }
                boolean en = isEn(chatId);
                if (PURPOSE_DEPOSIT.equals(req.getPurpose())) {
                    messageSender.sendMessageToUser(null, chatId, en
                            ? "⏰ USDT deposit request `" + req.getRequestCode() + "` (**"
                                    + req.getExpectedUsdtAmount().toPlainString() + " USDT** - " + req.getNetwork()
                                    + ") has expired. Please create a new deposit request if you still wish to top up."
                            : "⏰ Yêu cầu nạp USDT `" + req.getRequestCode() + "` (**"
                                    + req.getExpectedUsdtAmount().toPlainString() + " USDT** - " + req.getNetwork()
                                    + ") đã hết hạn thanh toán. Vui lòng tạo yêu cầu mới nếu bạn vẫn muốn nạp.");
                } else if (req.getOrderCode() != null) {
                    messageSender.sendMessageToUser(null, chatId, en
                            ? "⏰ Order `" + req.getOrderCode() + "` via USDT (" + req.getNetwork()
                                    + ") has expired and was automatically cancelled."
                            : "⏰ Đơn hàng `" + req.getOrderCode() + "` thanh toán qua USDT (" + req.getNetwork()
                                    + ") đã hết hạn và được tự động hủy.");
                }
            });
        }
        return count;
    }

    public static boolean matches(UsdtPaymentRequest req, IncomingUsdtTx tx) {
        if (req == null || tx == null || tx.amountUsdt() == null || req.getExpectedUsdtAmount() == null) {
            return false;
        }
        if (!req.getNetwork().equalsIgnoreCase(tx.network().getCode())) {
            return false;
        }

        // Cho phép sai lệch đồng hồ tối đa 3 phút trước khi tạo yêu cầu
        if (req.getCreatedAt() != null && tx.timestamp() != null) {
            Instant createdInstant = req.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant();
            if (tx.timestamp().isBefore(createdInstant.minusSeconds(180))) {
                return false;
            }
        }

        BigDecimal txScaled = tx.amountUsdt().setScale(4, RoundingMode.HALF_UP);
        BigDecimal expectedScaled = req.getExpectedUsdtAmount().setScale(4, RoundingMode.HALF_UP);
        if (txScaled.compareTo(expectedScaled) == 0) {
            return true;
        }

        // Riêng Binance Pay: ngoài khớp số lẻ 4 chữ số, còn hỗ trợ khớp theo mã requestCode trong ghi chú (note)
        if (UsdtNetwork.BINANCE == tx.network()
                && tx.note() != null && !tx.note().isBlank()
                && req.getRequestCode() != null
                && tx.note().toUpperCase(Locale.ROOT).contains(req.getRequestCode().toUpperCase(Locale.ROOT))) {
            return tx.amountUsdt().compareTo(req.getBaseUsdtAmount()) >= 0;
        }

        return false;
    }

    /**
     * Cấp hậu tố 4 chữ số thập phân duy nhất (0.0001 .. 0.0099) không trùng với bất kỳ
     * yêu cầu PENDING nào khác trên cùng mạng.
     */
    private BigDecimal allocateUniqueUsdtAmount(UsdtNetwork network, BigDecimal baseUsdt2Decimals) {
        List<UsdtPaymentRequest> active = requestRepository.findByStatusAndNetworkOrderByCreatedAtAsc("PENDING", network.getCode());
        Set<BigDecimal> usedAmounts = new HashSet<>();
        for (UsdtPaymentRequest r : active) {
            if (r.getExpectedUsdtAmount() != null) {
                usedAmounts.add(r.getExpectedUsdtAmount().setScale(4, RoundingMode.HALF_UP));
            }
        }

        BigDecimal base4 = baseUsdt2Decimals.setScale(4, RoundingMode.HALF_UP);
        for (int attempt = 0; attempt < 120; attempt++) {
            int suffix = 1 + RANDOM.nextInt(99); // 0.0001 .. 0.0099
            BigDecimal candidate = base4.add(BigDecimal.valueOf(suffix, 4)).setScale(4, RoundingMode.HALF_UP);
            if (!usedAmounts.contains(candidate)) {
                return candidate;
            }
        }
        // Fallback tuyến tính nếu random va chạm
        for (int suffix = 1; suffix <= 99; suffix++) {
            BigDecimal candidate = base4.add(BigDecimal.valueOf(suffix, 4)).setScale(4, RoundingMode.HALF_UP);
            if (!usedAmounts.contains(candidate)) {
                return candidate;
            }
        }
        throw new BusinessException("Hệ thống đang có quá nhiều giao dịch USDT cùng mệnh giá. Vui lòng thử lại sau ít phút.");
    }

    private String resolveDestinationOrThrow(UsdtPaymentConfig cfg, UsdtNetwork network) {
        if (cfg == null || !Boolean.TRUE.equals(cfg.getIsEnabled())) {
            throw new BusinessException("Thanh toán USDT hiện đang tạm tắt.");
        }
        if (network == null) {
            throw new BusinessException("Mạng thanh toán USDT không hợp lệ.");
        }
        return switch (network) {
            case BEP20 -> {
                if (!cfg.isBep20Ready()) throw new BusinessException("Cổng USDT BEP20 hiện chưa được kích hoạt.");
                yield cfg.getBep20WalletAddress().trim();
            }
            case TRC20 -> {
                if (!cfg.isTrc20Ready()) throw new BusinessException("Cổng USDT TRON (TRC20) hiện chưa được kích hoạt.");
                yield cfg.getTrc20WalletAddress().trim();
            }
            case BINANCE -> {
                if (!cfg.isBinanceReady()) throw new BusinessException("Cổng Binance Pay hiện chưa được kích hoạt.");
                yield cfg.getBinancePayId().trim();
            }
        };
    }

    public static int resolveTimeoutMinutes(UsdtPaymentConfig cfg) {
        if (cfg != null && cfg.getPaymentTimeoutMinutes() != null && cfg.getPaymentTimeoutMinutes() >= 3) {
            return cfg.getPaymentTimeoutMinutes();
        }
        return 10;
    }

    private static String truncateHash(String txHash) {
        if (txHash == null) return "";
        return txHash.length() > 16 ? txHash.substring(0, 10) + "..." + txHash.substring(txHash.length() - 6) : txHash;
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        action.run();
                    } catch (Exception e) {
                        log.warn("Lỗi thực thi tác vụ sau commit USDT: {}", e.getMessage());
                    }
                }
            });
        } else {
            action.run();
        }
    }
}
