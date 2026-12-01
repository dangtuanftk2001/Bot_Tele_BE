package com.botshop.supplier.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.MenuBuilder;
import com.botshop.supplier.client.CanBoSoApiClient;
import com.botshop.supplier.client.LeHaiApiClient;
import com.botshop.supplier.client.QuangTrucApiClient;
import com.botshop.supplier.client.RoboticvnApiClient;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.CanBoSoApiDtos;
import com.botshop.supplier.dto.LeHaiApiDtos;
import com.botshop.supplier.dto.QuangTrucApiDtos;
import com.botshop.supplier.dto.RoboticvnApiDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
public class SupplierFulfillmentWorker {

    private final SupplierFulfillmentTxService txService;
    private final SupplierConfigRepository supplierConfigRepository;
    private final SupplierApiClient apiClient;
    private final SupplierPricingService pricingService;
    private final SupplierSyncService supplierSyncService;
    private final BotMessageSender messageSender;
    private final RoboticvnApiClient roboticvnApiClient;
    private final QuangTrucApiClient quangTrucApiClient;
    private final CanBoSoApiClient canBoSoApiClient;
    private final LeHaiApiClient leHaiApiClient;

    public SupplierFulfillmentWorker(SupplierFulfillmentTxService txService,
                                     SupplierConfigRepository supplierConfigRepository,
                                     SupplierApiClient apiClient,
                                     SupplierPricingService pricingService,
                                     SupplierSyncService supplierSyncService,
                                     BotMessageSender messageSender) {
        this(txService, supplierConfigRepository, apiClient, pricingService, supplierSyncService, messageSender, null, null, null, null);
    }

    public SupplierFulfillmentWorker(SupplierFulfillmentTxService txService,
                                     SupplierConfigRepository supplierConfigRepository,
                                     SupplierApiClient apiClient,
                                     SupplierPricingService pricingService,
                                     SupplierSyncService supplierSyncService,
                                     BotMessageSender messageSender,
                                     RoboticvnApiClient roboticvnApiClient) {
        this(txService, supplierConfigRepository, apiClient, pricingService, supplierSyncService, messageSender, roboticvnApiClient, null, null, null);
    }

    public SupplierFulfillmentWorker(SupplierFulfillmentTxService txService,
                                     SupplierConfigRepository supplierConfigRepository,
                                     SupplierApiClient apiClient,
                                     SupplierPricingService pricingService,
                                     SupplierSyncService supplierSyncService,
                                     BotMessageSender messageSender,
                                     RoboticvnApiClient roboticvnApiClient,
                                     QuangTrucApiClient quangTrucApiClient) {
        this(txService, supplierConfigRepository, apiClient, pricingService, supplierSyncService, messageSender, roboticvnApiClient, quangTrucApiClient, null, null);
    }

    public SupplierFulfillmentWorker(SupplierFulfillmentTxService txService,
                                     SupplierConfigRepository supplierConfigRepository,
                                     SupplierApiClient apiClient,
                                     SupplierPricingService pricingService,
                                     SupplierSyncService supplierSyncService,
                                     BotMessageSender messageSender,
                                     RoboticvnApiClient roboticvnApiClient,
                                     QuangTrucApiClient quangTrucApiClient,
                                     CanBoSoApiClient canBoSoApiClient) {
        this(txService, supplierConfigRepository, apiClient, pricingService, supplierSyncService, messageSender, roboticvnApiClient, quangTrucApiClient, canBoSoApiClient, null);
    }

    @Autowired
    public SupplierFulfillmentWorker(SupplierFulfillmentTxService txService,
                                     SupplierConfigRepository supplierConfigRepository,
                                     SupplierApiClient apiClient,
                                     SupplierPricingService pricingService,
                                     SupplierSyncService supplierSyncService,
                                     BotMessageSender messageSender,
                                     @Autowired(required = false) RoboticvnApiClient roboticvnApiClient,
                                     @Autowired(required = false) QuangTrucApiClient quangTrucApiClient,
                                     @Autowired(required = false) CanBoSoApiClient canBoSoApiClient,
                                     @Autowired(required = false) LeHaiApiClient leHaiApiClient) {
        this.txService = txService;
        this.supplierConfigRepository = supplierConfigRepository;
        this.apiClient = apiClient;
        this.pricingService = pricingService;
        this.supplierSyncService = supplierSyncService;
        this.messageSender = messageSender;
        this.roboticvnApiClient = roboticvnApiClient;
        this.quangTrucApiClient = quangTrucApiClient;
        this.canBoSoApiClient = canBoSoApiClient;
        this.leHaiApiClient = leHaiApiClient;
    }

