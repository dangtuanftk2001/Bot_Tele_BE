package com.botshop.supplier.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.MenuBuilder;
import com.botshop.supplier.client.RoboticvnApiClient;
import com.botshop.supplier.client.SupplierApiClient;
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

    public SupplierFulfillmentWorker(SupplierFulfillmentTxService txService,
                                     SupplierConfigRepository supplierConfigRepository,
                                     SupplierApiClient apiClient,
                                     SupplierPricingService pricingService,
                                     SupplierSyncService supplierSyncService,
                                     BotMessageSender messageSender) {
        this(txService, supplierConfigRepository, apiClient, pricingService, supplierSyncService, messageSender, null);
    }

    @Autowired
    public SupplierFulfillmentWorker(SupplierFulfillmentTxService txService,
                                     SupplierConfigRepository supplierConfigRepository,
                                     SupplierApiClient apiClient,
                                     SupplierPricingService pricingService,
                                     SupplierSyncService supplierSyncService,
                                     BotMessageSender messageSender,
                                     @Autowired(required = false) RoboticvnApiClient roboticvnApiClient) {
        this.txService = txService;
        this.supplierConfigRepository = supplierConfigRepository;
        this.apiClient = apiClient;
        this.pricingService = pricingService;
        this.supplierSyncService = supplierSyncService;
        this.messageSender = messageSender;
        this.roboticvnApiClient = roboticvnApiClient;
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
