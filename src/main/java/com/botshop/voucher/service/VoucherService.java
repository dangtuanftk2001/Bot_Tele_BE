package com.botshop.voucher.service;

import com.botshop.common.dto.PageResponse;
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
    public PageResponse<VoucherDto> getVouchers(String keyword, Boolean isActive, int page, int size) {
        org.springframework.data.jpa.domain.Specification<Voucher> spec =
                com.botshop.voucher.specification.VoucherSpecification.filter(keyword, isActive);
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
        if (voucherRepository.findByCode(request.getCode().toUpperCase()).isPresent()) {
            throw new RuntimeException("Mã '" + request.getCode() + "' đã tồn tại");
        }

        Voucher voucher = Voucher.builder()
                .code(request.getCode().toUpperCase().trim())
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

        voucher = voucherRepository.save(voucher);
        return VoucherDto.fromEntity(voucher);
    }

    @Transactional
    public VoucherDto updateVoucher(Long id, VoucherUpdateRequest request) {
        Voucher voucher = voucherRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy voucher"));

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

        voucher = voucherRepository.save(voucher);
        return VoucherDto.fromEntity(voucher);
    }

    @Transactional
    public void toggleActive(Long id) {
        Voucher voucher = voucherRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy voucher"));
        voucher.setIsActive(!voucher.getIsActive());
        voucherRepository.save(voucher);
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
        BigDecimal discount;
        if ("PERCENT".equals(voucher.getDiscountType())) {
            discount = subtotal.multiply(voucher.getDiscountValue())
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            if (voucher.getMaxDiscountAmount() != null && discount.compareTo(voucher.getMaxDiscountAmount()) > 0) {
                discount = voucher.getMaxDiscountAmount();
            }
        } else {
            discount = voucher.getDiscountValue();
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
}
