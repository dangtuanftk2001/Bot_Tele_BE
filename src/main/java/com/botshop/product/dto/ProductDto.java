package com.botshop.product.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@Getter
@Setter
public class ProductDto {
    private Long id;

    private Long categoryId;

    @NotBlank
    private String name;

    @NotBlank
    private String slug;

    private String description;

    @NotNull(message = "Giá bán không được để trống")
    @Positive(message = "Giá bán phải lớn hơn 0")
    @Digits(integer = 17, fraction = 0, message = "Giá bán phải là số đồng nguyên và không vượt giới hạn cho phép")
    private BigDecimal price;

    /** Giá vốn mặc định cho sản phẩm kho nhà (VNĐ / tài khoản). Có thể để trống. */
    @PositiveOrZero(message = "Giá vốn không được là số âm")
    @Digits(integer = 17, fraction = 2, message = "Giá vốn không hợp lệ")
    private BigDecimal costPrice;

    private String imageUrl;

    /** ID custom emoji làm icon nút sản phẩm trên bot. Để trống nếu chưa có. */
    private String iconCustomEmojiId;

    private Boolean isActive = true;

    private String deliveryMode = "AUTO";

    @PositiveOrZero(message = "Tồn kho không được là số âm")
    private Integer stockCount = 0;

    /**
     * Số tài khoản AVAILABLE thực có trong kho. Chỉ đọc, dùng để đối chiếu với stockCount
     * của sản phẩm MANUAL (hai con số này độc lập nhau).
     */
    private Integer warehouseAvailableCount;

    /** ID sản phẩm AUTO gốc nếu gói này dùng chung kho tài khoản. */
    private Long sharedStockProductId;

    /** Tên sản phẩm AUTO gốc (chỉ đọc, phục vụ hiển thị Web Admin). */
    private String sharedStockProductName;

    private String accountFormat = "Tài khoản|Mật khẩu";

    private String displayType = "MULTI_LINE";

    private Map<String, String> attributes = new HashMap<>();

    private Long supplierId;
    private Long externalProductId;
    private String externalProductKey;
    private String externalVariantKey;
    private String pricingMode = "INHERIT_SUPPLIER";
    private BigDecimal markupValue;
    private BigDecimal minProfit;
    private BigDecimal supplierCostPrice;
    private Integer supplierDiscountThreshold;
    private BigDecimal supplierDiscountPrice;
    private LocalDateTime lastStockSyncedAt;

    /** Thời hạn sử dụng gói (tính theo ngày) dùng để nhắc gia hạn. Để trống để tự nhận diện theo tên SP. */
    @Positive(message = "Thời hạn gói phải lớn hơn 0 ngày")
    private Integer durationDays;

    private LocalDateTime createdAt;
}

