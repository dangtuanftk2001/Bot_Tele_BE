package com.botshop.supplier.service;

import com.botshop.product.entity.Product;
import com.botshop.supplier.entity.SupplierConfig;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
public class SupplierPricingService {

    /**
     * Tính giá bán đồng nguyên VND cho sản phẩm EXTERNAL_API dựa trên giá nguồn + cấu hình giá.
     * Nếu pricingMode = FIXED thì giữ nguyên giá hiện tại của sản phẩm.
     */
    public BigDecimal calculateProductSellPrice(Product product, SupplierConfig supplier, BigDecimal supplierCostVnd) {
        if (supplierCostVnd == null || supplierCostVnd.signum() <= 0) {
            return product != null ? product.getPrice() : BigDecimal.ZERO;
        }

        String rawMode = product != null ? product.getPricingMode() : "INHERIT_SUPPLIER";
        String effectiveMode;
        BigDecimal markupValue;
        BigDecimal minProfit;
        int roundingStep = (supplier != null && supplier.getRoundingStep() != null && supplier.getRoundingStep() > 0)
                ? supplier.getRoundingStep()
                : 1000;

        if ("FIXED".equalsIgnoreCase(rawMode)) {
            return product != null && product.getPrice() != null
                    ? product.getPrice().setScale(0, RoundingMode.CEILING)
                    : roundUpToStep(supplierCostVnd, roundingStep);
        }

        if (rawMode == null || "INHERIT_SUPPLIER".equalsIgnoreCase(rawMode)) {
            effectiveMode = supplier != null && supplier.getDefaultPricingMode() != null
                    ? supplier.getDefaultPricingMode()
                    : "MARKUP_PERCENT";
            markupValue = supplier != null && supplier.getDefaultMarkupValue() != null
                    ? supplier.getDefaultMarkupValue()
                    : new BigDecimal("20");
            minProfit = supplier != null && supplier.getDefaultMinProfit() != null
                    ? supplier.getDefaultMinProfit()
                    : BigDecimal.ZERO;
        } else {
            effectiveMode = rawMode;
            markupValue = product != null && product.getMarkupValue() != null
                    ? product.getMarkupValue()
                    : (supplier != null && supplier.getDefaultMarkupValue() != null ? supplier.getDefaultMarkupValue() : BigDecimal.ZERO);
            minProfit = product != null && product.getMinProfit() != null
                    ? product.getMinProfit()
                    : (supplier != null && supplier.getDefaultMinProfit() != null ? supplier.getDefaultMinProfit() : BigDecimal.ZERO);
        }

        if ("FIXED".equalsIgnoreCase(effectiveMode)) {
            return product != null && product.getPrice() != null && product.getPrice().signum() > 0
                    ? product.getPrice().setScale(0, RoundingMode.CEILING)
                    : roundUpToStep(supplierCostVnd.add(minProfit), roundingStep);
        }

        BigDecimal computed;
        if ("MARKUP_FIXED".equalsIgnoreCase(effectiveMode)) {
            computed = supplierCostVnd.add(nonNegative(markupValue));
        } else {
            // MARKUP_PERCENT
            BigDecimal multiplier = BigDecimal.ONE.add(
                    nonNegative(markupValue).divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
            computed = supplierCostVnd.multiply(multiplier);
        }

        BigDecimal floorWithMinProfit = supplierCostVnd.add(nonNegative(minProfit));
        if (computed.compareTo(floorWithMinProfit) < 0) {
            computed = floorWithMinProfit;
        }

        return roundUpToStep(computed, roundingStep);
    }

    /**
     * Tính giá bán đồng nguyên VND cho đơn Buff Token Muse AI.
     * Hỗ trợ 3 chế độ:
     * - PER_BILLION: cộng markupValue cho mỗi 1B token
     * - FIXED_PER_ORDER: cộng markupValue cố định cho mỗi đơn
     * - PERCENT: cộng markupValue % trên giá nguồn sell_price_vnd
     */
    public BigDecimal calculateBuffSellPrice(SupplierConfig supplier, BigDecimal supplierCostVnd, int totalBillions) {
        if (supplierCostVnd == null || supplierCostVnd.signum() <= 0) {
            return BigDecimal.ZERO;
        }

        String mode = supplier != null && supplier.getBuffPricingMode() != null
                ? supplier.getBuffPricingMode()
                : "PER_BILLION";
        BigDecimal markupValue = supplier != null && supplier.getBuffMarkupValue() != null
                ? nonNegative(supplier.getBuffMarkupValue())
                : new BigDecimal("500");
        BigDecimal minProfit = supplier != null && supplier.getBuffMinProfit() != null
                ? nonNegative(supplier.getBuffMinProfit())
                : BigDecimal.ZERO;
        int roundingStep = (supplier != null && supplier.getBuffRoundingStep() != null && supplier.getBuffRoundingStep() > 0)
                ? supplier.getBuffRoundingStep()
                : 1000;

        BigDecimal computed;
        if ("FIXED_PER_ORDER".equalsIgnoreCase(mode)) {
            computed = supplierCostVnd.add(markupValue);
        } else if ("PERCENT".equalsIgnoreCase(mode)) {
            BigDecimal multiplier = BigDecimal.ONE.add(
                    markupValue.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
            computed = supplierCostVnd.multiply(multiplier);
        } else {
            // PER_BILLION
            int safeB = Math.max(1, totalBillions);
            computed = supplierCostVnd.add(markupValue.multiply(BigDecimal.valueOf(safeB)));
        }

        BigDecimal floorWithMinProfit = supplierCostVnd.add(minProfit);
        if (computed.compareTo(floorWithMinProfit) < 0) {
            computed = floorWithMinProfit;
        }

        return roundUpToStep(computed, roundingStep);
    }

    /**
     * Tính đơn giá bán tự động cho 1B token dựa trên giá gốc nguồn (buffUnitCostVnd)
     * và công thức cộng lãi Admin đã cài đặt.
     * - PER_BILLION: unitCost + buffMarkupValue (VD: 1,500 + 5,000 = 6,500đ/1B)
     * - PERCENT: unitCost * (1 + buffMarkupValue / 100)
     * - FIXED_PER_ORDER: đơn giá cơ bản 1B = unitCost (cộng phí cố định mỗi đơn)
     */
    public BigDecimal calculateBuffDisplayUnitPriceVnd(SupplierConfig supplier) {
        if (supplier == null || supplier.getBuffUnitCostVnd() == null || supplier.getBuffUnitCostVnd().signum() <= 0) {
            return null;
        }
        BigDecimal unitCost = supplier.getBuffUnitCostVnd();
        String mode = supplier.getBuffPricingMode() != null ? supplier.getBuffPricingMode() : "PER_BILLION";
        BigDecimal markup = nonNegative(supplier.getBuffMarkupValue());

        if ("FIXED_PER_ORDER".equalsIgnoreCase(mode)) {
            return unitCost.setScale(0, RoundingMode.CEILING);
        }
        if ("PERCENT".equalsIgnoreCase(mode)) {
            BigDecimal multiplier = BigDecimal.ONE.add(
                    markup.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
            return unitCost.multiply(multiplier).setScale(0, RoundingMode.CEILING);
        }
        // PER_BILLION
        return unitCost.add(markup).setScale(0, RoundingMode.CEILING);
    }

    /**
     * Tạo nhãn giá tự động hiển thị trên nút Telegram Bot & tin nhắn hướng dẫn Buff Token (VD: "6,500đ/1B").
     * Hoàn toàn tự động theo giá nguồn + lãi Admin đã set; trả null nếu chưa đồng bộ được giá nguồn.
     */
    public String formatBuffDisplayPriceLabel(SupplierConfig supplier) {
        BigDecimal unitSell = calculateBuffDisplayUnitPriceVnd(supplier);
        if (unitSell == null || unitSell.signum() <= 0) {
            return null;
        }
        String mode = supplier.getBuffPricingMode() != null ? supplier.getBuffPricingMode() : "PER_BILLION";
        if ("FIXED_PER_ORDER".equalsIgnoreCase(mode)) {
            BigDecimal effectiveFee = nonNegative(supplier.getBuffMarkupValue())
                    .max(nonNegative(supplier.getBuffMinProfit()))
                    .setScale(0, RoundingMode.CEILING);
            if (effectiveFee.signum() > 0) {
                return String.format(java.util.Locale.US, "%,dđ/1B + %,dđ/đơn",
                        unitSell.longValue(), effectiveFee.longValue());
            }
        }
        return String.format(java.util.Locale.US, "%,dđ/1B", unitSell.longValue());
    }

    /**
     * Kiểm tra giá nguồn có bị tăng vượt mức cho phép hay không.
     * - BLOCK_ON_ANY_INCREASE: chặn nếu giá nguồn mới > giá nguồn lúc đặt HOẶC > giá bán cho khách.
     * - BLOCK_ON_LOSS: chỉ chặn nếu giá nguồn mới > giá bán cho khách.
     */
    public boolean isPriceIncreaseBlocked(SupplierConfig supplier,
                                          BigDecimal liveTotalCostVnd,
                                          BigDecimal expectedCostAtCheckoutVnd,
                                          BigDecimal soldTotalVnd) {
        if (liveTotalCostVnd == null) {
            return false;
        }
        // Luôn chặn nếu bị bán lỗ (giá nguồn > giá khách đã trả)
        if (soldTotalVnd != null && liveTotalCostVnd.compareTo(soldTotalVnd) > 0) {
            return true;
        }
        String guard = supplier != null && supplier.getPriceIncreaseGuard() != null
                ? supplier.getPriceIncreaseGuard()
                : "BLOCK_ON_ANY_INCREASE";
        if ("BLOCK_ON_ANY_INCREASE".equalsIgnoreCase(guard)
                && expectedCostAtCheckoutVnd != null
                && expectedCostAtCheckoutVnd.signum() > 0
                && liveTotalCostVnd.compareTo(expectedCostAtCheckoutVnd) > 0) {
            return true;
        }
        return false;
    }

    public BigDecimal roundUpToStep(BigDecimal amount, int step) {
        if (amount == null) return BigDecimal.ZERO;
        if (step <= 1) {
            return amount.setScale(0, RoundingMode.CEILING);
        }
        BigDecimal stepBd = BigDecimal.valueOf(step);
        return amount.divide(stepBd, 0, RoundingMode.CEILING).multiply(stepBd).setScale(0, RoundingMode.UNNECESSARY);
    }

    private BigDecimal nonNegative(BigDecimal val) {
        return val != null && val.signum() > 0 ? val : BigDecimal.ZERO;
    }
}
