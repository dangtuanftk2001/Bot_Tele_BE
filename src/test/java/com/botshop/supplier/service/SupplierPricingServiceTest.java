package com.botshop.supplier.service;

import com.botshop.product.entity.Product;
import com.botshop.supplier.entity.SupplierConfig;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class SupplierPricingServiceTest {

    private final SupplierPricingService service = new SupplierPricingService();

    @Test
    void productMarkupPercentWithRoundingAndMinProfit() {
        SupplierConfig cfg = SupplierConfig.builder()
                .defaultPricingMode("MARKUP_PERCENT")
                .defaultMarkupValue(new BigDecimal("20"))
                .defaultMinProfit(new BigDecimal("3000"))
                .roundingStep(1000)
                .build();
        Product p = Product.builder().pricingMode("INHERIT_SUPPLIER").build();

        // 22,000 * 1.2 = 26,400 -> round up 1,000 -> 27,000
        assertEquals(new BigDecimal("27000"),
                service.calculateProductSellPrice(p, cfg, new BigDecimal("22000")));

        // 5,000 * 1.2 = 6,000 < 5,000 + 3,000 minProfit = 8,000 -> 8,000
        assertEquals(new BigDecimal("8000"),
                service.calculateProductSellPrice(p, cfg, new BigDecimal("5000")));
    }

    @Test
    void productFixedModePreservesAdminPrice() {
        SupplierConfig cfg = SupplierConfig.builder()
                .defaultPricingMode("MARKUP_PERCENT")
                .defaultMarkupValue(new BigDecimal("50"))
                .roundingStep(1000)
                .build();
        Product p = Product.builder()
                .pricingMode("FIXED")
                .price(new BigDecimal("35000"))
                .build();

        assertEquals(new BigDecimal("35000"),
                service.calculateProductSellPrice(p, cfg, new BigDecimal("20000")));
    }

    @Test
    void buffTokenThreePricingModes() {
        // 1. PER_BILLION: 48,000 + 500 * 20B = 58,000
        SupplierConfig perB = SupplierConfig.builder()
                .buffPricingMode("PER_BILLION")
                .buffMarkupValue(new BigDecimal("500"))
                .buffMinProfit(new BigDecimal("2000"))
                .buffRoundingStep(1000)
                .build();
        assertEquals(new BigDecimal("58000"),
                service.calculateBuffSellPrice(perB, new BigDecimal("48000"), 20));

        // 2. FIXED_PER_ORDER: 48,000 + 5,000 = 53,000
        SupplierConfig perOrder = SupplierConfig.builder()
                .buffPricingMode("FIXED_PER_ORDER")
                .buffMarkupValue(new BigDecimal("5000"))
                .buffMinProfit(new BigDecimal("2000"))
                .buffRoundingStep(1000)
                .build();
        assertEquals(new BigDecimal("53000"),
                service.calculateBuffSellPrice(perOrder, new BigDecimal("48000"), 20));

        // 3. PERCENT: 48,000 * 1.15 = 55,200 -> ceil 1,000 -> 56,000
        SupplierConfig pct = SupplierConfig.builder()
                .buffPricingMode("PERCENT")
                .buffMarkupValue(new BigDecimal("15"))
                .buffMinProfit(new BigDecimal("2000"))
                .buffRoundingStep(1000)
                .build();
        assertEquals(new BigDecimal("56000"),
                service.calculateBuffSellPrice(pct, new BigDecimal("48000"), 20));
    }

    @Test
    void priceIncreaseGuardPolicies() {
        SupplierConfig strict = SupplierConfig.builder().priceIncreaseGuard("BLOCK_ON_ANY_INCREASE").build();
        SupplierConfig lossOnly = SupplierConfig.builder().priceIncreaseGuard("BLOCK_ON_LOSS").build();

        // Giá nguồn tăng từ 20,000 lên 22,000, vẫn thấp hơn giá bán 27,000
        assertTrue(service.isPriceIncreaseBlocked(strict, new BigDecimal("22000"), new BigDecimal("20000"), new BigDecimal("27000")));
        assertFalse(service.isPriceIncreaseBlocked(lossOnly, new BigDecimal("22000"), new BigDecimal("20000"), new BigDecimal("27000")));

        // Giá nguồn tăng vượt giá bán (28,000 > 27,000) -> cả 2 chế độ đều chặn
        assertTrue(service.isPriceIncreaseBlocked(lossOnly, new BigDecimal("28000"), new BigDecimal("20000"), new BigDecimal("27000")));
        assertTrue(service.isPriceIncreaseBlocked(strict, new BigDecimal("28000"), new BigDecimal("20000"), new BigDecimal("27000")));

        // Giá nguồn không đổi -> cho qua
        assertFalse(service.isPriceIncreaseBlocked(strict, new BigDecimal("20000"), new BigDecimal("20000"), new BigDecimal("27000")));
    }

    @Test
    void buffDisplayPriceLabelAutoCalculatesFromUnitCostAndMarkup() {
        // 1. PER_BILLION: nguồn 1,500đ/1B + lãi 5,000đ/1B -> tự hiển thị 6,500đ/1B
        SupplierConfig perB = SupplierConfig.builder()
                .buffUnitCostVnd(new BigDecimal("1500"))
                .buffPricingMode("PER_BILLION")
                .buffMarkupValue(new BigDecimal("5000"))
                .buffMinProfit(new BigDecimal("2000"))
                .build();
        assertEquals(new BigDecimal("6500"), service.calculateBuffDisplayUnitPriceVnd(perB));
        assertEquals("6,500đ/1B", service.formatBuffDisplayPriceLabel(perB));

        // 2. PERCENT: nguồn 1,500đ/1B + 20% -> 1,800đ/1B
        SupplierConfig pct = SupplierConfig.builder()
                .buffUnitCostVnd(new BigDecimal("1500"))
                .buffPricingMode("PERCENT")
                .buffMarkupValue(new BigDecimal("20"))
                .build();
        assertEquals(new BigDecimal("1800"), service.calculateBuffDisplayUnitPriceVnd(pct));
        assertEquals("1,800đ/1B", service.formatBuffDisplayPriceLabel(pct));

        // 3. FIXED_PER_ORDER: nguồn 1,500đ/1B + 5,000đ/đơn
        SupplierConfig perOrder = SupplierConfig.builder()
                .buffUnitCostVnd(new BigDecimal("1500"))
                .buffPricingMode("FIXED_PER_ORDER")
                .buffMarkupValue(new BigDecimal("5000"))
                .buffMinProfit(new BigDecimal("2000"))
                .build();
        assertEquals("1,500đ/1B + 5,000đ/đơn", service.formatBuffDisplayPriceLabel(perOrder));

        // 4. Chưa đồng bộ giá nguồn -> null (không hiển thị nhãn giả)
        SupplierConfig unsynced = SupplierConfig.builder()
                .buffPricingMode("PER_BILLION")
                .buffMarkupValue(new BigDecimal("5000"))
                .buffPriceLabel("legacy-text")
                .build();
        assertNull(service.calculateBuffDisplayUnitPriceVnd(unsynced));
        assertNull(service.formatBuffDisplayPriceLabel(unsynced));
    }
}
