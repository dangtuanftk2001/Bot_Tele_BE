package com.botshop.product.service;

import com.botshop.product.specification.ProductSpecification;
import com.botshop.product.dto.ProductDto;
import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.exception.ResourceNotFoundException;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.account.repository.AccountRepository;
import com.botshop.order.repository.OrderItemRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import com.botshop.common.dto.PageResponse;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;

import com.botshop.notification.event.AdminNotificationEvent;
import org.springframework.context.ApplicationEventPublisher;
import lombok.RequiredArgsConstructor;

@Service
public class ProductService {

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final OrderItemRepository orderItemRepository;
    private final AccountRepository accountRepository;
    private final PaymentConfigRepository paymentConfigRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository;
    private final com.botshop.supplier.service.SupplierPricingService supplierPricingService;

    public ProductService(ProductRepository productRepository,
                          CategoryRepository categoryRepository,
                          OrderItemRepository orderItemRepository,
                          AccountRepository accountRepository,
                          PaymentConfigRepository paymentConfigRepository,
                          ApplicationEventPublisher eventPublisher) {
        this(productRepository, categoryRepository, orderItemRepository, accountRepository,
                paymentConfigRepository, eventPublisher, null, null);
    }

    @Autowired
    public ProductService(ProductRepository productRepository,
                          CategoryRepository categoryRepository,
                          OrderItemRepository orderItemRepository,
                          AccountRepository accountRepository,
                          PaymentConfigRepository paymentConfigRepository,
                          ApplicationEventPublisher eventPublisher,
                          @Autowired(required = false) com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository,
                          @Autowired(required = false) com.botshop.supplier.service.SupplierPricingService supplierPricingService) {
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.orderItemRepository = orderItemRepository;
        this.accountRepository = accountRepository;
        this.paymentConfigRepository = paymentConfigRepository;
        this.eventPublisher = eventPublisher;
        this.supplierConfigRepository = supplierConfigRepository;
        this.supplierPricingService = supplierPricingService;
    }

    public int getAvailableStock(Product product) {
        if (product == null) return 0;
        if ("AUTO".equalsIgnoreCase(product.getDeliveryMode())) {
            Long warehouseId = product.resolveWarehouseProductId();
            if (warehouseId == null) return 0;
            return Math.toIntExact(accountRepository.countByProductIdAndStatus(warehouseId, "AVAILABLE"));
        }
        return Math.max(0, product.getStockCount() != null ? product.getStockCount() : 0);
    }

    /**
     * Tổng tồn kho theo từng danh mục, gom bằng 2 query thay vì N+1.
     * Cùng quy tắc với getAvailableStock(Product): AUTO đếm account AVAILABLE,
     * còn lại (MANUAL hoặc chưa set deliveryMode) lấy stock_count.
     *
     * Không lọc theo category.isActive: người gọi (menu bot) đã chỉ lấy danh mục đang bật,
     * nên entry thừa không bao giờ được đọc — và lọc ở đây sẽ ép thêm một JOIN vô ích.
     */
    public Map<Long, Integer> getStockByCategory() {
        Map<Long, Integer> result = new HashMap<>();

        for (Object[] row : accountRepository.countAvailableGroupedByCategory("AVAILABLE")) {
            result.merge((Long) row[0], ((Number) row[1]).intValue(), Integer::sum);
        }
        for (Object[] row : productRepository.sumManualStockGroupedByCategory()) {
            // Ép qua Number: SUM() trên MySQL trả BigDecimal, ép thẳng (Integer) sẽ ClassCastException.
            result.merge((Long) row[0], Math.max(0, ((Number) row[1]).intValue()), Integer::sum);
        }
        return result;
    }

    public int getReservedStock(Product product) {
        if (product == null || !"AUTO".equalsIgnoreCase(product.getDeliveryMode())) return 0;
        Long warehouseId = product.resolveWarehouseProductId();
        if (warehouseId == null) return 0;
        return Math.toIntExact(accountRepository.countByProductIdAndStatus(warehouseId, "RESERVED"));
    }