    @Scheduled(fixedDelay = 3000)
    public void processFulfillmentOutbox() {
        String token = UUID.randomUUID().toString();
        List<SupplierFulfillmentTxService.ClaimedJob> jobs = txService.claimBatch(token);
        if (jobs.isEmpty()) return;

        for (SupplierFulfillmentTxService.ClaimedJob job : jobs) {
            try {
                SupplierConfig supplier = supplierConfigRepository.findById(job.supplierId()).orElse(null);
                if (supplier == null || !Boolean.TRUE.equals(supplier.getIsActive())) {
                    SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                            job,
                            SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                            "Cấu hình nguồn hàng #" + job.supplierId() + " đang tắt hoặc không tồn tại",
                            null, null);
                    notifyAfterRefund(refund);
                    continue;
                }

                if ("BUFF_TOKEN".equalsIgnoreCase(job.fulfillmentType())) {
                    handleBuffTokenJob(job, supplier);
                } else if ("RENEW_ACCOUNT".equalsIgnoreCase(job.fulfillmentType())) {
                    handleQuangTrucRenewJob(job, supplier);
                } else {
                    handleBuyProductJob(job, supplier);
                }
            } catch (Exception ex) {
                log.error("Unexpected error processing supplier fulfillment outbox #{}: {}", job.outboxId(), ex.getMessage(), ex);
                String alert = txService.markReviewRequired(job, "Lỗi hệ thống khi xử lý nguồn hàng: " + ex.getMessage(), null, null);
                if (alert != null) {
                    supplierSyncService.sendAdminTelegramAlert("⚠️ *CẦN KIỂM TRA ĐƠN NGUỒN*\n\n" + alert);
                }
            }
        }
    }

    private void handleBuyProductJob(SupplierFulfillmentTxService.ClaimedJob job, SupplierConfig supplier) {
        if (RoboticvnApiClient.PROVIDER_TYPE.equalsIgnoreCase(supplier.getProviderType())) {
            handleRoboticvnBuyProductJob(job, supplier);
            return;
        }
        if (QuangTrucApiClient.PROVIDER_TYPE.equalsIgnoreCase(supplier.getProviderType())) {
            handleQuangTrucBuyProductJob(job, supplier);
            return;
        }
        if (CanBoSoApiClient.PROVIDER_TYPE.equalsIgnoreCase(supplier.getProviderType())) {
            handleCanBoSoBuyProductJob(job, supplier);
            return;
        }
        if (LeHaiApiClient.PROVIDER_TYPE.equalsIgnoreCase(supplier.getProviderType())) {
            handleLeHaiBuyProductJob(job, supplier);
            return;
        }
        if (job.externalProductId() == null || job.quantity() == null || job.quantity() <= 0) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Thiếu externalProductId hoặc quantity cho đơn " + job.orderCode(), null, null);
            notifyAfterRefund(refund);
            return;
        }

        // Bước 1: Kiểm tra nóng tồn kho & giá bán bên nguồn ngay trước khi gọi /api/buy
        SupplierApiDtos.RemoteProduct remote = supplierSyncService.fetchRemoteProduct(supplier, job.externalProductId(), true);
        if (remote == null) {
            if (job.attemptCount() < 2) {
                txService.scheduleRetry(job, 4, "Không lấy được danh sách sản phẩm từ API nguồn để kiểm tra giá");
                return;
            }
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job,
                    SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Không tìm thấy sản phẩm nguồn #" + job.externalProductId() + " hoặc API nguồn không phản hồi",
                    null, null);
            notifyAfterRefund(refund);
            return;
        }

        int liveStock = remote.getStock() != null ? remote.getStock() : 0;
        if (liveStock < job.quantity()) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job,
                    SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    String.format("Sản phẩm nguồn #%d (%s) chỉ còn %d/%d",
                            remote.getId(), remote.getName(), liveStock, job.quantity()),
                    null, remote);
            notifyAfterRefund(refund);
            return;
        }

        BigDecimal liveUnitCost = resolveEffectiveRemoteUnitPrice(remote, job.quantity());
        BigDecimal liveTotalCost = liveUnitCost != null
                ? liveUnitCost.multiply(BigDecimal.valueOf(job.quantity()))
                : null;

        if (pricingService.isPriceIncreaseBlocked(supplier, liveTotalCost, job.expectedMaxCostVnd(), job.soldTotalVnd())) {
            String adminDetail = String.format(
                    "Giá nguồn sản phẩm \"%s\" (#%d) vừa tăng! Giá vốn dự kiến: %,dđ → Giá vốn mới: %,dđ (Giá bán đơn: %,dđ). Đã chặn mua & cập nhật lại giá.",
                    remote.getName(), remote.getId(),
                    job.expectedMaxCostVnd() != null ? job.expectedMaxCostVnd().longValue() : 0L,
                    liveTotalCost != null ? liveTotalCost.longValue() : 0L,
                    job.soldTotalVnd() != null ? job.soldTotalVnd().longValue() : 0L);
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job,
                    SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    adminDetail,
                    null, remote);
            notifyAfterRefund(refund);
            return;
        }

        // Bước 2: Gọi POST /api/buy trừ ví VND bên nguồn
        SupplierApiClient.HttpCallResult<SupplierApiDtos.BuyResponse> buyRes =
                apiClient.buyProductVnd(supplier, job.externalProductId(), job.quantity());

        if (buyRes.transportUncertain()) {
            // Timeout / rớt mạng sau khi gửi request: KHÔNG retry mù tránh mua 2 lần
            String alert = txService.markReviewRequired(
                    job,
                    "Timeout / lỗi kết nối khi gọi /api/buy (" + buyRes.errorMessage() + "). Kiểm tra /api/orders bên nguồn trước khi xử lý.",
                    null,
                    buyRes.rawBody());
            if (alert != null) {
                supplierSyncService.sendAdminTelegramAlert("⚠️ *CẦN KIỂM TRA ĐƠN NGUỒN (TIMEOUT)*\n\n" + alert);
            }
            return;
        }

        if (buyRes.statusCode() == 409 && job.attemptCount() < 2) {
            // Race condition theo docs: safe to retry
            txService.scheduleRetry(job, 2, "HTTP 409 - Hàng vừa được người khác mua, tự thử lại");
            return;
        }

        if (buyRes.is2xx() && buyRes.body() != null && buyRes.body().isSuccess()) {
            txService.completeProductFulfillment(job, buyRes.body(), buyRes.rawBody());
            return;
        }

        // Các mã lỗi xác định không trừ tiền nguồn (400, 403, 404, 409 hết retry, success=false)
        String supplierError = buyRes.errorMessage() != null ? buyRes.errorMessage()
                : (buyRes.body() != null && buyRes.body().getError() != null ? buyRes.body().getError() : "HTTP " + buyRes.statusCode());
        SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                job,
                SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                "API /api/buy từ chối (HTTP " + buyRes.statusCode() + "): " + supplierError,
                buyRes.rawBody(),
                remote);
        notifyAfterRefund(refund);
    }

    private void handleRoboticvnBuyProductJob(SupplierFulfillmentTxService.ClaimedJob job, SupplierConfig supplier) {
        if (roboticvnApiClient == null) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "RoboticvnApiClient chưa được khởi tạo", null, null);
            notifyAfterRefund(refund);
            return;
        }

        // Phase 2: Đã tạo đơn bên Roboticvn (đã trừ ví nguồn) -> poll GET /api/v2/orders/{id}/delivery
        if (job.externalOrderRef() != null && !job.externalOrderRef().isBlank()) {
            SupplierApiClient.HttpCallResult<RoboticvnApiDtos.DeliveryResponse> delRes =
                    roboticvnApiClient.getOrderDelivery(supplier, job.externalOrderRef());
            if (delRes.is2xx() && delRes.body() != null) {
                List<String> credentials = RoboticvnApiClient.formatDeliveryCredentials(delRes.body());
                if (!credentials.isEmpty()) {
                    BigDecimal actualCost = job.actualCostVnd() != null ? job.actualCostVnd() : job.expectedMaxCostVnd();
                    completeRoboticvnOrder(job, supplier, job.externalOrderRef(), actualCost, credentials, delRes.rawBody());
                    return;
                }
            }
            txService.rescheduleProductDeliveryPolling(job,
                    delRes.errorMessage() != null ? "Poll /delivery lỗi: " + delRes.errorMessage() : "Chưa có tài khoản bàn giao");
            return;
        }

        // Phase 1: Kiểm tra realtime quote trước khi đặt đơn trừ ví nguồn
        if (job.externalProductKey() == null || job.externalProductKey().isBlank()
                || job.externalVariantKey() == null || job.externalVariantKey().isBlank()
                || job.quantity() == null || job.quantity() <= 0) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Thiếu mã sản phẩm/biến thể Roboticvn hoặc số lượng cho đơn " + job.orderCode(), null, null);
            notifyAfterRefund(refund);
            return;
        }

        SupplierApiClient.HttpCallResult<RoboticvnApiDtos.ProductQuoteResponse> quoteRes =
                roboticvnApiClient.quoteProductVnd(supplier, job.externalProductKey(), job.externalVariantKey(), job.quantity());
        if (quoteRes.transportUncertain() || quoteRes.statusCode() == 429 || quoteRes.statusCode() >= 500) {
            if (job.attemptCount() < 2) {
                String retryReason = quoteRes.statusCode() == 429
                        ? "Roboticvn /quote HTTP 429 (Rate limit), tự thử lại sau 4s"
                        : "Lỗi tạm thời khi gọi Roboticvn /quote: " + (quoteRes.errorMessage() != null ? quoteRes.errorMessage() : "HTTP " + quoteRes.statusCode());
                txService.scheduleRetry(job, 4, retryReason);
                return;
            }
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Gọi Roboticvn /quote thất bại sau nhiều lần thử: "
                            + (quoteRes.errorMessage() != null ? quoteRes.errorMessage() : "HTTP " + quoteRes.statusCode()),
                    quoteRes.rawBody(), null);
            notifyAfterRefund(refund);
            return;
        }

        if (!quoteRes.is2xx() || quoteRes.body() == null || quoteRes.body().getData() == null) {
            String err = quoteRes.errorMessage() != null ? quoteRes.errorMessage() : "HTTP " + quoteRes.statusCode();
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Roboticvn /quote từ chối: " + err, quoteRes.rawBody(), null);
            notifyAfterRefund(refund);
            return;
        }

        RoboticvnApiDtos.ProductQuote quote = quoteRes.body().getData();
        SupplierApiDtos.RemoteProduct latestSnapshot = new SupplierApiDtos.RemoteProduct();
        latestSnapshot.setExternalProductKey(job.externalProductKey());
        latestSnapshot.setExternalVariantKey(job.externalVariantKey());
        latestSnapshot.setPriceVnd(quote.getUnitPrice());
        latestSnapshot.setStock(quote.getAvailableQuantity() != null ? Math.max(0, quote.getAvailableQuantity()) : 0);

        if (!Boolean.TRUE.equals(quote.getCanPurchase())
                || (quote.getAvailableQuantity() != null && quote.getAvailableQuantity() < job.quantity())) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    String.format("Roboticvn không đủ tồn kho / không thể mua biến thể %s (còn %s, cần %d)",
                            job.externalVariantKey(),
                            quote.getAvailableQuantity() != null ? quote.getAvailableQuantity() : "?",
                            job.quantity()),
                    quoteRes.rawBody(), latestSnapshot);
            notifyAfterRefund(refund);
            return;
        }

        BigDecimal liveTotalCost = quote.getTotal() != null
                ? quote.getTotal()
                : (quote.getUnitPrice() != null ? quote.getUnitPrice().multiply(BigDecimal.valueOf(job.quantity())) : null);
        if (pricingService.isPriceIncreaseBlocked(supplier, liveTotalCost, job.expectedMaxCostVnd(), job.soldTotalVnd())) {
            String adminDetail = String.format(
                    "Giá nguồn Roboticvn biến thể %s vừa tăng! Giá vốn dự kiến: %,dđ → Giá vốn mới: %,dđ (Giá bán đơn: %,dđ). Đã chặn mua & cập nhật lại giá.",
                    job.externalVariantKey(),
                    job.expectedMaxCostVnd() != null ? job.expectedMaxCostVnd().longValue() : 0L,
                    liveTotalCost != null ? liveTotalCost.longValue() : 0L,
                    job.soldTotalVnd() != null ? job.soldTotalVnd().longValue() : 0L);
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    adminDetail, quoteRes.rawBody(), latestSnapshot);
            notifyAfterRefund(refund);
            return;
        }

        // Bước 2: Gọi POST /api/v2/orders trừ ví VND Roboticvn
        SupplierApiClient.HttpCallResult<RoboticvnApiDtos.CheckoutResponse> createRes =
                roboticvnApiClient.createWalletOrderVnd(supplier, job.externalVariantKey(), job.quantity());

        if (createRes.transportUncertain()) {
            String alert = txService.markReviewRequired(
                    job,
                    "Timeout / lỗi kết nối khi gọi Roboticvn POST /api/v2/orders (" + createRes.errorMessage()
                            + "). Kiểm tra danh sách đơn bên Roboticvn trước khi xử lý để tránh mua trùng.",
                    null, createRes.rawBody());
            if (alert != null) {
                supplierSyncService.sendAdminTelegramAlert("⚠️ *CẦN KIỂM TRA ĐƠN ROBOTICVN (TIMEOUT)*\n\n" + alert);
            }
            return;
        }

        if (createRes.statusCode() == 429 && job.attemptCount() < 2) {
            txService.scheduleRetry(job, 5, "Roboticvn HTTP 429 (Rate limit), tự thử lại sau 5s");
            return;
        }

        if (!createRes.is2xx() || createRes.body() == null || createRes.body().getData() == null
                || createRes.body().getData().getOrderId() == null || createRes.body().getData().getOrderId().isBlank()) {
            String supplierErr = createRes.errorMessage() != null ? createRes.errorMessage() : "HTTP " + createRes.statusCode();
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Roboticvn POST /api/v2/orders từ chối (HTTP " + createRes.statusCode() + "): " + supplierErr,
                    createRes.rawBody(), latestSnapshot);
            notifyAfterRefund(refund);
            return;
        }

        RoboticvnApiDtos.CheckoutData checkout = createRes.body().getData();
        String remoteOrderId = checkout.getOrderId().trim();
        BigDecimal actualCost = (checkout.getPayment() != null && checkout.getPayment().getAmount() != null)
                ? checkout.getPayment().getAmount()
                : liveTotalCost;

        // Bước 3: Lấy ngay tài khoản bàn giao từ GET /api/v2/orders/{id}/delivery
        SupplierApiClient.HttpCallResult<RoboticvnApiDtos.DeliveryResponse> delRes =
                roboticvnApiClient.getOrderDelivery(supplier, remoteOrderId);
        if (delRes.is2xx() && delRes.body() != null) {
            List<String> credentials = RoboticvnApiClient.formatDeliveryCredentials(delRes.body());
            if (!credentials.isEmpty()) {
                completeRoboticvnOrder(job, supplier, remoteOrderId, actualCost, credentials, delRes.rawBody());
                return;
            }
        }

        // Đơn đã tạo & trừ ví nguồn nhưng delivery chưa sẵn sàng -> chuyển sang POLLING (tuyệt đối không mua lại/hoàn tiền)
        txService.transitionProductDeliveryToPolling(job, remoteOrderId, actualCost, createRes.rawBody());
    }

    private void completeRoboticvnOrder(SupplierFulfillmentTxService.ClaimedJob job,
                                        SupplierConfig supplier,
                                        String remoteOrderId,
                                        BigDecimal actualCost,
                                        List<String> credentials,
                                        String rawResponse) {
        SupplierApiDtos.BuyOrderInfo orderInfo = new SupplierApiDtos.BuyOrderInfo();
        orderInfo.setOrderGroup(remoteOrderId);
        orderInfo.setQuantity(job.quantity());
        orderInfo.setBonus(0);
        orderInfo.setTotalItems(credentials.size());
        orderInfo.setTotalPrice(actualCost);
        orderInfo.setCurrency("vnd");

        SupplierApiDtos.BuyResponse normalized = new SupplierApiDtos.BuyResponse();
        normalized.setSuccess(true);
        normalized.setOrder(orderInfo);
        normalized.setItems(credentials);

        try {
            SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> balRes = roboticvnApiClient.getWalletBalanceOnly(supplier);
            if (balRes.is2xx() && balRes.body() != null && balRes.body().getBalanceVnd() != null) {
                normalized.setNewBalance(balRes.body().getBalanceVnd());
            } else if (supplier.getLastBalanceVnd() != null && actualCost != null) {
                normalized.setNewBalance(supplier.getLastBalanceVnd().subtract(actualCost).max(BigDecimal.ZERO));
            }
        } catch (Exception ignored) {
            if (supplier.getLastBalanceVnd() != null && actualCost != null) {
                normalized.setNewBalance(supplier.getLastBalanceVnd().subtract(actualCost).max(BigDecimal.ZERO));
            }
        }

        txService.completeProductFulfillment(job, normalized, rawResponse);
    }

    private void handleCanBoSoBuyProductJob(SupplierFulfillmentTxService.ClaimedJob job, SupplierConfig supplier) {
        if (canBoSoApiClient == null) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "CanBoSoApiClient chưa được khởi tạo", null, null);
            notifyAfterRefund(refund);
            return;
        }

        String productKey = job.externalProductKey();
        if (productKey == null || productKey.isBlank() || job.quantity() == null || job.quantity() <= 0) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Thiếu externalProductKey hoặc quantity cho đơn CanBoSo " + job.orderCode(), null, null);
            notifyAfterRefund(refund);
            return;
        }

        // Bước 1: Kiểm tra nóng tồn kho & giá bán bên CanBoSo trước khi gọi POST /purchase
        SupplierApiDtos.RemoteProduct remote = supplierSyncService.fetchCanBoSoRemoteProduct(supplier, productKey, true);
        if (remote == null) {
            if (job.attemptCount() < 2) {
                txService.scheduleRetry(job, 4, "Không lấy được danh sách sản phẩm từ CanBoSo để kiểm tra giá");
                return;
            }
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Không tìm thấy sản phẩm CanBoSo \"" + productKey + "\" hoặc API không phản hồi", null, null);
            notifyAfterRefund(refund);
            return;
        }

        int liveStock = remote.getStock() != null ? remote.getStock() : 0;
        if (liveStock < job.quantity()) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    String.format("Sản phẩm CanBoSo \"%s\" (%s) chỉ còn %d/%d",
                            remote.getName(), productKey, liveStock, job.quantity()),
                    null, remote);
            notifyAfterRefund(refund);
            return;
        }

        BigDecimal liveUnitCost = resolveEffectiveRemoteUnitPrice(remote, job.quantity());
        BigDecimal liveTotalCost = liveUnitCost != null
                ? liveUnitCost.multiply(BigDecimal.valueOf(job.quantity()))
                : null;
        if (pricingService.isPriceIncreaseBlocked(supplier, liveTotalCost, job.expectedMaxCostVnd(), job.soldTotalVnd())) {
            String adminDetail = String.format(
                    "Giá nguồn CanBoSo \"%s\" (%s) vừa tăng! Giá vốn dự kiến: %,dđ → Giá mới: %,dđ (Giá bán đơn: %,dđ). Đã chặn mua & cập nhật lại giá.",
                    remote.getName(), productKey,
                    job.expectedMaxCostVnd() != null ? job.expectedMaxCostVnd().longValue() : 0L,
                    liveTotalCost != null ? liveTotalCost.longValue() : 0L,
                    job.soldTotalVnd() != null ? job.soldTotalVnd().longValue() : 0L);
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    adminDetail, null, remote);
            notifyAfterRefund(refund);
            return;
        }

        // Bước 2: Gọi POST /api/v2/telegram-buyer/purchase kèm Idempotency-Key cố định theo mã đơn (retry an toàn không mua trùng)
        String idemKey = "botshop-canboso-" + job.orderCode();
        SupplierApiClient.HttpCallResult<CanBoSoApiDtos.PurchaseResponse> buyRes =
                canBoSoApiClient.purchaseAccountProduct(supplier, productKey, job.quantity(), idemKey);

        if (buyRes.transportUncertain() || buyRes.statusCode() == 429 || buyRes.statusCode() == 503) {
            if (job.attemptCount() < 3) {
                int delaySec = buyRes.statusCode() == 429 ? 15 : 5;
                txService.scheduleRetry(job, delaySec,
                        "CanBoSo POST /purchase tạm lỗi (" + (buyRes.errorMessage() != null ? buyRes.errorMessage() : "HTTP " + buyRes.statusCode())
                                + "), tự thử lại cùng Idempotency-Key");
                return;
            }
            if (!buyRes.transportUncertain()) {
                SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                        job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                        "CanBoSo POST /purchase báo HTTP " + buyRes.statusCode() + " sau 3 lần thử: " + buyRes.errorMessage(),
                        buyRes.rawBody(), remote);
                notifyAfterRefund(refund);
                return;
            }
            String alert = txService.markReviewRequired(
                    job,
                    "Timeout / lỗi kết nối khi gọi CanBoSo POST /purchase (" + buyRes.errorMessage()
                            + "). Kiểm tra /orders bên CanBoSo trước khi xử lý.",
                    null, buyRes.rawBody());
            if (alert != null) {
                supplierSyncService.sendAdminTelegramAlert("⚠️ *CẦN KIỂM TRA ĐƠN CANBOSO (TIMEOUT)*\n\n" + alert);
            }
            return;
        }

        if (buyRes.is2xx() && buyRes.body() != null && buyRes.body().isSuccess()) {
            CanBoSoApiDtos.PurchaseResponse body = buyRes.body();
            List<String> credentials = body.getDelivery() != null
                    ? CanBoSoApiClient.formatDeliveredAccounts(body.getDelivery().getAccounts())
                    : List.of();
            String remoteOrderCode = body.getOrder() != null ? body.getOrder().getOrderCode() : null;
            BigDecimal actualCost = (body.getPayment() != null && body.getPayment().getAmount() != null)
                    ? body.getPayment().getAmount()
                    : liveTotalCost;

            if (credentials.isEmpty()) {
                String alert = txService.markReviewRequired(
                        job,
                        "CanBoSo đã nhận đơn `" + (remoteOrderCode != null ? remoteOrderCode : "?")
                                + "` (status=" + (body.getOrder() != null ? body.getOrder().getStatus() : "?")
                                + ") nhưng chưa trả danh sách tài khoản trong delivery.accounts — cần kiểm tra & giao thủ công.",
                        remoteOrderCode, buyRes.rawBody());
                if (alert != null) {
                    supplierSyncService.sendAdminTelegramAlert("⚠️ *ĐƠN CANBOSO CHỜ XỬ LÝ THỦ CÔNG*\n\n" + alert);
                }
                return;
            }

            SupplierApiDtos.BuyOrderInfo orderInfo = new SupplierApiDtos.BuyOrderInfo();
            orderInfo.setOrderGroup(remoteOrderCode);
            orderInfo.setQuantity(body.getOrder() != null && body.getOrder().getQuantity() != null
                    ? body.getOrder().getQuantity() : job.quantity());
            orderInfo.setBonus(body.getOrder() != null && body.getOrder().getBonusQuantity() != null
                    ? body.getOrder().getBonusQuantity() : 0);
            orderInfo.setTotalItems(credentials.size());
            orderInfo.setTotalPrice(actualCost);
            orderInfo.setCurrency(body.getPayment() != null ? body.getPayment().getCurrency() : "VND");

            SupplierApiDtos.BuyResponse normalized = new SupplierApiDtos.BuyResponse();
            normalized.setSuccess(true);
            normalized.setOrder(orderInfo);
            normalized.setItems(credentials);
            if (body.getPayment() != null && body.getPayment().getBalance() != null
                    && !"USD".equalsIgnoreCase(body.getPayment().getCurrency())) {
                normalized.setNewBalance(body.getPayment().getBalance());
            }

            txService.completeProductFulfillment(job, normalized, buyRes.rawBody());
            return;
        }

        String supplierErr = buyRes.errorMessage() != null ? buyRes.errorMessage()
                : (buyRes.body() != null && buyRes.body().getMessage() != null ? buyRes.body().getMessage() : "HTTP " + buyRes.statusCode());
        SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                "CanBoSo POST /purchase từ chối (HTTP " + buyRes.statusCode() + "): " + supplierErr,
                buyRes.rawBody(), remote);
        notifyAfterRefund(refund);
    }

    private void handleLeHaiBuyProductJob(SupplierFulfillmentTxService.ClaimedJob job, SupplierConfig supplier) {
        if (leHaiApiClient == null) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "LeHaiApiClient chưa được khởi tạo", null, null);
            notifyAfterRefund(refund);
            return;
        }

        // Phase 2 (chatgpt_business): Đã tạo đơn bên LeHaiPremium -> poll GET /api/telegram-buyer/chatgpt-business/orders/{order_code}
        if (job.externalOrderRef() != null && !job.externalOrderRef().isBlank()) {
            SupplierApiClient.HttpCallResult<LeHaiApiDtos.ChatGptBusinessOrderResponse> detailRes =
                    leHaiApiClient.getChatGptBusinessOrder(supplier, job.externalOrderRef());
            if (!detailRes.is2xx() || detailRes.body() == null || !detailRes.body().isSuccess()) {
                txService.rescheduleLeHaiPolling(job,
                        "Poll LeHai GET /chatgpt-business/orders/" + job.externalOrderRef()
                                + " lỗi: " + detailRes.errorMessage());
                return;
            }
            LeHaiApiDtos.ChatGptBusinessOrderResponse orderRes = detailRes.body();
            String st = orderRes.getStatus() != null ? orderRes.getStatus().trim().toLowerCase() : "";
            boolean isTerminal = Boolean.TRUE.equals(orderRes.getTerminal())
                    || "completed".equals(st) || "manual_review".equals(st)
                    || "refunded".equals(st) || "failed".equals(st);
            if (!isTerminal) {
                txService.rescheduleLeHaiPolling(job, null);
                return;
            }
            if ("VND".equalsIgnoreCase(orderRes.getWalletCurrency()) && orderRes.getBalance() != null) {
                supplierSyncService.updateCachedBalance(job.supplierId(), orderRes.getBalance());
            }
            BigDecimal actualCost = job.actualCostVnd() != null
                    ? job.actualCostVnd()
                    : ("VND".equalsIgnoreCase(orderRes.getWalletCurrency()) ? orderRes.getAmount() : null);
            SupplierFulfillmentTxService.RefundOutcome refund =
                    txService.completeLeHaiChatGptBusinessOrderDone(job, orderRes, actualCost, detailRes.rawBody());
            notifyAfterRefund(refund);
            if ("manual_review".equals(st)) {
                supplierSyncService.sendAdminTelegramAlert("⚠️ *ĐƠN LEHAIPREMIUM MANUAL_REVIEW*\n\n"
                        + "• *Mã đơn:* `" + job.orderCode() + "`\n"
                        + "• *Mã nguồn:* `" + job.externalOrderRef() + "`\n"
                        + "• *Chi tiết:* " + (orderRes.getMessage() != null ? orderRes.getMessage() : "Cần kiểm tra thủ công trên LeHaiPremium"));
            }
            return;
        }

        // Phase 1: Kiểm tra nóng tồn kho & giá bán trước khi gọi API mua
        String productKey = job.externalProductKey();
        if (productKey == null || productKey.isBlank() || job.quantity() == null || job.quantity() <= 0) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Thiếu externalProductKey hoặc quantity cho đơn LeHaiPremium " + job.orderCode(), null, null);
            notifyAfterRefund(refund);
            return;
        }

        SupplierApiDtos.RemoteProduct remote = supplierSyncService.fetchLeHaiRemoteProduct(supplier, productKey, true);
        if (remote == null) {
            if (job.attemptCount() < 2) {
                txService.scheduleRetry(job, 4, "Không lấy được danh sách sản phẩm từ LeHaiPremium để kiểm tra giá");
                return;
            }
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Không tìm thấy sản phẩm LeHaiPremium \"" + productKey + "\" hoặc API không phản hồi", null, null);
            notifyAfterRefund(refund);
            return;
        }

        int liveStock = remote.getStock() != null ? remote.getStock() : 0;
        if (liveStock < job.quantity()) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    String.format("Sản phẩm LeHaiPremium \"%s\" (%s) chỉ còn %d/%d",
                            remote.getName(), productKey, liveStock, job.quantity()),
                    null, remote);
            notifyAfterRefund(refund);
            return;
        }

        BigDecimal liveUnitCost = resolveEffectiveRemoteUnitPrice(remote, job.quantity());
        BigDecimal liveTotalCost = liveUnitCost != null
                ? liveUnitCost.multiply(BigDecimal.valueOf(job.quantity()))
                : null;
        if (pricingService.isPriceIncreaseBlocked(supplier, liveTotalCost, job.expectedMaxCostVnd(), job.soldTotalVnd())) {
            String adminDetail = String.format(
                    "Giá nguồn LeHaiPremium \"%s\" (%s) vừa tăng! Giá vốn dự kiến: %,dđ → Giá mới: %,dđ (Giá bán đơn: %,dđ). Đã chặn mua & cập nhật lại giá.",
                    remote.getName(), productKey,
                    job.expectedMaxCostVnd() != null ? job.expectedMaxCostVnd().longValue() : 0L,
                    liveTotalCost != null ? liveTotalCost.longValue() : 0L,
                    job.soldTotalVnd() != null ? job.soldTotalVnd().longValue() : 0L);
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    adminDetail, null, remote);
            notifyAfterRefund(refund);
            return;
        }

        boolean isChatGptBusiness = "chatgpt_business".equalsIgnoreCase(remote.getPurchaseType())
                || remote.isRequiresCustomerEmails();
        String idemKey = "botshop-lehai-" + job.orderCode();

        if (isChatGptBusiness) {
            List<String> emails = QuangTrucApiClient.splitStoredEmails(job.inviteEmails());
            if (emails.size() != job.quantity()) {
                SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                        job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                        "Thiếu hoặc sai số lượng email mời ChatGPT Business cho đơn LeHaiPremium " + job.orderCode()
                                + " (cần " + job.quantity() + ", nhận " + emails.size() + ")",
                        null, remote);
                notifyAfterRefund(refund);
                return;
            }
            SupplierApiClient.HttpCallResult<LeHaiApiDtos.ChatGptBusinessOrderResponse> createRes =
                    leHaiApiClient.createChatGptBusinessOrder(supplier, productKey, emails, idemKey);
            if (handleLeHaiTransientOrReviewFailure(job, createRes, remote, "POST /chatgpt-business/orders")) {
                return;
            }
            if (createRes.is2xx() && createRes.body() != null && createRes.body().isSuccess()
                    && createRes.body().getOrderCode() != null && !createRes.body().getOrderCode().isBlank()) {
                LeHaiApiDtos.ChatGptBusinessOrderResponse body = createRes.body();
                if ("VND".equalsIgnoreCase(body.getWalletCurrency()) && body.getBalance() != null) {
                    supplierSyncService.updateCachedBalance(job.supplierId(), body.getBalance());
                }
                BigDecimal actualCost = ("VND".equalsIgnoreCase(body.getWalletCurrency()) && body.getAmount() != null)
                        ? body.getAmount()
                        : liveTotalCost;
                if (Boolean.TRUE.equals(body.getTerminal())) {
                    SupplierFulfillmentTxService.RefundOutcome refund =
                            txService.completeLeHaiChatGptBusinessOrderDone(job, body, actualCost, createRes.rawBody());
                    notifyAfterRefund(refund);
                } else {
                    txService.transitionProductDeliveryToPolling(job, body.getOrderCode().trim(), actualCost, createRes.rawBody());
                }
                return;
            }
            String supplierErr = createRes.errorMessage() != null ? createRes.errorMessage()
                    : (createRes.body() != null && createRes.body().getDetail() != null ? createRes.body().getDetail() : "HTTP " + createRes.statusCode());
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "LeHaiPremium POST /chatgpt-business/orders từ chối (HTTP " + createRes.statusCode() + "): " + supplierErr,
                    createRes.rawBody(), remote);
            notifyAfterRefund(refund);
            return;
        }

        // Luồng instant: POST /api/telegram-buyer/purchase
        String customerEmail = null;
        if (remote.isRequiresCustomerEmail()) {
            List<String> stored = QuangTrucApiClient.splitStoredEmails(job.inviteEmails());
            if (stored.isEmpty()) {
                SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                        job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                        "Thiếu customer_email cho sản phẩm LeHaiPremium \"" + productKey + "\"", null, remote);
                notifyAfterRefund(refund);
                return;
            }
            customerEmail = stored.get(0);
        }

        SupplierApiClient.HttpCallResult<LeHaiApiDtos.PurchaseResponse> buyRes =
                leHaiApiClient.purchaseInstant(supplier, productKey, job.quantity(), customerEmail, idemKey);
        if (handleLeHaiTransientOrReviewFailure(job, buyRes, remote, "POST /purchase")) {
            return;
        }

        if (buyRes.is2xx() && buyRes.body() != null && buyRes.body().isSuccess()) {
            LeHaiApiDtos.PurchaseResponse body = buyRes.body();
            List<String> credentials = LeHaiApiClient.formatDeliveredAccounts(body.getDeliveredAccounts());
            String remoteOrderCode = body.getOrderCode();
            BigDecimal actualCost = ("VND".equalsIgnoreCase(body.getWalletCurrency()) && body.getAmount() != null)
                    ? body.getAmount()
                    : liveTotalCost;

            if (credentials.isEmpty()) {
                String alert = txService.markReviewRequired(
                        job,
                        "LeHaiPremium đã nhận đơn `" + (remoteOrderCode != null ? remoteOrderCode : "?")
                                + "` nhưng chưa trả tài khoản trong deliveredAccounts — cần kiểm tra & giao thủ công.",
                        remoteOrderCode, buyRes.rawBody());
                if (alert != null) {
                    supplierSyncService.sendAdminTelegramAlert("⚠️ *ĐƠN LEHAIPREMIUM CHỜ XỬ LÝ THỦ CÔNG*\n\n" + alert);
                }
                return;
            }

            SupplierApiDtos.BuyOrderInfo orderInfo = new SupplierApiDtos.BuyOrderInfo();
            orderInfo.setOrderGroup(remoteOrderCode);
            orderInfo.setQuantity(body.getQuantity() != null ? body.getQuantity() : job.quantity());
            orderInfo.setBonus(body.getBonusQuantity() != null ? body.getBonusQuantity() : 0);
            orderInfo.setTotalItems(credentials.size());
            orderInfo.setTotalPrice(actualCost);
            orderInfo.setCurrency(body.getWalletCurrency() != null ? body.getWalletCurrency() : "VND");

            SupplierApiDtos.BuyResponse normalized = new SupplierApiDtos.BuyResponse();
            normalized.setSuccess(true);
            normalized.setOrder(orderInfo);
            normalized.setItems(credentials);
            if ("VND".equalsIgnoreCase(body.getWalletCurrency()) && body.getBalance() != null) {
                normalized.setNewBalance(body.getBalance());
            }

            txService.completeProductFulfillment(job, normalized, buyRes.rawBody());
            return;
        }

        String supplierErr = buyRes.errorMessage() != null ? buyRes.errorMessage()
                : (buyRes.body() != null && buyRes.body().getDetail() != null ? buyRes.body().getDetail() : "HTTP " + buyRes.statusCode());
        SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                "LeHaiPremium POST /purchase từ chối (HTTP " + buyRes.statusCode() + "): " + supplierErr,
                buyRes.rawBody(), remote);
        notifyAfterRefund(refund);
    }

    private boolean handleLeHaiTransientOrReviewFailure(
            SupplierFulfillmentTxService.ClaimedJob job,
            SupplierApiClient.HttpCallResult<?> res,
            SupplierApiDtos.RemoteProduct remote,
            String endpointLabel) {
        String errCode = LeHaiApiClient.extractErrorCode(res.rawBody());
        if ("DELIVERY_REQUIRES_REVIEW".equalsIgnoreCase(errCode)) {
            String alert = txService.markReviewRequired(
                    job,
                    "LeHaiPremium " + endpointLabel + " trả mã DELIVERY_REQUIRES_REVIEW (" + res.errorMessage()
                            + "). Cần kiểm tra đơn bên nguồn trước khi xử lý.",
                    null, res.rawBody());
            if (alert != null) {
                supplierSyncService.sendAdminTelegramAlert("⚠️ *CẦN KIỂM TRA ĐƠN LEHAIPREMIUM (REVIEW)*\n\n" + alert);
            }
            return true;
        }
        boolean retryable = res.transportUncertain()
                || res.statusCode() == 429 || res.statusCode() == 502 || res.statusCode() == 503 || res.statusCode() == 504
                || LeHaiApiClient.isRetryableErrorCode(errCode);
        if (!retryable) {
            return false;
        }
        if (job.attemptCount() < 3) {
            int delaySec = res.statusCode() == 429 ? 15 : 5;
            txService.scheduleRetry(job, delaySec,
                    "LeHaiPremium " + endpointLabel + " tạm lỗi ("
                            + (res.errorMessage() != null ? res.errorMessage() : "HTTP " + res.statusCode())
                            + "), tự thử lại cùng idempotency_key");
            return true;
        }
        boolean uncertain = res.transportUncertain() || "PURCHASE_IN_PROGRESS".equalsIgnoreCase(errCode);
        if (!uncertain) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "LeHaiPremium " + endpointLabel + " báo HTTP " + res.statusCode() + " sau 3 lần thử: " + res.errorMessage(),
                    res.rawBody(), remote);
            notifyAfterRefund(refund);
            return true;
        }
        String alert = txService.markReviewRequired(
                job,
                "Timeout / PURCHASE_IN_PROGRESS khi gọi LeHaiPremium " + endpointLabel + " (" + res.errorMessage()
                        + "). Kiểm tra đơn hàng bên LeHaiPremium trước khi xử lý.",
                null, res.rawBody());
        if (alert != null) {
            supplierSyncService.sendAdminTelegramAlert("⚠️ *CẦN KIỂM TRA ĐƠN LEHAIPREMIUM (TIMEOUT)*\n\n" + alert);
        }
        return true;
    }

    private void handleQuangTrucBuyProductJob(SupplierFulfillmentTxService.ClaimedJob job, SupplierConfig supplier) {
        if (quangTrucApiClient == null) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "QuangTrucApiClient chưa được khởi tạo", null, null);
            notifyAfterRefund(refund);
            return;
        }

        // Phase 2: Đã tạo đơn mời email bên QuangTruc -> poll GET /api/v1/orders/{id}
        if (job.externalOrderRef() != null && !job.externalOrderRef().isBlank()) {
            SupplierApiClient.HttpCallResult<QuangTrucApiDtos.OrderDetailResponse> detailRes =
                    quangTrucApiClient.getOrderDetail(supplier, job.externalOrderRef());
            if (!detailRes.is2xx() || detailRes.body() == null || !detailRes.body().isSuccess()
                    || detailRes.body().getOrder() == null) {
                txService.rescheduleQuangTrucPolling(job,
                        "Poll QuangTruc GET /orders/" + job.externalOrderRef() + " lỗi: " + detailRes.errorMessage());
                return;
            }
            QuangTrucApiDtos.OrderData orderData = detailRes.body().getOrder();
            String st = orderData.getStatus() != null ? orderData.getStatus().toLowerCase() : "";
            boolean stillRunning = "pending_payment".equals(st) || "queued".equals(st) || "processing".equals(st) || "refunding".equals(st);
            if (!stillRunning && orderData.getDeliveries() != null) {
                for (QuangTrucApiDtos.DeliveryEntry d : orderData.getDeliveries()) {
                    String dst = d.getStatus() != null ? d.getStatus().toLowerCase() : "";
                    if ("pending_payment".equals(dst) || "queued".equals(dst) || "processing".equals(dst) || "refunding".equals(dst)) {
                        stillRunning = true;
                        break;
                    }
                }
            }
            if (stillRunning) {
                txService.rescheduleQuangTrucPolling(job, null);
                return;
            }
            BigDecimal actualCost = job.actualCostVnd() != null ? job.actualCostVnd() : orderData.getAmountVnd();
            SupplierFulfillmentTxService.RefundOutcome refund =
                    txService.completeQuangTrucOrderDone(job, orderData, actualCost, detailRes.rawBody());
            notifyAfterRefund(refund);
            return;
        }

        // Phase 1: Kiểm tra email + tồn kho/giá nóng trước khi gọi POST /api/v1/orders
        String serviceId = job.externalProductKey();
        List<String> emails = QuangTrucApiClient.splitStoredEmails(job.inviteEmails());
        if (serviceId == null || serviceId.isBlank() || emails.isEmpty()) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Thiếu service_id hoặc danh sách email mời cho đơn QuangTruc " + job.orderCode(), null, null);
            notifyAfterRefund(refund);
            return;
        }

        SupplierApiDtos.RemoteProduct remote = supplierSyncService.fetchQuangTrucRemoteProduct(supplier, serviceId, true);
        if (remote == null) {
            if (job.attemptCount() < 2) {
                txService.scheduleRetry(job, 4, "Không lấy được danh sách dịch vụ từ QuangTruc");
                return;
            }
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Không tìm thấy dịch vụ QuangTruc \"" + serviceId + "\" hoặc API không phản hồi", null, null);
            notifyAfterRefund(refund);
            return;
        }

        int liveStock = remote.getStock() != null ? remote.getStock() : 0;
        if (liveStock < emails.size()) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    String.format("QuangTruc dịch vụ %s chỉ còn %d/%d ghế khả dụng", serviceId, liveStock, emails.size()),
                    null, remote);
            notifyAfterRefund(refund);
            return;
        }

        BigDecimal liveTotalCost = remote.getPriceVnd() != null
                ? remote.getPriceVnd().multiply(BigDecimal.valueOf(emails.size()))
                : null;
        if (pricingService.isPriceIncreaseBlocked(supplier, liveTotalCost, job.expectedMaxCostVnd(), job.soldTotalVnd())) {
            String adminDetail = String.format(
                    "Giá nguồn QuangTruc \"%s\" vừa tăng! Giá vốn dự kiến: %,dđ → Giá mới: %,dđ (Giá bán đơn: %,dđ). Đã chặn mua & cập nhật lại giá.",
                    remote.getName(),
                    job.expectedMaxCostVnd() != null ? job.expectedMaxCostVnd().longValue() : 0L,
                    liveTotalCost != null ? liveTotalCost.longValue() : 0L,
                    job.soldTotalVnd() != null ? job.soldTotalVnd().longValue() : 0L);
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    adminDetail, null, remote);
            notifyAfterRefund(refund);
            return;
        }

        // Gọi POST /api/v1/orders kèm idempotency_key theo mã đơn (retry an toàn không mua trùng)
        SupplierApiClient.HttpCallResult<QuangTrucApiDtos.CreateOrderResponse> createRes =
                quangTrucApiClient.createOrder(supplier, serviceId, emails, job.orderCode());

        if (createRes.transportUncertain() || createRes.statusCode() == 429 || createRes.statusCode() == 503) {
            if (job.attemptCount() < 3) {
                txService.scheduleRetry(job, 4,
                        "QuangTruc POST /orders tạm lỗi (" + (createRes.errorMessage() != null ? createRes.errorMessage() : "HTTP " + createRes.statusCode())
                                + "), tự thử lại cùng idempotency_key");
                return;
            }
            if (!createRes.transportUncertain()) {
                // OpenAPI 429 / 503 đảm bảo chưa trừ ví nguồn -> tự hoàn ví khách an toàn
                SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                        job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                        "QuangTruc POST /api/v1/orders báo HTTP " + createRes.statusCode()
                                + " sau 3 lần thử (" + createRes.errorMessage() + ")",
                        createRes.rawBody(), remote);
                notifyAfterRefund(refund);
                return;
            }
            String alert = txService.markReviewRequired(
                    job,
                    "QuangTruc POST /orders gặp lỗi kết nối không chắc chắn sau 3 lần thử (" + createRes.errorMessage()
                            + "). Kiểm tra GET /api/v1/orders bên QuangTruc trước khi xử lý.",
                    null, createRes.rawBody());
            if (alert != null) {
                supplierSyncService.sendAdminTelegramAlert("⚠️ *CẦN KIỂM TRA ĐƠN QUANGTRUC*\n\n" + alert);
            }
            return;
        }

        if (createRes.is2xx() && createRes.body() != null && createRes.body().isSuccess()
                && createRes.body().getOrderId() != null && !createRes.body().getOrderId().isBlank()) {
            QuangTrucApiDtos.CreateOrderResponse body = createRes.body();
            BigDecimal actualCost = body.getTotalCostVnd() != null ? body.getTotalCostVnd() : liveTotalCost;
            if (body.getNewBalanceVnd() != null) {
                supplierSyncService.updateCachedBalance(job.supplierId(), body.getNewBalanceVnd());
            }
            txService.transitionProductDeliveryToPolling(job, body.getOrderId().trim(), actualCost, createRes.rawBody());
            return;
        }

        String supplierErr = createRes.errorMessage() != null ? createRes.errorMessage() : ("HTTP " + createRes.statusCode());
        SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                "QuangTruc POST /api/v1/orders từ chối (HTTP " + createRes.statusCode() + "): " + supplierErr,
                createRes.rawBody(), remote);
        notifyAfterRefund(refund);
    }

    private void handleQuangTrucRenewJob(SupplierFulfillmentTxService.ClaimedJob job, SupplierConfig supplier) {
        if (quangTrucApiClient == null) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "QuangTrucApiClient chưa được khởi tạo", null, null);
            notifyAfterRefund(refund);
            return;
        }
        int months = job.renewMonths() != null ? job.renewMonths() : 1;
        if (!QuangTrucApiClient.ALLOWED_RENEW_MONTHS.contains(months)
                || ((job.renewTargetOrderRef() == null || job.renewTargetOrderRef().isBlank())
                    && (job.inviteEmails() == null || job.inviteEmails().isBlank()))) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Thông tin gia hạn QuangTruc không hợp lệ cho đơn " + job.orderCode(), null, null);
            notifyAfterRefund(refund);
            return;
        }

        String serviceId = job.externalProductKey() != null && !job.externalProductKey().isBlank()
                ? job.externalProductKey()
                : "chatgpt_slot";
        BigDecimal liveCostVnd = job.expectedMaxCostVnd();
        SupplierApiDtos.RemoteProduct remote = supplierSyncService.fetchQuangTrucRemoteProduct(supplier, serviceId, true);
        if (remote != null && remote.getPriceVnd() != null && remote.getPriceVnd().signum() > 0) {
            liveCostVnd = remote.getPriceVnd().multiply(BigDecimal.valueOf(months));
            if (pricingService.isPriceIncreaseBlocked(supplier, liveCostVnd, job.expectedMaxCostVnd(), job.soldTotalVnd())) {
                String adminDetail = String.format(
                        "Giá gia hạn QuangTruc (%d tháng) vừa tăng! Dự kiến: %,dđ → Mới: %,dđ (Giá thu khách: %,dđ). Đã chặn & hoàn tiền.",
                        months,
                        job.expectedMaxCostVnd() != null ? job.expectedMaxCostVnd().longValue() : 0L,
                        liveCostVnd.longValue(),
                        job.soldTotalVnd() != null ? job.soldTotalVnd().longValue() : 0L);
                SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                        job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                        adminDetail, null, remote);
                notifyAfterRefund(refund);
                return;
            }
        }

        SupplierApiClient.HttpCallResult<QuangTrucApiDtos.RenewResponse> renewRes =
                quangTrucApiClient.renewAccount(supplier, job.renewTargetOrderRef(), job.inviteEmails(), months, job.orderCode());

        String errCode = renewRes.body() != null ? renewRes.body().getCode() : null;
        boolean transientRetryable = renewRes.transportUncertain()
                || renewRes.statusCode() == 429
                || renewRes.statusCode() == 503
                || "renewal_in_progress".equalsIgnoreCase(errCode);

        if (transientRetryable) {
            if (job.attemptCount() < 3) {
                txService.scheduleRetry(job, 5,
                        "QuangTruc POST /renew tạm lỗi (" + (renewRes.errorMessage() != null ? renewRes.errorMessage() : "HTTP " + renewRes.statusCode())
                                + "), tự thử lại cùng idempotency_key");
                return;
            }
            if (!renewRes.transportUncertain() && !"renewal_in_progress".equalsIgnoreCase(errCode)) {
                SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                        job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                        "QuangTruc POST /api/v1/renew báo HTTP " + renewRes.statusCode()
                                + " sau 3 lần thử (" + renewRes.errorMessage() + ")",
                        renewRes.rawBody(), remote);
                notifyAfterRefund(refund);
                return;
            }
            String alert = txService.markReviewRequired(
                    job,
                    "QuangTruc POST /renew gặp lỗi kết nối/đang xử lý sau 3 lần thử (" + renewRes.errorMessage()
                            + "). Kiểm tra /api/v1/customers bên QuangTruc trước khi xử lý.",
                    null, renewRes.rawBody());
            if (alert != null) {
                supplierSyncService.sendAdminTelegramAlert("⚠️ *CẦN KIỂM TRA ĐƠN GIA HẠN QUANGTRUC*\n\n" + alert);
            }
            return;
        }

        if (renewRes.is2xx() && renewRes.body() != null && renewRes.body().isSuccess()) {
            txService.completeQuangTrucRenewalDone(job, renewRes.body(), liveCostVnd, renewRes.rawBody());
            return;
        }

        String supplierErr = renewRes.errorMessage() != null ? renewRes.errorMessage() : ("HTTP " + renewRes.statusCode());
        SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                "QuangTruc POST /api/v1/renew từ chối (HTTP " + renewRes.statusCode() + "): " + supplierErr,
                renewRes.rawBody(), remote);
        notifyAfterRefund(refund);
    }

    private void handleBuffTokenJob(SupplierFulfillmentTxService.ClaimedJob job, SupplierConfig supplier) {
        // Phase 2: Đã có batch_id -> poll trạng thái
        if (job.externalOrderRef() != null && !job.externalOrderRef().isBlank()) {
            SupplierApiClient.HttpCallResult<SupplierApiDtos.BuffStatusResponse> statusRes =
                    apiClient.getBuffStatus(supplier, job.externalOrderRef());
            if (!statusRes.is2xx() || statusRes.body() == null || !statusRes.body().isSuccess()) {
                txService.reschedulePolling(job, "Poll /api/buff/status lỗi: " + statusRes.errorMessage());
                return;
            }
            if (!Boolean.TRUE.equals(statusRes.body().getIsDone())) {
                txService.reschedulePolling(job, null);
                return;
            }
            SupplierFulfillmentTxService.RefundOutcome refund =
                    txService.completeBuffBatchDone(job, statusRes.body(), statusRes.rawBody());
            notifyAfterRefund(refund);
            return;
        }

        // Phase 1: Chưa đặt -> gọi /api/buff/check trước để kiểm tra giá & fundable
        if (job.buffOrdersText() == null || job.buffOrdersText().isBlank()) {
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job, SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Thiếu buffOrdersText cho đơn " + job.orderCode(), null, null);
            notifyAfterRefund(refund);
            return;
        }

        SupplierApiClient.HttpCallResult<SupplierApiDtos.BuffCheckResponse> checkRes =
                apiClient.checkBuffOrder(supplier, job.buffOrdersText());
        if (checkRes.transportUncertain()) {
            if (job.attemptCount() < 3) {
                txService.scheduleRetry(job, 5, "Lỗi mạng khi gọi /api/buff/check: " + checkRes.errorMessage());
                return;
            }
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job,
                    SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Gọi /api/buff/check thất bại 3 lần: " + checkRes.errorMessage(),
                    checkRes.rawBody(), null);
            notifyAfterRefund(refund);
            return;
        }

        if (!checkRes.is2xx() || checkRes.body() == null || !checkRes.body().isSuccess()
                || !Boolean.TRUE.equals(checkRes.body().getFundable())) {
            String err = checkRes.errorMessage() != null ? checkRes.errorMessage()
                    : (checkRes.body() != null && !Boolean.TRUE.equals(checkRes.body().getFundable())
                        ? "fundable=false (dịch vụ Buff Token tạm ngưng)"
                        : "Không hợp lệ");
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job,
                    SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    "Pre-check /api/buff/check không đạt: " + err,
                    checkRes.rawBody(), null);
            notifyAfterRefund(refund);
            return;
        }

        BigDecimal liveCostVnd = checkRes.body().getSellPriceVnd();
        if (pricingService.isPriceIncreaseBlocked(supplier, liveCostVnd, job.expectedMaxCostVnd(), job.soldTotalVnd())) {
            String adminDetail = String.format(
                    "Giá Buff Token bên nguồn vừa tăng! Giá vốn dự kiến: %,dđ → Giá vốn mới: %,dđ (Giá thu khách: %,dđ). Đã chặn đặt & hoàn tiền.",
                    job.expectedMaxCostVnd() != null ? job.expectedMaxCostVnd().longValue() : 0L,
                    liveCostVnd != null ? liveCostVnd.longValue() : 0L,
                    job.soldTotalVnd() != null ? job.soldTotalVnd().longValue() : 0L);
            SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                    job,
                    SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                    adminDetail,
                    checkRes.rawBody(), null);
            notifyAfterRefund(refund);
            return;
        }

        // Gọi POST /api/buff/order trừ ví VND bên nguồn
        SupplierApiClient.HttpCallResult<SupplierApiDtos.BuffOrderResponse> orderRes =
                apiClient.placeBuffOrderVnd(supplier, job.buffOrdersText());

        if (orderRes.transportUncertain() || orderRes.statusCode() == 202) {
            String batchId = orderRes.body() != null ? orderRes.body().getBatchId() : null;
            String alert = txService.markReviewRequired(
                    job,
                    "Đặt Buff Token trả trạng thái không xác định (HTTP " + orderRes.statusCode()
                            + (batchId != null ? ", batch_id=" + batchId : "")
                            + "). KHÔNG retry tự động, kiểm tra /api/buff/status hoặc /api/buff/orders!",
                    batchId,
                    orderRes.rawBody());
            if (alert != null) {
                supplierSyncService.sendAdminTelegramAlert("⚠️ *CẦN KIỂM TRA BUFF TOKEN*\n\n" + alert);
            }
            return;
        }

        if (orderRes.statusCode() == 429 && job.attemptCount() < 3) {
            txService.scheduleRetry(job, 10, "HTTP 429 - Giới hạn 30 đơn/phút, tự thử lại sau 10s");
            return;
        }

        if (orderRes.statusCode() == 200 && orderRes.body() != null && orderRes.body().isSuccess()
                && orderRes.body().getBatchId() != null) {
            String batchId = orderRes.body().getBatchId();
            txService.transitionBuffToPolling(job, batchId, orderRes.body().getSellPriceVnd(), orderRes.rawBody());
            if (job.customerTelegramId() != null) {
                messageSender.sendMessageToUser(
                        job.customerTelegramId(),
                        "⚡ *ĐƠN BUFF TOKEN ĐANG ĐƯỢC XỬ LÝ!*\n\n"
                                + "• *Mã đơn:* `" + job.orderCode() + "`\n"
                                + "• *Tổng lượng:* *" + (job.buffTotalBillions() != null ? job.buffTotalBillions() : 0) + "B* token\n\n"
                                + "⏳ _Hệ thống đang nạp token vào mã mời của bạn (thường mất 1–2 phút). Bot sẽ tự động nhắn kết quả ngay khi hoàn tất!_");
            }
            return;
        }

        // 400 / 500 / 503 -> theo docs: nothing was charged
        String supplierErr = orderRes.errorMessage() != null ? orderRes.errorMessage()
                : (orderRes.body() != null ? orderRes.body().getError() : "HTTP " + orderRes.statusCode());
        SupplierFulfillmentTxService.RefundOutcome refund = txService.autoRefundOnSupplierFailure(
                job,
                SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON,
                "API /api/buff/order từ chối (HTTP " + orderRes.statusCode() + "): " + supplierErr,
                orderRes.rawBody(), null);
        notifyAfterRefund(refund);
    }

    private BigDecimal resolveEffectiveRemoteUnitPrice(SupplierApiDtos.RemoteProduct remote, int quantity) {
        if (remote == null) return null;
        if (remote.getDiscountThreshold() != null && remote.getDiscountThreshold() > 0
                && quantity >= remote.getDiscountThreshold()
                && remote.getDiscountPriceVnd() != null && remote.getDiscountPriceVnd().signum() > 0) {
            return remote.getDiscountPriceVnd();
        }
        return remote.getPriceVnd();
    }

    private void notifyAfterRefund(SupplierFulfillmentTxService.RefundOutcome refund) {
        if (refund == null || !refund.refunded()) return;

        if (refund.customerTelegramId() != null) {
            String voucherLine = refund.voucherReleased()
                    ? "• " + MenuBuilder.emojiTag(MenuBuilder.EMOJI_VOUCHER) + " *Mã giảm giá* `" + refund.voucherCode() + "` đã được hoàn lại lượt sử dụng\n"
                    : "";
            long refundAmountVnd = refund.refundAmount() != null ? refund.refundAmount().longValue() : 0L;
            long walletBalanceVnd = refund.newWalletBalance() != null ? refund.newWalletBalance().longValue() : 0L;
            String supportTele = messageSender.resolveSupportTelegramDisplay();
            String reasonLine = (supportTele != null && !supportTele.isBlank())
                    ? SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON + " (" + supportTele + ")"
                    : SupplierFulfillmentTxService.CUSTOMER_SUPPLIER_ERROR_REASON;
            String msg = String.format(
                    MenuBuilder.emojiTag(MenuBuilder.EMOJI_WALLET) + " *ĐƠN HÀNG ĐÃ HỦY & HOÀN TIỀN VÀO VÍ!*\n\n"
                            + "• *Mã đơn hàng:* `%s`\n"
                            + "• *Lý do:* %s\n"
                            + "• *Số tiền hoàn:* *%,d đ*\n"
                            + "%s\n"
                            + "👉 100%% số tiền đã được hoàn tự động vào *Ví Bot* của bạn.\n"
                            + MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE) + " *Số dư ví hiện tại:* *%,d đ*\n\n"
                            + "_Bạn có thể dùng số dư ví để đặt lại hoặc chọn sản phẩm khác trên Shop!_",
                    refund.orderCode(),
                    reasonLine,
                    refundAmountVnd,
                    voucherLine,
                    walletBalanceVnd
            );
            var contactKeyboard = messageSender.buildAdminContactKeyboard();
            if (contactKeyboard != null) {
                messageSender.sendMessageWithMarkup(refund.customerTelegramId(), msg, contactKeyboard);
            } else {
                messageSender.sendMessageToUser(refund.customerTelegramId(), msg);
            }
        }

        if (refund.adminAlertMessage() != null) {
            supplierSyncService.sendAdminTelegramAlert("🚨 *CẢNH BÁO HOÀN TIỀN TỰ ĐỘNG (NGUỒN API)*\n\n" + refund.adminAlertMessage());
        }
    }
}
