package com.botshop.crypto.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.i18n.BotLocaleService;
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
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.wallet.entity.WalletTransaction;
import com.botshop.wallet.service.WalletService;
import com.botshop.wallet.service.WalletTelegramNotifier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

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
    private static final int MAX_UNIQUE_AMOUNT_INSERT_RETRIES = 5;
    private static final long AMOUNT_REUSE_COOLDOWN_MINUTES = 90L;
    private static final BigDecimal SURPLUS_THRESHOLD_USDT = new BigDecimal("0.01");

    public enum MatchKind {
        NONE,
        EXACT_OR_OVERPAID,
        UNDERPAID
    }

    private final UsdtPaymentConfigService configService;
    private final UsdtPaymentRequestRepository requestRepository;
    private final WalletService walletService;
    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final OrderCancellationService cancellationService;
    private final NotificationService notificationService;
    private final BotMessageSender messageSender;
    private final WalletTelegramNotifier walletTelegramNotifier;
    private final TransactionTemplate transactionTemplate;
    private final PaymentWebhookEventRepository webhookEventRepository;

    @Autowired(required = false)
    private BotLocaleService localeService;

    @Autowired(required = false)
    @Lazy
    private UsdtPaymentPollingScheduler pollingScheduler;

    public UsdtPaymentService(
            UsdtPaymentConfigService configService,
            UsdtPaymentRequestRepository requestRepository,
            WalletService walletService,
            OrderService orderService,
            OrderRepository orderRepository,
            OrderCancellationService cancellationService,
            NotificationService notificationService,
            BotMessageSender messageSender,
            WalletTelegramNotifier walletTelegramNotifier,
            PlatformTransactionManager transactionManager
    ) {
        this(configService, requestRepository, walletService, orderService, orderRepository,
                cancellationService, notificationService, messageSender, walletTelegramNotifier,
                transactionManager, null);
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
            @Autowired(required = false) WalletTelegramNotifier walletTelegramNotifier,
            @Autowired(required = false) PlatformTransactionManager transactionManager,
            @Autowired(required = false) PaymentWebhookEventRepository webhookEventRepository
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
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
        this.webhookEventRepository = webhookEventRepository;
    }

    private boolean isEn(long chatId) {
        return localeService != null && localeService.isEnglish(chatId);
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

    public UsdtPaymentRequest createDepositRequest(long chatId, UsdtNetwork network, BigDecimal desiredUsdtAmount) {
        UsdtPaymentConfig cfg = getActiveConfig();
        String destination = resolveDestinationOrThrow(cfg, network);

        BigDecimal minUsdt = cfg.getMinDepositUsdt() != null ? cfg.getMinDepositUsdt() : BigDecimal.ONE;
        if (desiredUsdtAmount == null || desiredUsdtAmount.compareTo(minUsdt) < 0) {
            throw new BusinessException("Số tiền nạp tối thiểu là " + minUsdt.stripTrailingZeros().toPlainString() + " USDT.");
        }

        BigDecimal rate = cfg.getExchangeRateVnd();
        BigDecimal baseUsdt = desiredUsdtAmount.setScale(2, RoundingMode.HALF_UP);
        BigDecimal vndAmount = baseUsdt.multiply(rate).setScale(0, RoundingMode.DOWN);
        int timeoutMin = resolveTimeoutMinutes(cfg);

        UsdtPaymentRequest created = insertWithUniqueAmountRetry(network, baseUsdt, uniqueUsdt -> {
            long pendingDeposits = requestRepository.countByCustomerTelegramIdAndStatusAndPurpose(chatId, "PENDING", PURPOSE_DEPOSIT);
            if (pendingDeposits >= MAX_PENDING_DEPOSITS_PER_CUSTOMER) {
                throw new BusinessException("Bạn đang có " + pendingDeposits + " yêu cầu nạp USDT đang chờ thanh toán. Vui lòng hoàn tất hoặc hủy bớt trước khi tạo mới.");
            }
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
            return requestRepository.saveAndFlush(req);
        });
        notifyNewPendingRequestAfterCommit(network);
        return created;
    }

    public UsdtPaymentRequest createOrderPaymentRequest(long chatId, OrderTable order, UsdtNetwork network) {
        UsdtPaymentConfig cfg = getActiveConfig();
        String destination = resolveDestinationOrThrow(cfg, network);

        BigDecimal rate = cfg.getExchangeRateVnd();
        BigDecimal vndAmount = order.getTotalAmount();
        BigDecimal baseUsdt = vndAmount.divide(rate, 2, RoundingMode.CEILING);
        if (baseUsdt.compareTo(new BigDecimal("0.01")) < 0) {
            baseUsdt = new BigDecimal("0.01");
        }
        int timeoutMin = resolveTimeoutMinutes(cfg);
        final BigDecimal finalBaseUsdt = baseUsdt;

        UsdtPaymentRequest created = insertWithUniqueAmountRetry(network, finalBaseUsdt, uniqueUsdt -> {
            UsdtPaymentRequest req = UsdtPaymentRequest.builder()
                    .requestCode("USDT_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT))
                    .purpose(PURPOSE_ORDER)
                    .orderCode(order.getOrderCode())
                    .customerTelegramId(chatId)
                    .network(network.getCode())
                    .walletAddress(destination)
                    .vndAmount(vndAmount)
                    .exchangeRateVnd(rate)
                    .baseUsdtAmount(finalBaseUsdt.setScale(4, RoundingMode.HALF_UP))
                    .expectedUsdtAmount(uniqueUsdt)
                    .status("PENDING")
                    .expiresAt(LocalDateTime.now().plusMinutes(timeoutMin))
                    .build();
            return requestRepository.saveAndFlush(req);
        });
        notifyNewPendingRequestAfterCommit(network);
        return created;
    }

    private UsdtPaymentRequest insertWithUniqueAmountRetry(
            UsdtNetwork network,
            BigDecimal baseUsdt,
            java.util.function.Function<BigDecimal, UsdtPaymentRequest> saver
    ) {
        for (int attempt = 0; attempt < MAX_UNIQUE_AMOUNT_INSERT_RETRIES; attempt++) {
            try {
                if (transactionTemplate != null) {
                    return transactionTemplate.execute(status -> {
                        BigDecimal uniqueUsdt = allocateUniqueUsdtAmount(network, baseUsdt);
                        return saver.apply(uniqueUsdt);
                    });
                } else {
                    BigDecimal uniqueUsdt = allocateUniqueUsdtAmount(network, baseUsdt);
                    return saver.apply(uniqueUsdt);
                }
            } catch (DataIntegrityViolationException ex) {
                log.warn("Va chạm số tiền định danh USDT ({}), thử cấp lại (lần {}/{})",
                        network, attempt + 1, MAX_UNIQUE_AMOUNT_INSERT_RETRIES);
            }
        }
        throw new BusinessException("Hệ thống đang có nhiều giao dịch USDT đồng thời. Vui lòng thử lại sau vài giây.");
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

    public boolean isTransactionAlreadyRecorded(UsdtNetwork network, String eventId) {
        if (eventId == null || eventId.isBlank()) return true;
        if (requestRepository.existsByTxHash(eventId)) return true;
        if (webhookEventRepository != null && network != null) {
            String provider = "USDT_" + network.getCode();
            if (webhookEventRepository.existsByProviderAndProviderTransactionId(provider, truncate100(eventId))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Ghi nhận giao dịch không xác định được chủ sở hữu duy nhất hoặc cần đối soát thủ công
     * vào bảng payment_webhook_event (hiển thị ngay tại Web Admin -> Đối soát thanh toán).
     * TUYỆT ĐỐI KHÔNG tự động cộng tiền khi chủ sở hữu mơ hồ!
     */
    @Transactional
    public void recordManualReviewEvent(UsdtNetwork network, IncomingUsdtTx tx, String errorCode,
                                        String referenceCode, String reason) {
        if (tx == null || network == null) return;
        String provider = "USDT_" + network.getCode();
        String providerTxId = truncate100(tx.txHash());
        if (webhookEventRepository != null && webhookEventRepository.existsByProviderAndProviderTransactionId(provider, providerTxId)) {
            return;
        }

        BigDecimal rate = getActiveConfig().getExchangeRateVnd();
        if (rate == null || rate.signum() <= 0) {
            rate = new BigDecimal("25500");
        }
        BigDecimal vndEquivalent = tx.amountUsdt().multiply(rate).setScale(0, RoundingMode.DOWN);
        String rawInfo = String.format("Mạng: %s | Số tiền: %s USDT | TxHash: %s%s | Lý do: %s",
                network.getCode(),
                tx.amountUsdt().stripTrailingZeros().toPlainString(),
                tx.rawTxHash(),
                (tx.note() != null && !tx.note().isBlank()) ? " | Note: " + tx.note() : "",
                reason);

        if (webhookEventRepository != null) {
            try {
                webhookEventRepository.saveAndFlush(PaymentWebhookEvent.builder()
                        .provider(provider)
                        .providerTransactionId(providerTxId)
                        .referenceCode(referenceCode)
                        .amount(vndEquivalent)
                        .status("REVIEW_REQUIRED")
                        .errorCode(errorCode)
                        .rawContent(rawInfo)
                        .build());
            } catch (DataIntegrityViolationException ignored) {
                return; // Instance khác vừa ghi sự kiện này
            }
        }

        notificationService.createNotification(
                "Giao dịch USDT cần đối soát",
                "Nhận " + tx.amountUsdt().stripTrailingZeros().toPlainString() + " USDT (" + network.getCode()
                        + ") — " + reason + ". Vào tab Đối soát thanh toán để xử lý.",
                "ORDER",
                referenceCode != null ? referenceCode : truncateHash(tx.rawTxHash())
        );
    }

    @Transactional
    public boolean settleMatchedTransaction(Long requestId, IncomingUsdtTx tx) {
        return settleMatchedTransaction(requestId, tx, MatchKind.EXACT_OR_OVERPAID);
    }

    @Transactional
    public boolean settleMatchedTransaction(Long requestId, IncomingUsdtTx tx, MatchKind matchKind) {
        if (requestId == null || tx == null || tx.txHash() == null || tx.txHash().isBlank()
                || matchKind == null || matchKind == MatchKind.NONE) {
            return false;
        }
        if (requestRepository.existsByTxHash(tx.txHash())) {
            return false;
        }

        // Thứ tự khóa chuẩn toàn cục: UsdtPaymentRequest TRƯỚC -> OrderTable SAU (tránh deadlock với confirmOrderManually)
        UsdtPaymentRequest req = requestRepository.findByIdForUpdate(requestId).orElse(null);
        if (req == null) {
            return false;
        }
        String currentStatus = req.getStatus();
        boolean isPending = "PENDING".equals(currentStatus);
        boolean isManuallyConfirmed = "MANUALLY_CONFIRMED".equals(currentStatus);
        boolean isExpiredLate = "EXPIRED".equals(currentStatus) && (req.getTxHash() == null || req.getTxHash().isBlank());
        if (!isPending && !isExpiredLate && !isManuallyConfirmed) {
            return false;
        }

        Long chatId = req.getCustomerTelegramId();
        Integer qrMsgId = req.getTelegramMessageId();
        String network = req.getNetwork();
        UsdtNetwork netEnum = UsdtNetwork.fromCode(network);
        BigDecimal rate = req.getExchangeRateVnd();
        BigDecimal actualVnd = tx.amountUsdt().multiply(rate).setScale(0, RoundingMode.DOWN);
        String usdtStr = tx.amountUsdt().stripTrailingZeros().toPlainString();

        // Chặn tuyệt đối cộng tiền 2 lần khi đơn đã được Admin duyệt tay trước đó!
        if (isManuallyConfirmed) {
            req.setStatus("REVIEW_REQUIRED");
            req.setTxHash(tx.txHash());
            req.setReceivedUsdtAmount(tx.amountUsdt());
            req.setPaidAt(LocalDateTime.now());
            req.setAdminNote("Nhận " + usdtStr + " USDT (" + tx.rawTxHash()
                    + ") cho đơn đã được Admin duyệt tay trước đó. Chuyển sang đối soát, KHÔNG tự cộng ví.");
            requestRepository.saveAndFlush(req);

            if (netEnum != null) {
                recordManualReviewEvent(netEnum, tx, "ORDER_CONFIRMED_MANUALLY",
                        req.getOrderCode() != null ? req.getOrderCode() : req.getRequestCode(),
                        "đơn " + req.getOrderCode() + " đã được Admin duyệt tay trước đó (không tự cộng ví)");
            }
            return true;
        }

        // 1. Giao dịch đến muộn (đơn đã EXPIRED) -> kiểm tra OrderTable không bị duyệt tay rồi cộng ví
        if (isExpiredLate) {
            if (PURPOSE_ORDER.equals(req.getPurpose()) && req.getOrderCode() != null) {
                OrderTable lateOrder = orderRepository.findByOrderCodeForUpdate(req.getOrderCode()).orElse(null);
                if (lateOrder != null && Boolean.TRUE.equals(lateOrder.getPaymentConfirmedManually())) {
                    req.setStatus("REVIEW_REQUIRED");
                    req.setTxHash(tx.txHash());
                    req.setReceivedUsdtAmount(tx.amountUsdt());
                    req.setPaidAt(LocalDateTime.now());
                    req.setAdminNote("Nhận " + usdtStr + " USDT muộn nhưng đơn đã duyệt tay (ref: "
                            + lateOrder.getManualPaymentRef() + "). Chờ đối soát.");
                    requestRepository.saveAndFlush(req);
                    if (netEnum != null) {
                        recordManualReviewEvent(netEnum, tx, "ORDER_CONFIRMED_MANUALLY", req.getOrderCode(),
                                "đơn " + req.getOrderCode() + " đã được Admin duyệt tay trước đó");
                    }
                    return true;
                }
            }

            req.setStatus("LATE_CREDITED");
            req.setTxHash(tx.txHash());
            req.setReceivedUsdtAmount(tx.amountUsdt());
            req.setPaidAt(LocalDateTime.now());
            req.setAdminNote("Giao dịch đến muộn sau khi hết hạn (" + usdtStr + " USDT). Đã cộng +"
                    + String.format("%,d", actualVnd.longValue()) + "đ vào ví khách.");
            requestRepository.saveAndFlush(req);

            WalletTransaction lateTx = walletService.deposit(
                    chatId,
                    actualVnd,
                    req.getRequestCode() + "_LATE",
                    "USDT_LATE_" + network + "_" + tx.txHash()
            );

            notificationService.createNotification(
                    "Nhận USDT đến muộn",
                    "Yêu cầu " + req.getRequestCode() + " nhận " + usdtStr + " USDT (" + network
                            + ") sau khi hết hạn. Đã tự động cộng +" + String.format("%,d", actualVnd.longValue()) + "đ vào ví khách.",
                    PURPOSE_DEPOSIT.equals(req.getPurpose()) ? "DEPOSIT" : "ORDER",
                    req.getOrderCode() != null ? req.getOrderCode() : req.getRequestCode()
            );

            afterCommit(() -> {
                if (qrMsgId != null) {
                    messageSender.deleteMessage(null, chatId, qrMsgId);
                }
                BigDecimal newBalance = lateTx != null && lateTx.getBalanceAfter() != null
                        ? lateTx.getBalanceAfter()
                        : walletService.getBalance(chatId);
                boolean en = isEn(chatId);
                messageSender.sendMessageToUser(null, chatId, en
                        ? "ℹ️ We received **" + usdtStr + " USDT** (" + network + ") for `"
                                + (req.getOrderCode() != null ? req.getOrderCode() : req.getRequestCode())
                                + "` after expiration.\n💰 **"
                                + (localeService != null ? localeService.formatBalance(chatId, actualVnd) : usdtStr + " USDT")
                                + "** has been automatically credited to your wallet (New balance: **"
                                + (localeService != null ? localeService.formatBalance(chatId, newBalance) : newBalance.toPlainString()) + "**)."
                        : "ℹ️ Hệ thống vừa nhận **" + usdtStr + " USDT** (" + network + ") cho `"
                                + (req.getOrderCode() != null ? req.getOrderCode() : req.getRequestCode())
                                + "` sau khi đã hết hạn.\n💰 Đã tự động cộng **+" + String.format("%,d", actualVnd.longValue())
                                + "đ** vào ví của bạn (Số dư mới: **" + String.format("%,d", newBalance.longValue()) + "đ**).");
            });
            return true;
        }

        // 2. Giao dịch thiếu tiền (xác định chắc chắn chủ sở hữu qua mã ghi chú Binance) -> hủy đơn + cộng phần thực nhận vào ví
        if (matchKind == MatchKind.UNDERPAID) {
            req.setStatus("UNDERPAID");
            req.setTxHash(tx.txHash());
            req.setReceivedUsdtAmount(tx.amountUsdt());
            req.setPaidAt(LocalDateTime.now());
            req.setAdminNote("Khách chuyển thiếu: nhận " + usdtStr + " USDT (yêu cầu "
                    + req.getExpectedUsdtAmount().toPlainString() + " USDT). Đã cộng +"
                    + String.format("%,d", actualVnd.longValue()) + "đ vào ví khách.");
            requestRepository.saveAndFlush(req);

            if (PURPOSE_ORDER.equals(req.getPurpose()) && req.getOrderCode() != null) {
                cancellationService.cancelPendingOrder(req.getOrderCode(), "CANCELLED_UNDERPAID");
            }

            WalletTransaction underpaidTx = walletService.deposit(
                    chatId,
                    actualVnd,
                    req.getRequestCode() + "_UNDERPAID",
                    "USDT_UNDERPAID_" + network + "_" + tx.txHash()
            );

            notificationService.createNotification(
                    "Thanh toán USDT thiếu tiền",
                    "Yêu cầu " + req.getRequestCode() + " chỉ nhận " + usdtStr + " / "
                            + req.getExpectedUsdtAmount().toPlainString() + " USDT (" + network
                            + "). Đã cộng +" + String.format("%,d", actualVnd.longValue()) + "đ vào ví khách.",
                    PURPOSE_DEPOSIT.equals(req.getPurpose()) ? "DEPOSIT" : "ORDER",
                    req.getOrderCode() != null ? req.getOrderCode() : req.getRequestCode()
            );

            afterCommit(() -> {
                if (qrMsgId != null) {
                    messageSender.deleteMessage(null, chatId, qrMsgId);
                }
                BigDecimal newBalance = underpaidTx != null && underpaidTx.getBalanceAfter() != null
                        ? underpaidTx.getBalanceAfter()
                        : walletService.getBalance(chatId);
                boolean en = isEn(chatId);
                messageSender.sendMessageToUser(null, chatId, en
                        ? "⚠️ **UNDERPAID USDT TRANSFER**\n\n"
                                + "• Received: **" + usdtStr + " USDT** (Expected: **" + req.getExpectedUsdtAmount().toPlainString() + " USDT**)\n"
                                + "• The received amount has been credited to your wallet.\n"
                                + "• New wallet balance: **" + (localeService != null ? localeService.formatBalance(chatId, newBalance) : newBalance.toPlainString()) + "**"
                        : "⚠️ **CHUYỂN THIẾU USDT**\n\n"
                                + "• Đã nhận: **" + usdtStr + " USDT** (Yêu cầu: **" + req.getExpectedUsdtAmount().toPlainString() + " USDT**)\n"
                                + "• Hệ thống đã hủy yêu cầu và tự động cộng **+" + String.format("%,d", actualVnd.longValue()) + "đ** vào ví của bạn.\n"
                                + "• Số dư ví mới: **" + String.format("%,d", newBalance.longValue()) + "đ**");
            });
            return true;
        }

        // 3. Giao dịch khớp đủ hoặc thừa (EXACT_OR_OVERPAID)
        if (PURPOSE_DEPOSIT.equals(req.getPurpose())) {
            req.setStatus("PAID");
            req.setTxHash(tx.txHash());
            req.setReceivedUsdtAmount(tx.amountUsdt());
            req.setPaidAt(LocalDateTime.now());
            requestRepository.saveAndFlush(req);

            BigDecimal creditVnd = tx.amountUsdt().compareTo(req.getExpectedUsdtAmount()) > 0
                    ? actualVnd
                    : req.getVndAmount();

            WalletTransaction depositTx = walletService.deposit(
                    chatId,
                    creditVnd,
                    req.getRequestCode(),
                    "USDT_" + network + "_" + tx.txHash()
            );

            notificationService.createNotification(
                    "Nạp USDT thành công",
                    "Khách ID " + chatId + " vừa nạp " + usdtStr + " USDT (" + network + ") → +"
                            + String.format("%,d", creditVnd.longValue()) + "đ vào ví.",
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
                                + "• Quy đổi cộng ví: **+" + String.format("%,d", creditVnd.longValue()) + "đ**\n"
                                + "• Số dư ví mới: **" + String.format("%,d", newBalance.longValue()) + "đ**\n"
                                + "• Mã giao dịch: `" + req.getRequestCode() + "`";
                messageSender.sendMessageToUser(null, chatId, msg);
            });
            return true;
        }

        if (PURPOSE_ORDER.equals(req.getPurpose()) && req.getOrderCode() != null) {
            BigDecimal orderVnd = req.getVndAmount();
            OrderTable order = orderRepository.findByOrderCodeForUpdate(req.getOrderCode()).orElse(null);

            // Chặn cộng ví 2 lần nếu đơn đã được Admin duyệt tay trước đó!
            if (order != null && !"PENDING".equals(order.getStatus()) && Boolean.TRUE.equals(order.getPaymentConfirmedManually())) {
                req.setStatus("REVIEW_REQUIRED");
                req.setTxHash(tx.txHash());
                req.setReceivedUsdtAmount(tx.amountUsdt());
                req.setPaidAt(LocalDateTime.now());
                req.setAdminNote("Đơn " + req.getOrderCode() + " đã được Admin duyệt tay (mã: "
                        + order.getManualPaymentRef() + "). Chuyển sang đối soát, không tự cộng ví.");
                requestRepository.saveAndFlush(req);
                if (netEnum != null) {
                    recordManualReviewEvent(netEnum, tx, "ORDER_CONFIRMED_MANUALLY", req.getOrderCode(),
                            "đơn " + req.getOrderCode() + " đã được Admin duyệt tay trước đó");
                }
                return true;
            }

            req.setStatus("PAID");
            req.setTxHash(tx.txHash());
            req.setReceivedUsdtAmount(tx.amountUsdt());
            req.setPaidAt(LocalDateTime.now());
            requestRepository.saveAndFlush(req);

            if (order == null || !"PENDING".equals(order.getStatus())) {
                WalletTransaction fallbackTx = walletService.deposit(
                        chatId,
                        actualVnd,
                        req.getOrderCode() + "_USDT_LATE",
                        "USDT_LATE_" + network + "_" + tx.txHash()
                );
                notificationService.createNotification(
                        "Nhận USDT cho đơn đã hết hạn",
                        "Đơn #" + req.getOrderCode() + " nhận " + usdtStr + " USDT (" + network
                                + ") khi đã hết hạn. Đã tự động cộng +" + String.format("%,d", actualVnd.longValue()) + "đ vào ví khách.",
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
                    boolean en = isEn(chatId);
                    messageSender.sendMessageToUser(null, chatId, en
                            ? "ℹ️ We received **" + usdtStr + " USDT** (" + network + ") for order `" + req.getOrderCode()
                                    + "` after it was cancelled/expired.\n💰 The amount has been credited to your wallet (New balance: **"
                                    + (localeService != null ? localeService.formatBalance(chatId, newBalance) : newBalance.toPlainString()) + "**)."
                            : "ℹ️ Hệ thống vừa nhận **" + usdtStr + " USDT** (" + network + ") cho đơn `" + req.getOrderCode()
                                    + "` nhưng đơn đã hết hạn/hủy.\n💰 Tiền đã được tự động cộng **+" + String.format("%,d", actualVnd.longValue())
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
                        orderVnd,
                        "USDT-" + network + " (" + usdtStr + " USDT) " + truncateHash(tx.rawTxHash()),
                        false
                );
            }

            BigDecimal surplusUsdt = tx.amountUsdt().subtract(req.getExpectedUsdtAmount());
            if (surplusUsdt.compareTo(SURPLUS_THRESHOLD_USDT) >= 0) {
                BigDecimal surplusVnd = surplusUsdt.multiply(rate).setScale(0, RoundingMode.DOWN);
                if (surplusVnd.signum() > 0) {
                    walletService.deposit(
                            chatId,
                            surplusVnd,
                            req.getOrderCode() + "_USDT_SURPLUS",
                            "USDT_SURPLUS_" + network + "_" + tx.txHash()
                    );
                    req.setAdminNote("Khách chuyển thừa " + surplusUsdt.stripTrailingZeros().toPlainString()
                            + " USDT. Đã cộng +" + String.format("%,d", surplusVnd.longValue()) + "đ vào ví khách.");
                    requestRepository.save(req);

                    afterCommit(() -> {
                        boolean en = isEn(chatId);
                        messageSender.sendMessageToUser(null, chatId, en
                                ? "💰 You overpaid by **" + surplusUsdt.stripTrailingZeros().toPlainString()
                                        + " USDT** on order `" + req.getOrderCode() + "`. The extra amount has been credited to your wallet!"
                                : "💰 Bạn chuyển thừa **" + surplusUsdt.stripTrailingZeros().toPlainString()
                                        + " USDT** cho đơn `" + req.getOrderCode() + "`. Hệ thống đã tự động cộng **+"
                                        + String.format("%,d", surplusVnd.longValue()) + "đ** vào ví của bạn!");
                    });
                }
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
        return evaluateMatch(req, tx) == MatchKind.EXACT_OR_OVERPAID;
    }

    public static MatchKind evaluateMatch(UsdtPaymentRequest req, IncomingUsdtTx tx) {
        if (req == null || tx == null || tx.amountUsdt() == null || req.getExpectedUsdtAmount() == null) {
            return MatchKind.NONE;
        }
        if (!req.getNetwork().equalsIgnoreCase(tx.network().getCode())) {
            return MatchKind.NONE;
        }

        if (req.getCreatedAt() != null && tx.timestamp() != null) {
            Instant createdInstant = req.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant();
            if (tx.timestamp().isBefore(createdInstant.minusSeconds(180))) {
                return MatchKind.NONE;
            }
        }

        // So sánh chính xác giá trị token, tuyệt đối KHÔNG dùng HALF_UP làm tròn lên để xác nhận thanh toán!
        if (tx.amountUsdt().compareTo(req.getExpectedUsdtAmount()) == 0) {
            return MatchKind.EXACT_OR_OVERPAID;
        }

        // Binance Pay: khớp theo mã requestCode trong ghi chú (note)
        if (UsdtNetwork.BINANCE == tx.network()
                && tx.note() != null && !tx.note().isBlank()
                && req.getRequestCode() != null
                && tx.note().toUpperCase(Locale.ROOT).contains(req.getRequestCode().toUpperCase(Locale.ROOT))) {
            return tx.amountUsdt().compareTo(req.getBaseUsdtAmount()) >= 0
                    ? MatchKind.EXACT_OR_OVERPAID
                    : MatchKind.UNDERPAID;
        }

        return MatchKind.NONE;
    }

    /**
     * Cấp hậu tố 4 chữ số thập phân duy nhất (0.0001 .. 0.0099) không trùng với bất kỳ
     * yêu cầu PENDING nào VÀ cũng không tái sử dụng số lẻ của đơn vừa EXPIRED/CANCELLED trong 90 phút qua
     * (triệt tiêu nguy cơ 2 khách dùng lại cùng số lẻ khi khách đầu chuyển muộn).
     */
    private BigDecimal allocateUniqueUsdtAmount(UsdtNetwork network, BigDecimal baseUsdt2Decimals) {
        List<UsdtPaymentRequest> active = requestRepository.findByStatusAndNetworkOrderByCreatedAtAsc("PENDING", network.getCode());
        List<UsdtPaymentRequest> recentCooldown = requestRepository.findByNetworkAndStatusInAndCreatedAtAfter(
                network.getCode(),
                List.of("EXPIRED", "CANCELLED", "MANUALLY_CONFIRMED"),
                LocalDateTime.now().minusMinutes(AMOUNT_REUSE_COOLDOWN_MINUTES)
        );

        Set<BigDecimal> usedAmounts = new HashSet<>();
        for (UsdtPaymentRequest r : active) {
            if (r.getExpectedUsdtAmount() != null) {
                usedAmounts.add(r.getExpectedUsdtAmount().setScale(4, RoundingMode.HALF_UP));
            }
        }
        Set<BigDecimal> recentAmounts = new HashSet<>();
        if (recentCooldown != null) {
            for (UsdtPaymentRequest r : recentCooldown) {
                if (r.getExpectedUsdtAmount() != null) {
                    recentAmounts.add(r.getExpectedUsdtAmount().setScale(4, RoundingMode.HALF_UP));
                }
            }
        }

        BigDecimal base4 = baseUsdt2Decimals.setScale(4, RoundingMode.HALF_UP);
        // Ưu tiên tuyệt đối số lẻ chưa dùng cả trong PENDING lẫn cooldown 90 phút
        for (int attempt = 0; attempt < 120; attempt++) {
            int suffix = 1 + RANDOM.nextInt(99);
            BigDecimal candidate = base4.add(BigDecimal.valueOf(suffix, 4)).setScale(4, RoundingMode.HALF_UP);
            if (!usedAmounts.contains(candidate) && !recentAmounts.contains(candidate)) {
                return candidate;
            }
        }
        for (int suffix = 1; suffix <= 99; suffix++) {
            BigDecimal candidate = base4.add(BigDecimal.valueOf(suffix, 4)).setScale(4, RoundingMode.HALF_UP);
            if (!usedAmounts.contains(candidate) && !recentAmounts.contains(candidate)) {
                return candidate;
            }
        }
        // Nếu cả 99 slot đều nằm trong cooldown 90 phút (rất hiếm), cho phép slot không nằm trong PENDING
        // (nếu sau đó có >1 ứng viên khớp cùng lúc, scheduler sẽ đẩy sang REVIEW_REQUIRED thay vì cộng nhầm)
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

    private static String truncate100(String s) {
        if (s == null) return "";
        return s.length() <= 100 ? s : s.substring(0, 100);
    }

    private static String truncateHash(String txHash) {
        if (txHash == null) return "";
        return txHash.length() > 16 ? txHash.substring(0, 10) + "..." + txHash.substring(txHash.length() - 6) : txHash;
    }

    private void notifyNewPendingRequestAfterCommit(UsdtNetwork network) {
        if (pollingScheduler != null && network != null) {
            afterCommit(() -> pollingScheduler.onNewPendingRequest(network));
        }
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
