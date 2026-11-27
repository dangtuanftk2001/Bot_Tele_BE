package com.botshop.supplier.service;

import com.botshop.bot.BotMessageSender;
import com.botshop.bot.MenuBuilder;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class SupplierFulfillmentWorker {

    private final SupplierFulfillmentTxService txService;
    private final SupplierConfigRepository supplierConfigRepository;
    private final SupplierApiClient apiClient;
    private final SupplierPricingService pricingService;
    private final SupplierSyncService supplierSyncService;
    private final BotMessageSender messageSender;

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