    public int getAvailableStock(Long productId) {
        if (productId == null) return 0;
        Product product = productRepository.findById(productId).orElse(null);
        return getAvailableStock(product);
    }

    public String getPendingRemainingTimeStr(Long productId) {
        if (productId == null) return "ít phút";
        PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
        int timeoutMinutes = (config != null && config.getPaymentTimeoutMinutes() != null && config.getPaymentTimeoutMinutes() > 0)
                ? config.getPaymentTimeoutMinutes()
                : 5;

        java.time.LocalDateTime earliest = orderItemRepository.findEarliestPendingCreatedAt(productId);
        if (earliest == null) {
            return timeoutMinutes + " phút";
        }

        long elapsedSeconds = Math.max(0, java.time.Duration.between(earliest, java.time.LocalDateTime.now()).getSeconds());
        long remainingSeconds = Math.max(0, (timeoutMinutes * 60L) - elapsedSeconds);

        long remMin = remainingSeconds / 60;
        long remSec = remainingSeconds % 60;

        if (remMin > 0 && remSec > 0) {
            return remMin + " phút " + remSec + "s";
        } else if (remMin > 0) {
            return remMin + " phút";
        } else if (remSec > 0) {
            return remSec + " giây";
        } else {
            return "ít giây";
        }
    }

    public PageResponse<ProductDto> getProducts(String keyword, Long categoryId, int page, int size) {
        Specification<Product> spec = Specification.where(ProductSpecification.searchByKeyword(keyword))
                .and(ProductSpecification.filterByCategory(categoryId));
        
        Pageable pageable = PageRequest.of(page, size);
        Page<Product> productPage = productRepository.findAll(spec, pageable);
        
        PageResponse<ProductDto> response = new PageResponse<>();
        response.setContent(productPage.getContent().stream().map(this::mapToDto).collect(Collectors.toList()));
        response.setPageNumber(productPage.getNumber());
        response.setPageSize(productPage.getSize());
        response.setTotalElements(productPage.getTotalElements());
        response.setTotalPages(productPage.getTotalPages());
        response.setLast(productPage.isLast());
        
        return response;
    }

