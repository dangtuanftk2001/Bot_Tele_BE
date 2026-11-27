package com.botshop.supplier.service;

import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.exception.ResourceNotFoundException;
import com.botshop.common.security.CryptoService;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.SupplierAdminDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class SupplierAdminService {

    private final SupplierConfigRepository supplierConfigRepository;
    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final SupplierApiClient apiClient;
    private final SupplierPricingService pricingService;
    private final SupplierSyncService syncService;
    private final CryptoService cryptoService;
    private final StepUpAuthService stepUpAuthService;

    @Transactional
    public SupplierConfig getOrCreateDefaultConfig() {
        return supplierConfigRepository.findFirstByOrderByIdAsc()
                .orElseGet(() -> supplierConfigRepository.save(SupplierConfig.builder().build()));
    }

    @Transactional
    public SupplierAdminDtos.SupplierConfigResponse getDefaultConfigResponse() {
        return toResponse(getOrCreateDefaultConfig());
    }

    @Transactional
    public SupplierAdminDtos.SupplierConfigResponse updateDefaultConfig(
            SupplierAdminDtos.SupplierConfigUpdateRequest req, String adminUsername) {
        SupplierConfig config = getOrCreateDefaultConfig();

        if (req.getName() != null && !req.getName().isBlank()) {
            config.setName(req.getName().trim());
        }
        if (req.getBaseUrl() != null && !req.getBaseUrl().isBlank()) {
            String trimmedUrl = req.getBaseUrl().trim();
            if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
                throw new BusinessException("Base URL phải bắt đầu bằng http:// hoặc https://");
            }
            config.setBaseUrl(trimmedUrl);
        }
        if (Boolean.TRUE.equals(req.getClearApiKey())) {
            config.setApiKeyEncrypted(null);
            config.setIsActive(false);
        } else if (req.getApiKey() != null && !req.getApiKey().isBlank()) {
            config.setApiKeyEncrypted(cryptoService.encrypt(req.getApiKey().trim()));
        }

        if (req.getIsActive() != null) {
            if (Boolean.TRUE.equals(req.getIsActive())
                    && (config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank())) {
                throw new BusinessException("Vui lòng nhập API Key trước khi bật nguồn hàng API");
            }
            config.setIsActive(req.getIsActive());
        }
        if (req.getTimeoutMs() != null) {
            config.setTimeoutMs(Math.max(3000, Math.min(req.getTimeoutMs(), 60000)));
        }
        if (req.getSyncIntervalSeconds() != null) {
            config.setSyncIntervalSeconds(Math.max(15, Math.min(req.getSyncIntervalSeconds(), 3600)));
        }
        if (req.getRestockBroadcastEnabled() != null) {
            config.setRestockBroadcastEnabled(req.getRestockBroadcastEnabled());
        }
        if (req.getRestockCooldownMinutes() != null) {
            config.setRestockCooldownMinutes(Math.max(0, Math.min(req.getRestockCooldownMinutes(), 1440)));
        }
        if (req.getRestockBroadcastTemplate() != null) {
            String tpl = req.getRestockBroadcastTemplate().trim();
            if (tpl.length() > 4096) {
                throw new BusinessException("Mẫu tin nhắn thông báo hàng mới về không được vượt quá 4096 ký tự");
            }
            config.setRestockBroadcastTemplate(tpl.isEmpty() ? null : tpl);
        }
        if (req.getPriceIncreaseGuard() != null && !req.getPriceIncreaseGuard().isBlank()) {
            config.setPriceIncreaseGuard(req.getPriceIncreaseGuard().trim().toUpperCase());
        }
        if (req.getDefaultPricingMode() != null && !req.getDefaultPricingMode().isBlank()) {
            config.setDefaultPricingMode(req.getDefaultPricingMode().trim().toUpperCase());
        }
        if (req.getDefaultMarkupValue() != null) {
            config.setDefaultMarkupValue(req.getDefaultMarkupValue().max(BigDecimal.ZERO));
        }
        if (req.getDefaultMinProfit() != null) {
            config.setDefaultMinProfit(req.getDefaultMinProfit().max(BigDecimal.ZERO));
        }
        if (req.getRoundingStep() != null && req.getRoundingStep() >= 1) {
            config.setRoundingStep(req.getRoundingStep());
        }
        if (req.getLowBalanceThresholdVnd() != null) {
            config.setLowBalanceThresholdVnd(req.getLowBalanceThresholdVnd().max(BigDecimal.ZERO));
        }
        if (req.getBuffEnabled() != null) {
            config.setBuffEnabled(req.getBuffEnabled());
            config.setBuffCategoryId(req.getBuffCategoryId() != null && req.getBuffCategoryId() > 0 ? req.getBuffCategoryId() : null);
            String priceLabel = req.getBuffPriceLabel() != null ? req.getBuffPriceLabel().trim() : null;
            config.setBuffPriceLabel(priceLabel != null && !priceLabel.isEmpty() ? priceLabel : null);
        } else {
            if (req.getBuffCategoryId() != null) {
                config.setBuffCategoryId(req.getBuffCategoryId() > 0 ? req.getBuffCategoryId() : null);
            }
            if (req.getBuffPriceLabel() != null) {
                String priceLabel = req.getBuffPriceLabel().trim();
                config.setBuffPriceLabel(!priceLabel.isEmpty() ? priceLabel : null);
            }
        }
        if (req.getBuffPricingMode() != null && !req.getBuffPricingMode().isBlank()) {
            config.setBuffPricingMode(req.getBuffPricingMode().trim().toUpperCase());
        }
        if (req.getBuffMarkupValue() != null) {
            config.setBuffMarkupValue(req.getBuffMarkupValue().max(BigDecimal.ZERO));
        }
        if (req.getBuffMinProfit() != null) {
            config.setBuffMinProfit(req.getBuffMinProfit().max(BigDecimal.ZERO));
        }
        if (req.getBuffRoundingStep() != null && req.getBuffRoundingStep() >= 1) {
            config.setBuffRoundingStep(req.getBuffRoundingStep());
        }

        config = supplierConfigRepository.save(config);

        // Tính lại giá các sản phẩm EXTERNAL_API đang kế thừa công thức giá từ nhà cung cấp
        List<Product> linked = productRepository.findBySupplierId(config.getId());
        for (Product product : linked) {
            if ("EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode())
                    && "INHERIT_SUPPLIER".equalsIgnoreCase(product.getPricingMode())
                    && product.getSupplierCostPrice() != null && product.getSupplierCostPrice().signum() > 0) {
                BigDecimal newPrice = pricingService.calculateProductSellPrice(product, config, product.getSupplierCostPrice());
                if (newPrice != null && newPrice.signum() > 0) {
                    product.setPrice(newPrice);
                    productRepository.save(product);
                }
            }
        }

        stepUpAuthService.audit(adminUsername, "UPDATE_SUPPLIER_CONFIG", String.valueOf(config.getId()),
                "Cập nhật cấu hình nguồn hàng API (" + config.getBaseUrl() + "), active=" + config.getIsActive()
                        + ", buffEnabled=" + config.getBuffEnabled());

        return toResponse(config);
    }

    public SupplierAdminDtos.TestConnectionResponse testConnection(SupplierAdminDtos.TestConnectionRequest req) {
        SupplierConfig config = getOrCreateDefaultConfig();
        String baseUrl = (req != null && req.getBaseUrl() != null && !req.getBaseUrl().isBlank())
                ? req.getBaseUrl().trim()
                : config.getBaseUrl();
        boolean usingUnsavedKey = req != null && req.getApiKey() != null && !req.getApiKey().isBlank();
        String plainKey = usingUnsavedKey
                ? req.getApiKey().trim()
                : (config.getApiKeyEncrypted() != null ? cryptoService.decrypt(config.getApiKeyEncrypted()) : null);

        if (plainKey == null || plainKey.isBlank()) {
            return SupplierAdminDtos.TestConnectionResponse.builder()
                    .success(false)
                    .message("Chưa có API Key để kiểm tra kết nối")
                    .build();
        }

        int timeoutMs = config.getTimeoutMs() != null ? config.getTimeoutMs() : 15000;
        SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> res =
                apiClient.getBalanceWithPlainKey(baseUrl, plainKey, timeoutMs);

        if (res.is2xx() && res.body() != null && res.body().isSuccess()) {
            SupplierApiDtos.BalanceResponse b = res.body();
            if (!usingUnsavedKey) {
                config.setLastBalanceVnd(b.getBalanceVnd());
                config.setLastBalanceUsdt(b.getBalanceUsdt());
                config.setLastUsdtVndRate(b.getUsdtVnd());
                config.setLastRemoteUsername(b.getUsername());
                config.setLastBalanceCheckedAt(LocalDateTime.now());
                if (Boolean.TRUE.equals(config.getBuffEnabled())) {
                    BigDecimal buffUnitCost = syncService.probeBuffUnitCostVnd(config);
                    if (buffUnitCost != null && buffUnitCost.signum() > 0) {
                        config.setBuffUnitCostVnd(buffUnitCost);
                        config.setBuffCostSyncedAt(LocalDateTime.now());
                    }
                }
                supplierConfigRepository.save(config);
            }
            return SupplierAdminDtos.TestConnectionResponse.builder()
                    .success(true)
                    .message("Kết nối thành công tới tài khoản " + (b.getUsername() != null ? b.getUsername() : "nguồn"))
                    .username(b.getUsername())
                    .balanceVnd(b.getBalanceVnd())
                    .balanceUsdt(b.getBalanceUsdt())
                    .usdtVnd(b.getUsdtVnd())
                    .build();
        }

        return SupplierAdminDtos.TestConnectionResponse.builder()
                .success(false)
                .message("Kết nối thất bại: " + (res.errorMessage() != null ? res.errorMessage() : "HTTP " + res.statusCode()))
                .build();
    }

    public List<SupplierAdminDtos.RemoteProductView> getRemoteProducts() {
        SupplierConfig config = getOrCreateDefaultConfig();
        if (config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            throw new BusinessException("Vui lòng nhập và lưu API Key nguồn hàng trước khi tải danh sách sản phẩm");
        }

        SupplierApiClient.HttpCallResult<SupplierApiDtos.ProductsResponse> res = apiClient.getProducts(config);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess() || res.body().getProducts() == null) {
            throw new BusinessException("Không thể tải sản phẩm từ API nguồn: "
                    + (res.errorMessage() != null ? res.errorMessage() : "HTTP " + res.statusCode()));
        }

        Map<Long, Product> linkedByExtId = productRepository.findBySupplierId(config.getId()).stream()
                .filter(p -> p.getExternalProductId() != null)
                .collect(Collectors.toMap(Product::getExternalProductId, Function.identity(), (a, b) -> a));

        List<SupplierAdminDtos.RemoteProductView> views = new ArrayList<>();
        for (SupplierApiDtos.RemoteProduct rp : res.body().getProducts()) {
            if (rp.getId() == null) continue;
            Product linked = linkedByExtId.get(rp.getId());
            BigDecimal suggestedPrice = pricingService.calculateProductSellPrice(null, config, rp.getPriceVnd());
            views.add(SupplierAdminDtos.RemoteProductView.builder()
                    .externalProductId(rp.getId())
                    .name(rp.getName())
                    .priceVnd(rp.getPriceVnd())
                    .priceUsdt(rp.getPriceUsdt())
                    .discountThreshold(rp.getDiscountThreshold())
                    .discountPriceVnd(rp.getDiscountPriceVnd())
                    .stock(rp.getStock() != null ? rp.getStock() : 0)
                    .description(rp.getDescription())
                    .suggestedSellPriceVnd(suggestedPrice)
                    .linkedProductId(linked != null ? linked.getId() : null)
                    .linkedProductName(linked != null ? linked.getName() : null)
                    .linkedSellPriceVnd(linked != null ? linked.getPrice() : null)
                    .build());
        }
        return views;
    }

    @Transactional
    public SupplierAdminDtos.ImportRemoteProductsResponse importRemoteProducts(
            SupplierAdminDtos.ImportRemoteProductsRequest req) {
        if (req == null || req.getExternalProductIds() == null || req.getExternalProductIds().isEmpty()) {
            throw new BusinessException("Vui lòng chọn ít nhất 1 sản phẩm từ nguồn để nhập vào shop");
        }
        SupplierConfig config = getOrCreateDefaultConfig();
        if (config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            throw new BusinessException("Chưa cấu hình API Key nguồn hàng");
        }

        Category category = req.getCategoryId() != null
                ? categoryRepository.findById(req.getCategoryId())
                    .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy danh mục #" + req.getCategoryId()))
                : categoryRepository.findBySlug(Category.DEFAULT_SLUG)
                    .orElseThrow(() -> new BusinessException("Danh mục mặc định chưa được khởi tạo"));

        SupplierApiClient.HttpCallResult<SupplierApiDtos.ProductsResponse> res = apiClient.getProducts(config);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess() || res.body().getProducts() == null) {
            throw new BusinessException("Không thể tải danh sách sản phẩm nguồn: " + res.errorMessage());
        }

        Map<Long, SupplierApiDtos.RemoteProduct> remoteById = res.body().getProducts().stream()
                .filter(p -> p.getId() != null)
                .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::getId, Function.identity(), (a, b) -> a));

        int imported = 0;
        int skipped = 0;
        List<String> importedNames = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();

        String pricingMode = (req.getPricingMode() != null && !req.getPricingMode().isBlank())
                ? req.getPricingMode().trim().toUpperCase()
                : "INHERIT_SUPPLIER";

        for (Long extId : new LinkedHashSet<>(req.getExternalProductIds())) {
            SupplierApiDtos.RemoteProduct remote = remoteById.get(extId);
            if (remote == null) {
                skipped++;
                continue;
            }
            if (productRepository.findBySupplierIdAndExternalProductId(config.getId(), extId).isPresent()) {
                skipped++;
                continue;
            }

            Product product = Product.builder()
                    .category(category)
                    .name(remote.getName() != null ? remote.getName().trim() : ("Sản phẩm #" + extId))
                    .slug(generateUniqueSlug(remote.getName(), extId))
                    .description(remote.getDescription())
                    .deliveryMode("EXTERNAL_API")
                    .supplierId(config.getId())
                    .externalProductId(extId)
                    .pricingMode(pricingMode)
                    .markupValue(req.getMarkupValue())
                    .minProfit(req.getMinProfit())
                    .supplierCostPrice(remote.getPriceVnd())
                    .supplierDiscountThreshold(remote.getDiscountThreshold())
                    .supplierDiscountPrice(remote.getDiscountPriceVnd())
                    .stockCount(remote.getStock() != null ? Math.max(0, remote.getStock()) : 0)
                    .lastStockSyncedAt(now)
                    .accountFormat("Thông tin tài khoản")
                    .displayType("RAW")
                    .isActive(req.getIsActive() != null ? req.getIsActive() : true)
                    .attributes(new HashMap<>())
                    .build();

            BigDecimal sellPrice = pricingService.calculateProductSellPrice(product, config, remote.getPriceVnd());
            if (sellPrice == null || sellPrice.signum() <= 0) {
                sellPrice = new BigDecimal("1000");
            }
            product.setPrice(sellPrice);

            productRepository.save(product);
            imported++;
            importedNames.add(product.getName());
        }

        return SupplierAdminDtos.ImportRemoteProductsResponse.builder()
                .importedCount(imported)
                .skippedCount(skipped)
                .importedNames(importedNames)
                .build();
    }

    public SupplierAdminDtos.SyncNowResponse syncNow() {
        SupplierConfig config = getOrCreateDefaultConfig();
        SupplierSyncService.SyncSummary summary = syncService.syncSupplier(config.getId());
        return SupplierAdminDtos.SyncNowResponse.builder()
                .syncedProducts(summary.syncedProducts())
                .updatedPrices(summary.updatedPrices())
                .balanceVnd(summary.balanceVnd())
                .error(summary.error())
                .build();
    }

    public SupplierAdminDtos.SupplierConfigResponse refreshBuffUnitCostIfNeeded(Long supplierId, boolean force) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId).orElse(null);
        if (config != null && Boolean.TRUE.equals(config.getBuffEnabled())
                && config.getApiKeyEncrypted() != null && !config.getApiKeyEncrypted().isBlank()
                && (force || config.getBuffUnitCostVnd() == null || config.getBuffUnitCostVnd().signum() <= 0)) {
            syncService.syncBuffUnitCostOnly(config.getId());
        }
        return getDefaultConfigResponse();
    }

    private SupplierAdminDtos.SupplierConfigResponse toResponse(SupplierConfig c) {
        boolean configured = c.getApiKeyEncrypted() != null && !c.getApiKeyEncrypted().isBlank();
        String masked = null;
        if (configured) {
            try {
                masked = cryptoService.maskToken(cryptoService.decrypt(c.getApiKeyEncrypted()));
            } catch (Exception e) {
                masked = "******";
            }
        }
        long linkedCount = productRepository.findBySupplierId(c.getId()).size();

        return SupplierAdminDtos.SupplierConfigResponse.builder()
                .id(c.getId())
                .name(c.getName())
                .providerType(c.getProviderType())
                .baseUrl(c.getBaseUrl())
                .apiKeyConfigured(configured)
                .maskedApiKey(masked)
                .isActive(c.getIsActive())
                .timeoutMs(c.getTimeoutMs())
                .syncIntervalSeconds(c.getSyncIntervalSeconds())
                .restockBroadcastEnabled(c.getRestockBroadcastEnabled())
                .restockCooldownMinutes(c.getRestockCooldownMinutes())
                .restockBroadcastTemplate(c.getRestockBroadcastTemplate())
                .priceIncreaseGuard(c.getPriceIncreaseGuard())
                .defaultPricingMode(c.getDefaultPricingMode())
                .defaultMarkupValue(c.getDefaultMarkupValue())
                .defaultMinProfit(c.getDefaultMinProfit())
                .roundingStep(c.getRoundingStep())
                .lowBalanceThresholdVnd(c.getLowBalanceThresholdVnd())
                .lastBalanceVnd(c.getLastBalanceVnd())
                .lastBalanceUsdt(c.getLastBalanceUsdt())
                .lastUsdtVndRate(c.getLastUsdtVndRate())
                .lastRemoteUsername(c.getLastRemoteUsername())
                .lastBalanceCheckedAt(c.getLastBalanceCheckedAt())
                .buffEnabled(c.getBuffEnabled())
                .buffCategoryId(c.getBuffCategoryId())
                .buffPriceLabel(c.getBuffPriceLabel())
                .buffUnitCostVnd(c.getBuffUnitCostVnd())
                .buffCostSyncedAt(c.getBuffCostSyncedAt())
                .buffAutoUnitSellPriceVnd(pricingService.calculateBuffDisplayUnitPriceVnd(c))
                .buffAutoPriceLabel(pricingService.formatBuffDisplayPriceLabel(c))
                .buffPricingMode(c.getBuffPricingMode())
                .buffMarkupValue(c.getBuffMarkupValue())
                .buffMinProfit(c.getBuffMinProfit())
                .buffRoundingStep(c.getBuffRoundingStep())
                .linkedProductCount(linkedCount)
                .build();
    }

    private String generateUniqueSlug(String name, Long extId) {
        String base = name == null ? "api-prod" : Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (base.isEmpty()) base = "api-prod";
        if (base.length() > 40) base = base.substring(0, 40).replaceAll("-+$", "");
        String candidate = base + "-api-" + extId;
        int suffix = 1;
        while (productRepository.existsBySlug(candidate)) {
            candidate = base + "-api-" + extId + "-" + (++suffix);
        }
        return candidate;
    }
}
