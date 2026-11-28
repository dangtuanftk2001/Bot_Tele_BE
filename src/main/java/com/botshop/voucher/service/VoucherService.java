package com.botshop.voucher.service;

import com.botshop.common.dto.PageResponse;
import com.botshop.common.exception.BusinessException;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.voucher.dto.*;
import com.botshop.voucher.entity.Voucher;
import com.botshop.voucher.entity.VoucherUsage;
import com.botshop.voucher.repository.VoucherRepository;
import com.botshop.voucher.repository.VoucherUsageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class VoucherService {

    private final VoucherRepository voucherRepository;
    private final VoucherUsageRepository voucherUsageRepository;
    private final ProductRepository productRepository;
    private final TelegramCustomerRepository customerRepository;
    private final com.botshop.order.repository.OrderRepository orderRepository;

    // =============================================
    // CRUD cho Admin Web
    // =============================================

    @Transactional(readOnly = true)
    public PageResponse<VoucherDto> getVouchers(String keyword, String status, int page, int size) {
        org.springframework.data.jpa.domain.Specification<Voucher> spec =
                com.botshop.voucher.specification.VoucherSpecification.filter(keyword, status);
        Page<Voucher> voucherPage = voucherRepository.findAll(spec, PageRequest.of(page, size));
        Page<VoucherDto> dtoPage = voucherPage.map(VoucherDto::fromEntity);
        return PageResponse.of(dtoPage);
    }

    @Transactional(readOnly = true)
    public VoucherDto getVoucherById(Long id) {
        Voucher voucher = voucherRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy voucher"));
        return VoucherDto.fromEntity(voucher);
    }

    @Transactional
    public VoucherDto createVoucher(VoucherCreateRequest request) {
        String cleanCode = request.getCode().toUpperCase().trim();
        if (voucherRepository.findByCodeAndIsDeletedFalse(cleanCode).isPresent()) {
            throw new RuntimeException("Mã '" + request.getCode() + "' đã tồn tại");
        }

        Voucher voucher = Voucher.builder()
                .code(cleanCode)
                .description(request.getDescription())
                .discountType(request.getDiscountType())
                .discountValue(request.getDiscountValue())
                .maxDiscountAmount(request.getMaxDiscountAmount())
                .minOrderAmount(request.getMinOrderAmount() != null ? request.getMinOrderAmount() : BigDecimal.ZERO)
                .scope(request.getScope() != null ? request.getScope() : "ALL")
                .target(request.getTarget() != null ? request.getTarget() : "PUBLIC")
                .totalQuantity(request.getTotalQuantity())
                .maxUsagePerCustomer(request.getMaxUsagePerCustomer() != null ? request.getMaxUsagePerCustomer() : 1)
                .startDate(request.getStartDate())
                .endDate(request.getEndDate())
                .autoApply(Boolean.TRUE.equals(request.getAutoApply()))
                .build();

        // Liên kết sản phẩm
        if ("PRODUCTS".equals(voucher.getScope()) && request.getProductIds() != null) {
            Set<Product> products = new HashSet<>(productRepository.findAllById(request.getProductIds()));
            voucher.setApplicableProducts(products);
        }

        // Liên kết khách hàng
        if ("SPECIFIC".equals(voucher.getTarget()) && request.getCustomerIds() != null) {
            Set<TelegramCustomer> customers = new HashSet<>(customerRepository.findAllById(request.getCustomerIds()));
            voucher.setTargetCustomers(customers);
        }

        validateVoucherRules(voucher);
        voucher = voucherRepository.save(voucher);
        return VoucherDto.fromEntity(voucher);
    }

    @Transactional
    public VoucherDto updateVoucher(Long id, VoucherUpdateRequest request) {
        Voucher voucher = voucherRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy voucher"));

        if (Boolean.TRUE.equals(voucher.getIsDeleted())) {
            throw new RuntimeException("Không thể chỉnh sửa voucher đang nằm trong Thùng rác! Vui lòng khôi phục trước.");
        }

        if (request.getDescription() != null) voucher.setDescription(request.getDescription());
        if (request.getDiscountType() != null) voucher.setDiscountType(request.getDiscountType());
        if (request.getDiscountValue() != null) voucher.setDiscountValue(request.getDiscountValue());
        voucher.setMaxDiscountAmount(request.getMaxDiscountAmount());
        if (request.getMinOrderAmount() != null) voucher.setMinOrderAmount(request.getMinOrderAmount());
        if (request.getScope() != null) voucher.setScope(request.getScope());
        if (request.getTarget() != null) voucher.setTarget(request.getTarget());
        voucher.setTotalQuantity(request.getTotalQuantity());
        if (request.getMaxUsagePerCustomer() != null) voucher.setMaxUsagePerCustomer(request.getMaxUsagePerCustomer());
        voucher.setStartDate(request.getStartDate());
        voucher.setEndDate(request.getEndDate());
        if (request.getAutoApply() != null) {
            voucher.setAutoApply(request.getAutoApply());
        }

        // Cập nhật sản phẩm liên kết
        if ("PRODUCTS".equals(voucher.getScope()) && request.getProductIds() != null) {
            Set<Product> products = new HashSet<>(productRepository.findAllById(request.getProductIds()));
            voucher.getApplicableProducts().clear();
            voucher.getApplicableProducts().addAll(products);
        } else if ("ALL".equals(voucher.getScope())) {
            voucher.getApplicableProducts().clear();
        }

        // Cập nhật khách hàng liên kết
        if ("SPECIFIC".equals(voucher.getTarget()) && request.getCustomerIds() != null) {
            Set<TelegramCustomer> customers = new HashSet<>(customerRepository.findAllById(request.getCustomerIds()));
            voucher.getTargetCustomers().clear();
            voucher.getTargetCustomers().addAll(customers);
        } else if ("PUBLIC".equals(voucher.getTarget())) {
            voucher.getTargetCustomers().clear();
        }

        validateVoucherRules(voucher);
        voucher = voucherRepository.save(voucher);
        return VoucherDto.fromEntity(voucher);
    }

    // Ràng buộc chéo kiểm tra trên trạng thái cuối của entity (update chỉ gửi một phần field)
    private void validateVoucherRules(Voucher voucher) {
        if (!"PERCENT".equals(voucher.getDiscountType()) && !"FIXED".equals(voucher.getDiscountType())) {
            throw new BusinessException("Loại giảm giá phải là PERCENT hoặc FIXED");
        }
        if (voucher.getDiscountValue() == null || voucher.getDiscountValue().signum() <= 0) {
            throw new BusinessException("Giá trị giảm phải lớn hơn 0");
        }
        if ("PERCENT".equals(voucher.getDiscountType())
                && voucher.getDiscountValue().compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new BusinessException("Giảm theo phần trăm không được vượt quá 100%");
        }
        if (voucher.getStartDate() != null && voucher.getEndDate() != null
                && !voucher.getStartDate().isBefore(voucher.getEndDate())) {
            throw new BusinessException("Ngày bắt đầu phải trước ngày kết thúc");
        }
        if (!"ALL".equals(voucher.getScope()) && !"PRODUCTS".equals(voucher.getScope())) {
            throw new BusinessException("Phạm vi phải là ALL hoặc PRODUCTS");
        }
        if ("PRODUCTS".equals(voucher.getScope()) && voucher.getApplicableProducts().isEmpty()) {
            throw new BusinessException("Voucher theo sản phẩm phải chọn ít nhất 1 sản phẩm");
        }
        if (!"PUBLIC".equals(voucher.getTarget()) && !"SPECIFIC".equals(voucher.getTarget())) {
            throw new BusinessException("Đối tượng phải là PUBLIC hoặc SPECIFIC");
        }
        if ("SPECIFIC".equals(voucher.getTarget()) && voucher.getTargetCustomers().isEmpty()) {
            throw new BusinessException("Voucher dành riêng phải chọn ít nhất 1 khách hàng");
        }
    }

    @Transactional
    public void toggleActive(Long id) {
        Voucher voucher = voucherRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy voucher"));

        if (Boolean.TRUE.equals(voucher.getIsDeleted())) {
            throw new RuntimeException("Không thể thay đổi trạng thái của voucher đang ở trong Thùng rác! Vui lòng khôi phục trước.");
        }

        voucher.setIsActive(!voucher.getIsActive());
        voucherRepository.save(voucher);
    }

    // 1. Chuyển vào Thùng rác (Soft Delete)
    @Transactional
    public void moveToTrash(Long id) {
        Voucher voucher = voucherRepository.findByIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy voucher"));

        long pendingOrdersCount = orderRepository.countByVoucherIdAndStatus(voucher.getId(), "PENDING");
        if (pendingOrdersCount > 0) {
            throw new RuntimeException("Không thể xóa voucher đang có " + pendingOrdersCount + " đơn hàng chờ thanh toán!");
        }

        String originalCode = voucher.getCode();
        voucher.setIsDeleted(true);
        voucher.setIsActive(false);
        voucher.setDeletedAt(LocalDateTime.now());
        voucher.setCode(originalCode + "_DEL_" + System.currentTimeMillis());
        voucherRepository.save(voucher);

        log.info("Voucher [{}] đã được chuyển vào Thùng rác", originalCode);
    }

    // 2. Khôi phục từ Thùng rác (Restore)
    @Transactional
    public VoucherDto restoreFromTrash(Long id) {
        Voucher voucher = voucherRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy voucher trong thùng rác"));

        if (!Boolean.TRUE.equals(voucher.getIsDeleted())) {
            throw new RuntimeException("Voucher này đang hoạt động, không cần khôi phục!");
        }

        // Lấy lại mã code gốc (cắt bỏ phần _DEL_<timestamp>)
        String rawCode = voucher.getCode();
        String originalCode = rawCode.contains("_DEL_")
                ? rawCode.substring(0, rawCode.lastIndexOf("_DEL_"))
                : rawCode;

        // Kiểm tra xem mã code gốc có bị voucher nào khác đang dùng không
        if (voucherRepository.findByCodeAndIsDeletedFalse(originalCode).isPresent()) {
            throw new RuntimeException("Mã '" + originalCode + "' hiện đã được tạo bởi một voucher khác. Vui lòng xóa hoặc đổi mã voucher kia trước khi khôi phục!");
        }

        voucher.setCode(originalCode);
        voucher.setIsDeleted(false);
        voucher.setIsActive(false); // Để isActive = false để admin chủ động kiểm tra trước khi bật
        voucher.setDeletedAt(null);
        voucher = voucherRepository.save(voucher);

        log.info("Đã khôi phục voucher [{}] từ Thùng rác", originalCode);
        return VoucherDto.fromEntity(voucher);
    }

    // 3. Xóa vĩnh viễn (Hard Delete)
    @Transactional
    public void hardDelete(Long id) {
        Voucher voucher = voucherRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy voucher trong thùng rác"));

        if (!Boolean.TRUE.equals(voucher.getIsDeleted())) {
            throw new RuntimeException("Vui lòng chuyển voucher vào Thùng rác trước khi xóa vĩnh viễn!");
        }

        // Kiểm tra xem đã có đơn hàng nào áp dụng voucher này chưa
        long usageCount = voucherUsageRepository.countByVoucherId(id);
        if (usageCount > 0 || (voucher.getUsedCount() != null && voucher.getUsedCount() > 0)) {
            throw new RuntimeException("Không thể xóa vĩnh viễn! Voucher này đã có " + usageCount + " lượt áp dụng đơn hàng. Dữ liệu bắt buộc phải lưu trữ trong Thùng rác để đối soát kế toán!");
        }

        voucher.getApplicableProducts().clear();
        voucher.getTargetCustomers().clear();
        voucherRepository.delete(voucher);

        log.info("Đã XÓA VĨNH VIỄN voucher ID: {} khỏi Database", id);
    }

    // =============================================
    // KIỂM TRA & ÁP DỤNG MÃ (Gọi từ CheckoutProcessor / Bot)
    // =============================================

    @Transactional
    public BigDecimal validateAndCalculateDiscount(String code, Long customerId, Long customerTelegramId, Long productId, BigDecimal subtotal) {
        Voucher voucher = voucherRepository.findByCodeForUpdate(code.toUpperCase().trim())
                .orElseThrow(() -> new RuntimeException("Mã giảm giá không tồn tại"));

        // 1. Kiểm tra kích hoạt
        if (!Boolean.TRUE.equals(voucher.getIsActive())) {
            throw new RuntimeException("Mã giảm giá đã bị vô hiệu hóa");
        }

        // 2. Kiểm tra thời hạn
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        if (voucher.getStartDate() != null && now.isBefore(voucher.getStartDate())) {
            throw new RuntimeException("Mã giảm giá chưa đến thời gian sử dụng");
        }
        if (voucher.getEndDate() != null && now.isAfter(voucher.getEndDate())) {
            throw new RuntimeException("Mã giảm giá đã hết hạn");
        }

        // 3. Kiểm tra số lượt còn lại (Bao gồm cả các đơn PENDING đang giữ chỗ)
        long pendingOrdersCount = orderRepository.countByVoucherIdAndStatus(voucher.getId(), "PENDING");
        if (voucher.getTotalQuantity() != null && (voucher.getUsedCount() + pendingOrdersCount) >= voucher.getTotalQuantity()) {
            throw new RuntimeException("Mã giảm giá đã hết lượt sử dụng (hoặc đang có đơn chờ thanh toán)");
        }

        // 4. Kiểm tra phạm vi khách hàng
        if ("SPECIFIC".equals(voucher.getTarget())) {
            boolean isTargetCustomer = voucher.getTargetCustomers().stream()
                    .anyMatch(c -> c.getId().equals(customerId));
            if (!isTargetCustomer) {
                throw new RuntimeException("Mã giảm giá không dành cho bạn");
            }
        }

        // 5. Kiểm tra phạm vi sản phẩm
        if ("PRODUCTS".equals(voucher.getScope())) {
            boolean isApplicableProduct = voucher.getApplicableProducts().stream()
                    .anyMatch(p -> p.getId().equals(productId));
            if (!isApplicableProduct) {
                throw new RuntimeException("Mã giảm giá không áp dụng cho sản phẩm này");
            }
        }

        // 6. Kiểm tra lượt dùng/khách (Bao gồm cả đơn PENDING của khách)
        long usageCount = voucherUsageRepository.countByVoucherIdAndCustomerId(voucher.getId(), customerId);
        long pendingCustomerCount = customerTelegramId != null
                ? orderRepository.countByVoucherIdAndCustomerTelegramIdAndStatus(voucher.getId(), customerTelegramId, "PENDING")
                : 0;
        if ((usageCount + pendingCustomerCount) >= voucher.getMaxUsagePerCustomer()) {
            throw new RuntimeException("Bạn đã sử dụng hết lượt cho mã này (hoặc đang có đơn chờ thanh toán)");
        }

        // 7. Kiểm tra đơn tối thiểu
        if (voucher.getMinOrderAmount() != null && subtotal.compareTo(voucher.getMinOrderAmount()) < 0) {
            throw new RuntimeException("Đơn hàng tối thiểu " +
                    String.format("%,d", voucher.getMinOrderAmount().longValue()) + "đ để áp dụng mã này");
        }

        // 8. Tính tiền giảm
        // Làm tròn XUỐNG về đồng nguyên để tổng đơn không có phần lẻ (xem CheckoutProcessor)
        BigDecimal discount;
        if ("PERCENT".equals(voucher.getDiscountType())) {
            discount = subtotal.multiply(voucher.getDiscountValue())
                    .divide(BigDecimal.valueOf(100), 0, RoundingMode.FLOOR);
            if (voucher.getMaxDiscountAmount() != null && discount.compareTo(voucher.getMaxDiscountAmount()) > 0) {
                discount = voucher.getMaxDiscountAmount().setScale(0, RoundingMode.FLOOR);
            }
        } else {
            discount = voucher.getDiscountValue().setScale(0, RoundingMode.FLOOR);
        }

        if (discount.compareTo(subtotal) > 0) {
            discount = subtotal;
        }

        return discount;
    }

    @Transactional
    public void recordUsage(Long voucherId, Long customerId, Long orderId, BigDecimal discountAmount) {
        recordUsageWithLock(voucherId, customerId, orderId, discountAmount);
    }

    @Transactional
    public void recordUsageWithLock(Long voucherId, Long customerId, Long orderId, BigDecimal discountAmount) {
        Voucher voucher = voucherRepository.findByIdForUpdate(voucherId)
                .orElseThrow(() -> new RuntimeException("Voucher không tồn tại"));

        voucher.setUsedCount(voucher.getUsedCount() + 1);
        voucherRepository.save(voucher);

        VoucherUsage usage = VoucherUsage.builder()
                .voucherId(voucherId)
                .customerId(customerId)
                .orderId(orderId)
                .discountAmount(discountAmount)
                .build();
        voucherUsageRepository.save(usage);

        log.info("Voucher usage recorded with lock: voucherId={}, customerId={}, orderId={}, discount={}",
                voucherId, customerId, orderId, discountAmount);
    }

    /**
     * Hoàn lại lượt dùng voucher của một đơn (dùng khi hoàn tiền đơn do lỗi phía shop).
     * Trả về số lượt đã hoàn; 0 nếu đơn không ghi nhận voucher usage.
     */
    @Transactional
    public int releaseUsageForOrder(Long orderId) {
        List<VoucherUsage> usages = voucherUsageRepository.findByOrderId(orderId);
        for (VoucherUsage usage : usages) {
            voucherRepository.findByIdForUpdate(usage.getVoucherId()).ifPresent(voucher -> {
                int usedCount = voucher.getUsedCount() != null ? voucher.getUsedCount() : 0;
                voucher.setUsedCount(Math.max(0, usedCount - 1));
                voucherRepository.save(voucher);
            });
            voucherUsageRepository.delete(usage);
            log.info("Voucher usage released: voucherId={}, customerId={}, orderId={}",
                    usage.getVoucherId(), usage.getCustomerId(), orderId);
        }
        return usages.size();
    }

    // =============================================
    // FLASH SALE (AUTO-APPLY VOUCHER) CHO BOT & BROADCAST
    // =============================================

    public record FlashSaleOffer(
            Long voucherId,
            String code,
            String description,
            String discountType,
            BigDecimal discountValue,
            BigDecimal maxDiscountAmount,
            BigDecimal minOrderAmount,
            BigDecimal discountAmount,
            BigDecimal finalTotal,
            LocalDateTime endDate,
            Integer remainingQuantity,
            boolean meetsMinOrder
    ) {
        public String formatDiscountSummary() {
            if ("PERCENT".equals(discountType)) {
                String pct = discountValue != null ? discountValue.stripTrailingZeros().toPlainString() + "%" : "";
                if (maxDiscountAmount != null && maxDiscountAmount.signum() > 0) {
                    return "Giảm " + pct + " (tối đa " + String.format("%,d", maxDiscountAmount.longValue()) + "đ)";
                }
                return "Giảm " + pct;
            }
            return "Giảm " + String.format("%,d", discountValue != null ? discountValue.longValue() : 0L) + "đ";
        }

        public String formatShortBadge() {
            if ("PERCENT".equals(discountType) && discountValue != null) {
                return "-" + discountValue.stripTrailingZeros().toPlainString() + "%";
            }
            long v = discountValue != null ? discountValue.longValue() : 0L;
            if (v >= 1000 && v % 1000 == 0) {
                return "-" + (v / 1000) + "k";
            }
            return "-" + String.format("%,d", v) + "đ";
        }

        public String formatRemainingTime() {
            if (endDate == null) {
                return null;
            }
            LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
            long totalMinutes = java.time.Duration.between(now, endDate).toMinutes();
            if (totalMinutes <= 0) {
                return "dưới 1 phút";
            }
            long days = totalMinutes / (24 * 60);
            long hours = (totalMinutes % (24 * 60)) / 60;
            long mins = totalMinutes % 60;
            if (days > 0) {
                return hours > 0 ? (days + " ngày " + hours + " giờ") : (days + " ngày");
            }
            if (hours > 0) {
                return mins > 0 ? (hours + " giờ " + mins + " phút") : (hours + " giờ");
            }
            return mins + " phút";
        }
    }

    public record FlashSaleBroadcastPlan(
            Long voucherId,
            String voucherCode,
            String defaultMessage,
            Long buyProductId,
            String defaultButtonText,
            List<Long> targetTelegramIds // null = gửi toàn bộ khách (PUBLIC)
    ) {}

    /**
     * Tìm ưu đãi Flash Sale (autoApply=true) có mức giảm lớn nhất áp dụng ngay cho đơn hàng này.
     * Chỉ trả về ưu đãi đã đạt đủ mọi điều kiện (kể cả minOrderAmount).
     */
    @Transactional(readOnly = true)
    public java.util.Optional<FlashSaleOffer> findBestFlashSaleForProduct(
            Long productId, Long customerTelegramId, BigDecimal subtotal) {
        return resolveBestFlashSale(productId, customerTelegramId, subtotal, false);
    }

    /**
     * Tìm ưu đãi Flash Sale đang chạy để hiển thị banner trên thẻ sản phẩm (cho phép hiển thị cả khi đơn 1 sp chưa đạt minOrderAmount).
     */
    @Transactional(readOnly = true)
    public java.util.Optional<FlashSaleOffer> findActiveFlashSalePreviewForProduct(
            Long productId, Long customerTelegramId, BigDecimal unitPrice) {
        return resolveBestFlashSale(productId, customerTelegramId, unitPrice, true);
    }

    private java.util.Optional<FlashSaleOffer> resolveBestFlashSale(
            Long productId, Long customerTelegramId, BigDecimal subtotal, boolean includeBelowMinOrder) {
        if (productId == null || subtotal == null || subtotal.signum() <= 0) {
            return java.util.Optional.empty();
        }
        List<Voucher> candidates = voucherRepository.findActiveAutoApplyVouchers();
        if (candidates == null || candidates.isEmpty()) {
            return java.util.Optional.empty();
        }

        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        TelegramCustomer customer = customerTelegramId != null
                ? customerRepository.findByTelegramId(customerTelegramId).orElse(null)
                : null;

        FlashSaleOffer best = null;
        for (Voucher v : candidates) {
            if (!Boolean.TRUE.equals(v.getIsActive()) || Boolean.TRUE.equals(v.getIsDeleted())
                    || !Boolean.TRUE.equals(v.getAutoApply())) {
                continue;
            }
            if (v.getStartDate() != null && now.isBefore(v.getStartDate())) {
                continue;
            }
            if (v.getEndDate() != null && now.isAfter(v.getEndDate())) {
                continue;
            }
            if ("PRODUCTS".equals(v.getScope())) {
                boolean matchesProduct = v.getApplicableProducts() != null
                        && v.getApplicableProducts().stream().anyMatch(p -> productId.equals(p.getId()));
                if (!matchesProduct) {
                    continue;
                }
            }
            if ("SPECIFIC".equals(v.getTarget())) {
                if (customer == null || v.getTargetCustomers() == null
                        || v.getTargetCustomers().stream().noneMatch(c -> customer.getId().equals(c.getId()))) {
                    continue;
                }
            }

            Integer remainingQty = null;
            if (v.getTotalQuantity() != null) {
                long pendingCount = orderRepository.countByVoucherIdAndStatus(v.getId(), "PENDING");
                long used = (v.getUsedCount() != null ? v.getUsedCount() : 0) + pendingCount;
                if (used >= v.getTotalQuantity()) {
                    continue;
                }
                remainingQty = (int) Math.max(0, v.getTotalQuantity() - used);
            }

            if (customer != null && v.getMaxUsagePerCustomer() != null) {
                long custUsed = voucherUsageRepository.countByVoucherIdAndCustomerId(v.getId(), customer.getId());
                long custPending = customerTelegramId != null
                        ? orderRepository.countByVoucherIdAndCustomerTelegramIdAndStatus(v.getId(), customerTelegramId, "PENDING")
                        : 0;
                if ((custUsed + custPending) >= v.getMaxUsagePerCustomer()) {
                    continue;
                }
            }

            boolean meetsMinOrder = v.getMinOrderAmount() == null || subtotal.compareTo(v.getMinOrderAmount()) >= 0;
            if (!meetsMinOrder && !includeBelowMinOrder) {
                continue;
            }

            BigDecimal discount = computeDiscountAmount(v, subtotal);
            BigDecimal finalTotal = subtotal.subtract(discount).max(BigDecimal.ZERO);

            FlashSaleOffer offer = new FlashSaleOffer(
                    v.getId(),
                    v.getCode(),
                    v.getDescription(),
                    v.getDiscountType(),
                    v.getDiscountValue(),
                    v.getMaxDiscountAmount(),
                    v.getMinOrderAmount(),
                    discount,
                    finalTotal,
                    v.getEndDate(),
                    remainingQty,
                    meetsMinOrder
            );

            if (best == null || isBetterOffer(offer, best)) {
                best = offer;
            }
        }
        return java.util.Optional.ofNullable(best);
    }

    private BigDecimal computeDiscountAmount(Voucher voucher, BigDecimal subtotal) {
        BigDecimal discount;
        if ("PERCENT".equals(voucher.getDiscountType())) {
            discount = subtotal.multiply(voucher.getDiscountValue())
                    .divide(BigDecimal.valueOf(100), 0, RoundingMode.FLOOR);
            if (voucher.getMaxDiscountAmount() != null && discount.compareTo(voucher.getMaxDiscountAmount()) > 0) {
                discount = voucher.getMaxDiscountAmount().setScale(0, RoundingMode.FLOOR);
            }
        } else {
            discount = voucher.getDiscountValue().setScale(0, RoundingMode.FLOOR);
        }
        if (discount.compareTo(subtotal) > 0) {
            discount = subtotal;
        }
        return discount.max(BigDecimal.ZERO);
    }

    private boolean isBetterOffer(FlashSaleOffer candidate, FlashSaleOffer currentBest) {
        // Ưu tiên ưu đãi đã đạt minOrderAmount trước
        if (candidate.meetsMinOrder() != currentBest.meetsMinOrder()) {
            return candidate.meetsMinOrder();
        }
        int cmp = candidate.discountAmount().compareTo(currentBest.discountAmount());
        if (cmp != 0) {
            return cmp > 0;
        }
        if (candidate.endDate() != null && currentBest.endDate() != null) {
            return candidate.endDate().isBefore(currentBest.endDate());
        }
        return candidate.endDate() != null && currentBest.endDate() == null;
    }

    @Transactional(readOnly = true)
    public FlashSaleBroadcastPlan buildFlashSaleBroadcastPlan(Long voucherId, Long requestedProductId) {
        Voucher v = voucherRepository.findByIdAndIsDeletedFalse(voucherId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy mã giảm giá"));
        if (!Boolean.TRUE.equals(v.getIsActive())) {
            throw new BusinessException("Mã giảm giá đang bị tắt. Hãy bật kích hoạt trước khi phát sóng!");
        }
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        if (v.getEndDate() != null && now.isAfter(v.getEndDate())) {
            throw new BusinessException("Mã giảm giá đã hết hạn!");
        }

        Product linkedProduct = null;
        if (requestedProductId != null) {
            linkedProduct = productRepository.findById(requestedProductId)
                    .orElseThrow(() -> new BusinessException("Sản phẩm đính kèm không tồn tại"));
        } else if ("PRODUCTS".equals(v.getScope()) && v.getApplicableProducts() != null && !v.getApplicableProducts().isEmpty()) {
            linkedProduct = v.getApplicableProducts().stream()
                    .filter(p -> Boolean.TRUE.equals(p.getIsActive()))
                    .findFirst()
                    .orElse(v.getApplicableProducts().iterator().next());
        }

        List<Long> targetTgIds = null;
        if ("SPECIFIC".equals(v.getTarget()) && v.getTargetCustomers() != null) {
            targetTgIds = v.getTargetCustomers().stream()
                    .map(TelegramCustomer::getTelegramId)
                    .filter(java.util.Objects::nonNull)
                    .distinct()
                    .toList();
            if (targetTgIds.isEmpty()) {
                throw new BusinessException("Voucher chỉ định chưa có khách hàng nào có Telegram ID");
            }
        }

        BigDecimal refPrice = linkedProduct != null && linkedProduct.getPrice() != null
                ? linkedProduct.getPrice()
                : BigDecimal.ZERO;
        BigDecimal sampleDiscount = refPrice.signum() > 0 ? computeDiscountAmount(v, refPrice) : BigDecimal.ZERO;
        FlashSaleOffer preview = new FlashSaleOffer(
                v.getId(), v.getCode(), v.getDescription(), v.getDiscountType(), v.getDiscountValue(),
                v.getMaxDiscountAmount(), v.getMinOrderAmount(), sampleDiscount,
                refPrice.subtract(sampleDiscount).max(BigDecimal.ZERO), v.getEndDate(), v.getTotalQuantity(), true);

        String timeText = formatSaleTimeWindow(v.getStartDate(), v.getEndDate(), preview.formatRemainingTime());
        String headlineBadge = "PERCENT".equals(v.getDiscountType()) && v.getDiscountValue() != null
                ? "-" + v.getDiscountValue().stripTrailingZeros().toPlainString() + "%"
                : "-" + String.format("%,d", v.getDiscountValue() != null ? v.getDiscountValue().longValue() : 0L) + "đ";

        StringBuilder msg = new StringBuilder();
        msg.append("[e:5456140674028019486] *Flash Sale ").append(headlineBadge).append("*\n");
        if (linkedProduct != null) {
            String prodEmoji = com.botshop.bot.BotEmojiUtil.resolveProductMessageEmoji(linkedProduct, "📦");
            String safeProdName = linkedProduct.getName() != null
                    ? linkedProduct.getName().replace("*", "").replace("_", " ").trim()
                    : "Sản phẩm";
            msg.append(prodEmoji).append(" *").append(safeProdName).append("*");
        } else {
            msg.append("🛍️ *Toàn bộ sản phẩm*");
        }
        if (timeText != null && !timeText.isBlank()) {
            msg.append(" ").append(timeText);
        }
        msg.append("\n");

        if (linkedProduct != null && refPrice.signum() > 0 && sampleDiscount.signum() > 0) {
            String savedStr = String.format("%,d", sampleDiscount.longValue()) + "đ";
            String origStr = String.format("%,d", refPrice.longValue()) + "đ";
            String finalStr = String.format("%,d", preview.finalTotal().longValue()) + "đ";
            msg.append("[e:6089193719309801680] *Ưu đãi:* Giảm *").append(savedStr)
                    .append("* • Giá gốc: ~~").append(origStr).append("~~\n");
            msg.append("[e:").append(com.botshop.bot.MenuBuilder.EMOJI_PRICE).append("] *Giá ưu đãi (1sp):* *")
                    .append(finalStr).append("* _(tiết kiệm ").append(savedStr).append(")_\n");
        } else {
            msg.append("[e:6089193719309801680] *Ưu đãi:* ").append(preview.formatDiscountSummary()).append("\n");
        }
        if (!Boolean.TRUE.equals(v.getAutoApply())) {
            msg.append("🎫 Mã: `").append(v.getCode()).append("`\n");
        }
        msg.append("\n[e:6181684276661066306] *Nhấn nút Mua Ngay*");

        String defaultBtn = linkedProduct != null
                ? "Mua ngay (" + preview.formatShortBadge() + ")"
                : "Xem danh mục ưu đãi (" + preview.formatShortBadge() + ")";

        return new FlashSaleBroadcastPlan(
                v.getId(),
                v.getCode(),
                msg.toString(),
                linkedProduct != null ? linkedProduct.getId() : null,
                defaultBtn,
                targetTgIds
        );
    }

    private String formatSaleTimeWindow(LocalDateTime startDate, LocalDateTime endDate, String remainingLabel) {
        if (endDate == null) {
            return null;
        }
        java.time.format.DateTimeFormatter fmt = java.time.format.DateTimeFormatter.ofPattern("HH:mm dd/MM");
        String endStr = endDate.format(fmt);
        if (startDate != null && startDate.isBefore(endDate)) {
            long totalMins = java.time.Duration.between(startDate, endDate).toMinutes();
            String durationStr;
            if (totalMins >= 24 * 60 && totalMins % (24 * 60) == 0) {
                durationStr = (totalMins / (24 * 60)) + " ngày";
            } else if (totalMins >= 60 && totalMins % 60 == 0) {
                durationStr = (totalMins / 60) + " giờ";
            } else if (totalMins >= 60) {
                durationStr = (totalMins / 60) + " giờ " + (totalMins % 60) + " phút";
            } else {
                durationStr = Math.max(1, totalMins) + " phút";
            }
            return "(" + durationStr + " • đến " + endStr + ")";
        }
        if (remainingLabel != null && !remainingLabel.isBlank()) {
            return "(còn " + remainingLabel + " • đến " + endStr + ")";
        }
        return "(đến " + endStr + ")";
    }
}