    public ProductDto getProductById(Long id) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + id));
        return mapToDto(product);
    }

    private Category resolveCategory(Long categoryId) {
        if (categoryId != null) {
            return categoryRepository.findById(categoryId)
                    .orElseThrow(() -> new ResourceNotFoundException("Category not found with id: " + categoryId));
        }
        return categoryRepository.findBySlug(Category.DEFAULT_SLUG)
                .orElseThrow(() -> new BusinessException("Danh mục mặc định chưa được khởi tạo. Vui lòng liên hệ quản trị viên!"));
    }

    @org.springframework.transaction.annotation.Transactional
    public ProductDto createProduct(ProductDto productDto) {
        if (productRepository.existsBySlug(productDto.getSlug())) {
            throw new BusinessException("Slug already exists");
        }

        Category category = resolveCategory(productDto.getCategoryId());

        Product product = mapToEntity(productDto, category);
        product.setSharedStockProductId(resolveValidatedSharedStockProductId(
                null, product.getDeliveryMode(), productDto.getSharedStockProductId()));
        if (!currentUserIsAdmin()) {
            // STAFF chỉ tạo được bản nháp, ADMIN kiểm tra giá/chế độ giao rồi mới mở bán
            product.setIsActive(false);
        }
        Product savedProduct = productRepository.save(product);
        
        long priceLong = savedProduct.getPrice() != null ? savedProduct.getPrice().longValue() : 0L;
        String formattedPrice = java.text.NumberFormat.getInstance(java.util.Locale.forLanguageTag("vi-VN")).format(priceLong);
        eventPublisher.publishEvent(new AdminNotificationEvent(
                "Sản phẩm mới",
                "Admin vừa tạo sản phẩm: " + savedProduct.getName() + " (Giá: " + formattedPrice + "đ)",
                "PRODUCT",
                String.valueOf(savedProduct.getId())
        ));

        return mapToDto(savedProduct);
    }

    @org.springframework.transaction.annotation.Transactional
    public ProductDto updateProduct(Long id, ProductDto productDto) {
        Product product = productRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + id));

        if (!product.getSlug().equals(productDto.getSlug()) && productRepository.existsBySlug(productDto.getSlug())) {
            throw new BusinessException("Slug already exists");
        }

        Category category = resolveCategory(productDto.getCategoryId());

        String oldMode = product.getDeliveryMode();
        String newMode = productDto.getDeliveryMode();

        // Các thay đổi quyết định tiền/kho chỉ ADMIN: đổi giá, mở bán, đổi chế độ giao
        // (STAFF đổi AUTO -> MANUAL rồi reserve/release trên đơn MANUAL để đọc kho)
        if (!currentUserIsAdmin()) {
            if (product.getPrice() != null && productDto.getPrice() != null
                    && product.getPrice().compareTo(productDto.getPrice()) != 0) {
                throw new BusinessException("Chỉ ADMIN được thay đổi giá bán");
            }
            if (Boolean.TRUE.equals(productDto.getIsActive()) && !Boolean.TRUE.equals(product.getIsActive())) {
                throw new BusinessException("Chỉ ADMIN được mở bán sản phẩm");
            }
            if (newMode != null && !newMode.equalsIgnoreCase(oldMode)) {
                throw new BusinessException("Chỉ ADMIN được đổi chế độ giao hàng");
            }
            Long currentShared = product.getSharedStockProductId();
            Long requestedShared = productDto.getSharedStockProductId();
            if (!java.util.Objects.equals(currentShared, requestedShared)) {
                throw new BusinessException("Chỉ ADMIN được thay đổi liên kết kho dùng chung");
            }
        }

        product.setCategory(category);
        product.setName(productDto.getName());
        product.setSlug(productDto.getSlug());
        product.setDescription(productDto.getDescription());
        product.setPrice(productDto.getPrice());
        if (currentUserIsAdmin()) {
            product.setCostPrice(productDto.getCostPrice());
        }
        product.setImageUrl(productDto.getImageUrl());
        product.setIconCustomEmojiId(com.botshop.bot.BotEmojiUtil.normalizeStoredIcon(productDto.getIconCustomEmojiId()));
        product.setDurationDays(productDto.getDurationDays() != null && productDto.getDurationDays() > 0
                ? productDto.getDurationDays() : null);

        if (productDto.getIsActive() != null) product.setIsActive(productDto.getIsActive());

        // Định nghĩa chung của "đơn chưa hoàn tất": mọi trạng thái còn đường hoàn kho.
        // Dùng cho cả việc đổi chế độ giao hàng lẫn việc sửa tồn kho thủ công, để hai nơi
        // không bao giờ lệch nhau. DELIVERY_FAILED không có ở đây vì chỉ đơn AUTO vào được.
        java.util.List<String> activeStatuses = java.util.List.of(
                "PENDING", "DELIVERY_PENDING", "SUPPLIER_PENDING", "PAID_MANUAL_PENDING",
                "PAID_REVIEW_REQUIRED", "DELIVERY_REVIEW_REQUIRED", "SUPPLIER_REVIEW_REQUIRED"
        );

        if (newMode != null && !newMode.equalsIgnoreCase(oldMode)) {
            // 1. Kiểm tra đơn hàng dở dang
            if (orderItemRepository.existsActiveOrdersByProductId(id, activeStatuses)) {
                throw new BusinessException("Không thể đổi chế độ giao hàng khi đang có đơn hàng chưa hoàn tất cho sản phẩm này!");
            }

            // 2. Chuyển AUTO -> MANUAL
            if ("MANUAL".equalsIgnoreCase(newMode)) {
                int reservedCount = getReservedStock(product);
                if (reservedCount > 0) {
                    throw new BusinessException("Không thể chuyển sang MANUAL vì còn " + reservedCount + " tài khoản đang được giữ chỗ (RESERVED)!");
                }
                product.setDeliveryMode("MANUAL");
                product.setStockCount(productDto.getStockCount() != null ? Math.max(0, productDto.getStockCount()) : 0);
            }
            // 3. Chuyển MANUAL/EXTERNAL_API -> AUTO
            else if ("AUTO".equalsIgnoreCase(newMode)) {
                product.setDeliveryMode("AUTO");
                product.setStockCount(0); // Quản lý hoàn toàn theo bảng account AVAILABLE
            }
            // 4. Chuyển sang EXTERNAL_API (Dropship từ API nguồn)
            else if ("EXTERNAL_API".equalsIgnoreCase(newMode)) {
                int reservedCount = getReservedStock(product);
                if (reservedCount > 0) {
                    throw new BusinessException("Không thể chuyển sang EXTERNAL_API vì còn " + reservedCount + " tài khoản đang được giữ chỗ (RESERVED)!");
                }
                product.setDeliveryMode("EXTERNAL_API");
            }
        } else {
            // stockCount == null nghĩa là admin không đụng tới ô tồn kho -> không can thiệp.
            // Frontend chỉ gửi trường này khi admin thực sự đổi con số, nhờ đó việc sửa
            // giá/mô tả không bị chặn oan khi có khách mua xen vào lúc modal đang mở.
            if ("MANUAL".equalsIgnoreCase(product.getDeliveryMode()) && productDto.getStockCount() != null) {
                if (orderItemRepository.existsActiveOrdersByProductId(id, activeStatuses)) {
                    throw new BusinessException(
                            "Không thể sửa tồn kho khi sản phẩm còn đơn hàng chưa hoàn tất (đang giữ chỗ hoặc chờ giao). "
                                    + "Vui lòng xử lý xong các đơn đó rồi sửa lại.");
                }
                product.setStockCount(Math.max(0, productDto.getStockCount()));
            }
        }

        if (productDto.getAccountFormat() != null) product.setAccountFormat(productDto.getAccountFormat());
        if (productDto.getDisplayType() != null) product.setDisplayType(productDto.getDisplayType());
        if (productDto.getAttributes() != null) product.setAttributes(productDto.getAttributes());

        if ("AUTO".equalsIgnoreCase(product.getDeliveryMode())) {
            if (currentUserIsAdmin()) {
                product.setSharedStockProductId(resolveValidatedSharedStockProductId(
                        product.getId(), product.getDeliveryMode(), productDto.getSharedStockProductId()));
            }
        } else {
            product.setSharedStockProductId(null);
        }

        if ("EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode())) {
            if (productDto.getSupplierId() != null) product.setSupplierId(productDto.getSupplierId());
            if (productDto.getExternalProductId() != null) {
                product.setExternalProductId(productDto.getExternalProductId());
                if (productDto.getExternalProductKey() == null
                        && (product.getExternalVariantKey() == null || product.getExternalVariantKey().isBlank())) {
                    product.setExternalProductKey(String.valueOf(productDto.getExternalProductId()));
                }
            }
            if (productDto.getExternalProductKey() != null) {
                String k = productDto.getExternalProductKey().trim();
                product.setExternalProductKey(k.isEmpty() ? null : k);
            }
            if (productDto.getExternalVariantKey() != null) {
                String v = productDto.getExternalVariantKey().trim();
                product.setExternalVariantKey(v.isEmpty() ? null : v);
            }
            if (productDto.getPricingMode() != null) product.setPricingMode(productDto.getPricingMode());
            product.setMarkupValue(productDto.getMarkupValue());
            product.setMinProfit(productDto.getMinProfit());

            // Tự động tính lại giá bán nếu có giá vốn nguồn và không đặt FIXED
            if (!"FIXED".equalsIgnoreCase(product.getPricingMode())
                    && product.getSupplierCostPrice() != null && product.getSupplierCostPrice().signum() > 0
                    && supplierPricingService != null && supplierConfigRepository != null) {
                com.botshop.supplier.entity.SupplierConfig sup = product.getSupplierId() != null
                        ? supplierConfigRepository.findById(product.getSupplierId()).orElse(null)
                        : supplierConfigRepository.findFirstByOrderByIdAsc().orElse(null);
                java.math.BigDecimal recalculated = supplierPricingService.calculateProductSellPrice(product, sup, product.getSupplierCostPrice());
                if (recalculated != null && recalculated.signum() > 0) {
                    product.setPrice(recalculated);
                }
            }
        }

        product = productRepository.save(product);
        return mapToDto(product);
    }

    @org.springframework.transaction.annotation.Transactional
    public void deleteProduct(Long id) {
        if (!productRepository.existsById(id)) {
            throw new ResourceNotFoundException("Product not found");
        }
        if (accountRepository.existsByProductId(id)) {
            throw new BusinessException("Không thể xóa sản phẩm này vì vẫn còn dữ liệu tài khoản trong kho. Bạn có thể chuyển sang trạng thái Ngừng bán (Tắt hoạt động)!");
        }
        if (orderItemRepository.existsByProductId(id)) {
            throw new BusinessException("Không thể xóa sản phẩm này vì đã từng phát sinh đơn hàng trong hệ thống. Bạn có thể chuyển sang trạng thái Ngừng bán (Tắt hoạt động)!");
        }
        productRepository.deleteById(id);
    }

    private boolean currentUserIsAdmin() {
        org.springframework.security.core.Authentication auth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> "ADMIN".equals(a.getAuthority()));
    }

    private ProductDto mapToDto(Product product) {
        ProductDto dto = new ProductDto();
        dto.setId(product.getId());
        dto.setCategoryId(product.getCategory().getId());
        dto.setName(product.getName());
        dto.setSlug(product.getSlug());
        dto.setDescription(product.getDescription());
        dto.setPrice(product.getPrice());
        dto.setCostPrice(product.getCostPrice());
        dto.setImageUrl(product.getImageUrl());
        dto.setIconCustomEmojiId(product.getIconCustomEmojiId());
        dto.setIsActive(product.getIsActive());
        dto.setDeliveryMode(product.getDeliveryMode());
        dto.setStockCount(getAvailableStock(product));
        if ("AUTO".equalsIgnoreCase(product.getDeliveryMode())) {
            // getAvailableStock() ở trên đã đếm kho rồi, dùng lại kết quả để khỏi query 2 lần
            dto.setWarehouseAvailableCount(dto.getStockCount());
        } else {
            dto.setWarehouseAvailableCount(
                    Math.toIntExact(accountRepository.countByProductIdAndStatus(product.getId(), "AVAILABLE")));
        }
        dto.setAccountFormat(product.getAccountFormat());
        dto.setDisplayType(product.getDisplayType());
        dto.setAttributes(product.getAttributes());
        dto.setSupplierId(product.getSupplierId());
        dto.setExternalProductId(product.getExternalProductId());
        dto.setExternalProductKey(product.getExternalProductKey());
        dto.setExternalVariantKey(product.getExternalVariantKey());
        dto.setPricingMode(product.getPricingMode());
        dto.setMarkupValue(product.getMarkupValue());
        dto.setMinProfit(product.getMinProfit());
        dto.setSupplierCostPrice(product.getSupplierCostPrice());
        dto.setSupplierDiscountThreshold(product.getSupplierDiscountThreshold());
        dto.setSupplierDiscountPrice(product.getSupplierDiscountPrice());
        dto.setLastStockSyncedAt(product.getLastStockSyncedAt());
        dto.setDurationDays(product.getDurationDays());
        dto.setSharedStockProductId(product.getSharedStockProductId());
        if (product.getSharedStockProductId() != null) {
            productRepository.findById(product.getSharedStockProductId())
                    .ifPresent(parent -> dto.setSharedStockProductName(parent.getName()));
        }
        dto.setCreatedAt(product.getCreatedAt());
        return dto;
    }

    private Long resolveValidatedSharedStockProductId(Long currentProductId, String deliveryMode, Long requestedSharedId) {
        if (!"AUTO".equalsIgnoreCase(deliveryMode) || requestedSharedId == null) {
            return null;
        }
        if (currentProductId != null && requestedSharedId.equals(currentProductId)) {
            throw new BusinessException("Không thể liên kết dùng chung kho với chính sản phẩm này!");
        }
        Product target = productRepository.findById(requestedSharedId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy sản phẩm nguồn kho #" + requestedSharedId));
        if (!"AUTO".equalsIgnoreCase(target.getDeliveryMode())) {
            throw new BusinessException("Chỉ có thể dùng chung kho với sản phẩm ở chế độ AUTO!");
        }
        if (target.getSharedStockProductId() != null) {
            throw new BusinessException("Sản phẩm \"" + target.getName() + "\" đang dùng chung kho của sản phẩm khác (#"
                    + target.getSharedStockProductId() + "), vui lòng chọn sản phẩm gốc!");
        }
        if (currentProductId != null) {
            if (productRepository.existsBySharedStockProductId(currentProductId)) {
                throw new BusinessException("Sản phẩm này đang là kho gốc cho sản phẩm khác, không thể trỏ sang kho thứ 3!");
            }
            long ownAvailable = accountRepository.countByProductIdAndStatus(currentProductId, "AVAILABLE");
            long ownReserved = accountRepository.countByProductIdAndStatus(currentProductId, "RESERVED");
            if (ownAvailable > 0 || ownReserved > 0) {
                throw new BusinessException("Sản phẩm này đang có " + (ownAvailable + ownReserved)
                        + " tài khoản riêng trong kho (AVAILABLE/RESERVED). Vui lòng xử lý hết trước khi chuyển sang dùng chung kho!");
            }
        }
        return target.getId();
    }

    private Product mapToEntity(ProductDto dto, Category category) {
        String normalizedExtKey = dto.getExternalProductKey() != null && !dto.getExternalProductKey().isBlank()
                ? dto.getExternalProductKey().trim()
                : (dto.getExternalProductId() != null ? String.valueOf(dto.getExternalProductId()) : null);
        String normalizedVarKey = dto.getExternalVariantKey() != null && !dto.getExternalVariantKey().isBlank()
                ? dto.getExternalVariantKey().trim()
                : null;
        return Product.builder()
                .category(category)
                .name(dto.getName())
                .slug(dto.getSlug())
                .description(dto.getDescription())
                .price(dto.getPrice())
                .costPrice(dto.getCostPrice())
                .imageUrl(dto.getImageUrl())
                .iconCustomEmojiId(com.botshop.bot.BotEmojiUtil.normalizeStoredIcon(dto.getIconCustomEmojiId()))
                .durationDays(dto.getDurationDays() != null && dto.getDurationDays() > 0 ? dto.getDurationDays() : null)
                .isActive(dto.getIsActive() != null ? dto.getIsActive() : true)
                .deliveryMode(dto.getDeliveryMode() != null ? dto.getDeliveryMode() : "AUTO")
                .accountFormat(dto.getAccountFormat() != null ? dto.getAccountFormat() : "Tài khoản|Mật khẩu")
                .displayType(dto.getDisplayType() != null ? dto.getDisplayType() : "MULTI_LINE")
                .attributes(dto.getAttributes() != null ? dto.getAttributes() : new java.util.HashMap<>())
                .supplierId(dto.getSupplierId())
                .externalProductId(dto.getExternalProductId())
                .externalProductKey(normalizedExtKey)
                .externalVariantKey(normalizedVarKey)
                .pricingMode(dto.getPricingMode() != null ? dto.getPricingMode() : "INHERIT_SUPPLIER")
                .markupValue(dto.getMarkupValue())
                .minProfit(dto.getMinProfit())
                .supplierCostPrice(dto.getSupplierCostPrice())
                .stockCount(("MANUAL".equalsIgnoreCase(dto.getDeliveryMode()) || "EXTERNAL_API".equalsIgnoreCase(dto.getDeliveryMode()))
                        && dto.getStockCount() != null
                        ? dto.getStockCount()
                        : 0)
                .build();
    }
}
