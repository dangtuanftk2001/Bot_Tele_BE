package com.botshop.supplier.service;

import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.exception.ResourceNotFoundException;
import com.botshop.common.security.CryptoService;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.client.CanBoSoApiClient;
import com.botshop.supplier.client.LeHaiApiClient;
import com.botshop.supplier.client.QuangTrucApiClient;
import com.botshop.supplier.client.RoboticvnApiClient;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.QuangTrucApiDtos;
import com.botshop.supplier.dto.SupplierAdminDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
public class SupplierAdminService {

    public static final String PROVIDER_TUNVNMMO = "TUNVNMMO";
    public static final String PROVIDER_ROBOTICVN = RoboticvnApiClient.PROVIDER_TYPE;
    public static final String PROVIDER_QUANGTRUC = QuangTrucApiClient.PROVIDER_TYPE;
    public static final String PROVIDER_CANBOSO = CanBoSoApiClient.PROVIDER_TYPE;
    public static final String PROVIDER_LEHAIPREMIUM = LeHaiApiClient.PROVIDER_TYPE;
    private static final long ROBOTICVN_CATALOG_CACHE_TTL_MS = 180_000L; // 3 phút để tiết kiệm giới hạn 120 req/phút

    private record CachedCatalog(Instant fetchedAt, List<SupplierApiDtos.RemoteProduct> products) {}
    private final ConcurrentHashMap<Long, CachedCatalog> roboticvnCatalogCache = new ConcurrentHashMap<>();

    private final SupplierConfigRepository supplierConfigRepository;
    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final SupplierApiClient apiClient;
    private final SupplierPricingService pricingService;
    private final SupplierSyncService syncService;
    private final CryptoService cryptoService;
    private final StepUpAuthService stepUpAuthService;
    private final RoboticvnApiClient roboticvnApiClient;
    private final QuangTrucApiClient quangTrucApiClient;
    private final TransactionTemplate transactionTemplate;
    private final CanBoSoApiClient canBoSoApiClient;
    private final LeHaiApiClient leHaiApiClient;

    public SupplierAdminService(SupplierConfigRepository supplierConfigRepository,
                                ProductRepository productRepository,
                                CategoryRepository categoryRepository,
                                SupplierApiClient apiClient,
                                SupplierPricingService pricingService,
                                SupplierSyncService syncService,
                                CryptoService cryptoService,
                                StepUpAuthService stepUpAuthService) {
        this(supplierConfigRepository, productRepository, categoryRepository, apiClient,
                pricingService, syncService, cryptoService, stepUpAuthService, null, null, null, null);
    }

    public SupplierAdminService(SupplierConfigRepository supplierConfigRepository,
                                ProductRepository productRepository,
                                CategoryRepository categoryRepository,
                                SupplierApiClient apiClient,
                                SupplierPricingService pricingService,
                                SupplierSyncService syncService,
                                CryptoService cryptoService,
                                StepUpAuthService stepUpAuthService,
                                RoboticvnApiClient roboticvnApiClient) {
        this(supplierConfigRepository, productRepository, categoryRepository, apiClient,
                pricingService, syncService, cryptoService, stepUpAuthService, roboticvnApiClient, null, null, null);
    }

    public SupplierAdminService(SupplierConfigRepository supplierConfigRepository,
                                ProductRepository productRepository,
                                CategoryRepository categoryRepository,
                                SupplierApiClient apiClient,
                                SupplierPricingService pricingService,
                                SupplierSyncService syncService,
                                CryptoService cryptoService,
                                StepUpAuthService stepUpAuthService,
                                RoboticvnApiClient roboticvnApiClient,
                                QuangTrucApiClient quangTrucApiClient) {
        this(supplierConfigRepository, productRepository, categoryRepository, apiClient,
                pricingService, syncService, cryptoService, stepUpAuthService, roboticvnApiClient, quangTrucApiClient, null, null);
    }

    public SupplierAdminService(SupplierConfigRepository supplierConfigRepository,
                                ProductRepository productRepository,
                                CategoryRepository categoryRepository,
                                SupplierApiClient apiClient,
                                SupplierPricingService pricingService,
                                SupplierSyncService syncService,
                                CryptoService cryptoService,
                                StepUpAuthService stepUpAuthService,
                                RoboticvnApiClient roboticvnApiClient,
                                QuangTrucApiClient quangTrucApiClient,
                                TransactionTemplate transactionTemplate) {
        this(supplierConfigRepository, productRepository, categoryRepository, apiClient,
                pricingService, syncService, cryptoService, stepUpAuthService, roboticvnApiClient, quangTrucApiClient,
                transactionTemplate, null);
    }

    public SupplierAdminService(SupplierConfigRepository supplierConfigRepository,
                                ProductRepository productRepository,
                                CategoryRepository categoryRepository,
                                SupplierApiClient apiClient,
                                SupplierPricingService pricingService,
                                SupplierSyncService syncService,
                                CryptoService cryptoService,
                                StepUpAuthService stepUpAuthService,
                                RoboticvnApiClient roboticvnApiClient,
                                QuangTrucApiClient quangTrucApiClient,
                                TransactionTemplate transactionTemplate,
                                CanBoSoApiClient canBoSoApiClient) {
        this(supplierConfigRepository, productRepository, categoryRepository, apiClient,
                pricingService, syncService, cryptoService, stepUpAuthService, roboticvnApiClient, quangTrucApiClient,
                transactionTemplate, canBoSoApiClient, null);
    }

    @Autowired
    public SupplierAdminService(SupplierConfigRepository supplierConfigRepository,
                                ProductRepository productRepository,
                                CategoryRepository categoryRepository,
                                SupplierApiClient apiClient,
                                SupplierPricingService pricingService,
                                SupplierSyncService syncService,
                                CryptoService cryptoService,
                                StepUpAuthService stepUpAuthService,
                                @Autowired(required = false) RoboticvnApiClient roboticvnApiClient,
                                @Autowired(required = false) QuangTrucApiClient quangTrucApiClient,
                                @Autowired(required = false) TransactionTemplate transactionTemplate,
                                @Autowired(required = false) CanBoSoApiClient canBoSoApiClient,
                                @Autowired(required = false) LeHaiApiClient leHaiApiClient) {
        this.supplierConfigRepository = supplierConfigRepository;
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.apiClient = apiClient;
        this.pricingService = pricingService;
        this.syncService = syncService;
        this.cryptoService = cryptoService;
        this.stepUpAuthService = stepUpAuthService;
        this.roboticvnApiClient = roboticvnApiClient;
        this.quangTrucApiClient = quangTrucApiClient;
        this.transactionTemplate = transactionTemplate;
        this.canBoSoApiClient = canBoSoApiClient;
        this.leHaiApiClient = leHaiApiClient;
    }

    @Transactional
    public SupplierConfig getOrCreateDefaultConfig() {
        return supplierConfigRepository.findFirstByOrderByIdAsc()
                .orElseGet(() -> supplierConfigRepository.save(SupplierConfig.builder().build()));
    }

    @Transactional
    public List<SupplierAdminDtos.SupplierConfigResponse> listSuppliers() {
        List<SupplierConfig> list = supplierConfigRepository.findAllByOrderByIdAsc();
        if (list.isEmpty()) {
            list = List.of(getOrCreateDefaultConfig());
        }
        return list.stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public SupplierAdminDtos.SupplierConfigResponse getSupplierResponse(Long id) {
        SupplierConfig config = supplierConfigRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy nguồn hàng #" + id));
        return toResponse(config);
    }

    @Transactional
    public SupplierAdminDtos.SupplierConfigResponse getDefaultConfigResponse() {
        return toResponse(getOrCreateDefaultConfig());
    }

    @Transactional
    public SupplierAdminDtos.SupplierConfigResponse createSupplier(
            SupplierAdminDtos.CreateSupplierRequest req, String adminUsername) {
        String providerType = resolveProviderType(req != null ? req.getProviderType() : null,
                req != null ? req.getBaseUrl() : null);

        boolean isRoboticvn = PROVIDER_ROBOTICVN.equals(providerType);
        boolean isQuangTruc = PROVIDER_QUANGTRUC.equals(providerType);
        boolean isCanBoSo = PROVIDER_CANBOSO.equals(providerType);
        boolean isLeHai = PROVIDER_LEHAIPREMIUM.equals(providerType);
        String defaultName = isRoboticvn
                ? "Roboticvn API"
                : (isQuangTruc ? "QuangTruc ChatGPT API"
                        : (isCanBoSo ? "CanBoSo API" : (isLeHai ? "LeHaiPremium API" : "TunVnMMO API")));
        String defaultUrl = isRoboticvn
                ? RoboticvnApiClient.DEFAULT_BASE_URL
                : (isQuangTruc ? QuangTrucApiClient.DEFAULT_BASE_URL
                        : (isCanBoSo ? CanBoSoApiClient.DEFAULT_BASE_URL
                                : (isLeHai ? LeHaiApiClient.DEFAULT_BASE_URL : "https://tunvnmmo.duckdns.org")));

        String name = (req != null && req.getName() != null && !req.getName().isBlank())
                ? req.getName().trim()
                : defaultName;
        String baseUrl = (req != null && req.getBaseUrl() != null && !req.getBaseUrl().isBlank())
                ? req.getBaseUrl().trim()
                : defaultUrl;
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            throw new BusinessException("Base URL phải bắt đầu bằng http:// hoặc https://");
        }

        String encryptedKey = null;
        if (req != null && req.getApiKey() != null && !req.getApiKey().isBlank()) {
            encryptedKey = cryptoService.encrypt(req.getApiKey().trim());
        }
        boolean active = req != null && Boolean.TRUE.equals(req.getIsActive());
        if (active && encryptedKey == null) {
            throw new BusinessException("Vui lòng nhập API Key trước khi bật nguồn hàng API");
        }

        SupplierConfig config = SupplierConfig.builder()
                .name(name)
                .providerType(providerType)
                .baseUrl(baseUrl)
                .apiKeyEncrypted(encryptedKey)
                .isActive(active)
                .syncIntervalSeconds(isRoboticvn ? RoboticvnApiClient.DEFAULT_SYNC_INTERVAL_SECONDS : 60)
                .buffEnabled(false)
                .build();

        config = supplierConfigRepository.save(config);

        stepUpAuthService.audit(adminUsername, "CREATE_SUPPLIER_CONFIG", String.valueOf(config.getId()),
                "Thêm nguồn hàng API " + providerType + " (" + config.getName() + " - " + config.getBaseUrl() + ")");

        return toResponse(config);
    }

    @Transactional
    public SupplierAdminDtos.SupplierConfigResponse updateDefaultConfig(
            SupplierAdminDtos.SupplierConfigUpdateRequest req, String adminUsername) {
        SupplierConfig config = getOrCreateDefaultConfig();
        return updateSupplier(config.getId(), req, adminUsername);
    }

    @Transactional
    public SupplierAdminDtos.SupplierConfigResponse updateSupplier(
            Long supplierId, SupplierAdminDtos.SupplierConfigUpdateRequest req, String adminUsername) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy nguồn hàng #" + supplierId));

        boolean isRoboticvn = PROVIDER_ROBOTICVN.equalsIgnoreCase(config.getProviderType());
        boolean supportsBuff = PROVIDER_TUNVNMMO.equalsIgnoreCase(config.getProviderType());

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
            boolean isCanBoSo = PROVIDER_CANBOSO.equalsIgnoreCase(config.getProviderType());
            int minSync = isRoboticvn
                    ? RoboticvnApiClient.MIN_SYNC_INTERVAL_SECONDS
                    : (isCanBoSo ? CanBoSoApiClient.MIN_SYNC_INTERVAL_SECONDS : 15);
            config.setSyncIntervalSeconds(Math.max(minSync, Math.min(req.getSyncIntervalSeconds(), 3600)));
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

        if (!supportsBuff) {
            config.setBuffEnabled(false);
        } else {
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
        }

        config = supplierConfigRepository.save(config);
        roboticvnCatalogCache.remove(config.getId());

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
                "Cập nhật cấu hình nguồn hàng API (" + config.getProviderType() + " - " + config.getBaseUrl()
                        + "), active=" + config.getIsActive() + ", buffEnabled=" + config.getBuffEnabled());

        return toResponse(config);
    }

    @Transactional
    public void deleteSupplier(Long supplierId, String adminUsername) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy nguồn hàng #" + supplierId));
        long linkedCount = productRepository.countBySupplierIdAndDeliveryModeIgnoreCase(supplierId, "EXTERNAL_API");
        if (linkedCount > 0) {
            throw new BusinessException("Không thể xóa nguồn hàng \"" + config.getName()
                    + "\" vì đang có " + linkedCount + " sản phẩm liên kết. Vui lòng tắt hoạt động hoặc gỡ liên kết trước!");
        }
        roboticvnCatalogCache.remove(supplierId);
        supplierConfigRepository.delete(config);
        stepUpAuthService.audit(adminUsername, "DELETE_SUPPLIER_CONFIG", String.valueOf(supplierId),
                "Xóa nguồn hàng API " + config.getName() + " (" + config.getProviderType() + ")");
    }

    public SupplierAdminDtos.TestConnectionResponse testConnection(SupplierAdminDtos.TestConnectionRequest req) {
        return testConnection(getOrCreateDefaultConfig().getId(), req);
    }

    public SupplierAdminDtos.TestConnectionResponse testConnection(Long supplierId, SupplierAdminDtos.TestConnectionRequest req) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy nguồn hàng #" + supplierId));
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

        String effectiveProvider = (req != null && req.getProviderType() != null && !req.getProviderType().isBlank())
                ? req.getProviderType().trim().toUpperCase(Locale.ROOT)
                : config.getProviderType();
        int timeoutMs = config.getTimeoutMs() != null ? config.getTimeoutMs() : 15000;

        SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> res;
        if (PROVIDER_ROBOTICVN.equalsIgnoreCase(effectiveProvider)) {
            if (roboticvnApiClient == null) {
                return SupplierAdminDtos.TestConnectionResponse.builder()
                        .success(false)
                        .message("RoboticvnApiClient chưa được cấu hình")
                        .build();
            }
            res = roboticvnApiClient.getBalanceWithPlainKey(baseUrl, plainKey, timeoutMs);
        } else if (PROVIDER_QUANGTRUC.equalsIgnoreCase(effectiveProvider)) {
            if (quangTrucApiClient == null) {
                return SupplierAdminDtos.TestConnectionResponse.builder()
                        .success(false)
                        .message("QuangTrucApiClient chưa được cấu hình")
                        .build();
            }
            res = quangTrucApiClient.getBalanceWithPlainKey(baseUrl, plainKey, timeoutMs);
        } else if (PROVIDER_CANBOSO.equalsIgnoreCase(effectiveProvider)) {
            if (canBoSoApiClient == null) {
                return SupplierAdminDtos.TestConnectionResponse.builder()
                        .success(false)
                        .message("CanBoSoApiClient chưa được cấu hình")
                        .build();
            }
            res = canBoSoApiClient.getBalanceWithPlainKey(baseUrl, plainKey, timeoutMs);
        } else if (PROVIDER_LEHAIPREMIUM.equalsIgnoreCase(effectiveProvider)) {
            if (leHaiApiClient == null) {
                return SupplierAdminDtos.TestConnectionResponse.builder()
                        .success(false)
                        .message("LeHaiApiClient chưa được cấu hình")
                        .build();
            }
            res = leHaiApiClient.getBalanceWithPlainKey(baseUrl, plainKey, timeoutMs);
        } else {
            res = apiClient.getBalanceWithPlainKey(baseUrl, plainKey, timeoutMs);
        }

        if (res.is2xx() && res.body() != null && res.body().isSuccess()) {
            SupplierApiDtos.BalanceResponse b = res.body();
            if (!usingUnsavedKey) {
                config.setLastBalanceVnd(b.getBalanceVnd());
                config.setLastBalanceUsdt(b.getBalanceUsdt());
                config.setLastUsdtVndRate(b.getUsdtVnd());
                config.setLastRemoteUsername(b.getUsername());
                config.setLastBalanceCheckedAt(LocalDateTime.now());
                if (PROVIDER_TUNVNMMO.equalsIgnoreCase(effectiveProvider) && Boolean.TRUE.equals(config.getBuffEnabled())) {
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
        return getRemoteProducts(false);
    }

    public List<SupplierAdminDtos.RemoteProductView> getRemoteProducts(boolean refresh) {
        return getRemoteProducts(getOrCreateDefaultConfig().getId(), refresh);
    }

    public List<SupplierAdminDtos.RemoteProductView> getRemoteProducts(Long supplierId) {
        return getRemoteProducts(supplierId, false);
    }

    public List<SupplierAdminDtos.RemoteProductView> getRemoteProducts(Long supplierId, boolean refresh) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy nguồn hàng #" + supplierId));
        if (config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            throw new BusinessException("Vui lòng nhập và lưu API Key nguồn hàng trước khi tải danh sách sản phẩm");
        }

        if (PROVIDER_ROBOTICVN.equalsIgnoreCase(config.getProviderType())) {
            return getRoboticvnRemoteProducts(config, refresh);
        }
        if (PROVIDER_QUANGTRUC.equalsIgnoreCase(config.getProviderType())) {
            return getQuangTrucRemoteProducts(config);
        }
        if (PROVIDER_CANBOSO.equalsIgnoreCase(config.getProviderType())) {
            return getCanBoSoRemoteProducts(config);
        }
        if (PROVIDER_LEHAIPREMIUM.equalsIgnoreCase(config.getProviderType())) {
            return getLeHaiRemoteProducts(config);
        }

        SupplierApiClient.HttpCallResult<SupplierApiDtos.ProductsResponse> res = apiClient.getProducts(config);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess() || res.body().getProducts() == null) {
            throw new BusinessException("Không thể tải sản phẩm từ API nguồn: "
                    + (res.errorMessage() != null ? res.errorMessage() : "HTTP " + res.statusCode()));
        }

        Map<Long, List<Product>> linkedByExtId = productRepository.findBySupplierId(config.getId()).stream()
                .filter(p -> "EXTERNAL_API".equalsIgnoreCase(p.getDeliveryMode()) && p.getExternalProductId() != null)
                .collect(Collectors.groupingBy(Product::getExternalProductId));

        List<SupplierAdminDtos.RemoteProductView> views = new ArrayList<>();
        for (SupplierApiDtos.RemoteProduct rp : res.body().getProducts()) {
            if (rp.getId() == null) continue;
            List<Product> linkedList = linkedByExtId.getOrDefault(rp.getId(), List.of());
            Product linked = linkedList.isEmpty() ? null : linkedList.get(0);
            BigDecimal suggestedPrice = pricingService.calculateProductSellPrice(null, config, rp.getPriceVnd());
            views.add(SupplierAdminDtos.RemoteProductView.builder()
                    .itemKey(String.valueOf(rp.getId()))
                    .externalProductId(rp.getId())
                    .externalProductKey(String.valueOf(rp.getId()))
                    .name(rp.getName())
                    .priceVnd(rp.getPriceVnd())
                    .priceUsdt(rp.getPriceUsdt())
                    .discountThreshold(rp.getDiscountThreshold())
                    .discountPriceVnd(rp.getDiscountPriceVnd())
                    .stock(rp.getStock() != null ? rp.getStock() : 0)
                    .description(rp.getDescription())
                    .manualUpgrade(false)
                    .suggestedSellPriceVnd(suggestedPrice)
                    .linkedProductId(linked != null ? linked.getId() : null)
                    .linkedProductName(linked != null ? linked.getName() : null)
                    .linkedSellPriceVnd(linked != null ? linked.getPrice() : null)
                    .linkedProductCount(linkedList.size())
                    .build());
        }
        return views;
    }

    private List<SupplierApiDtos.RemoteProduct> loadRoboticvnCatalogCached(SupplierConfig config, boolean forceRefresh) {
        if (roboticvnApiClient == null) {
            throw new BusinessException("RoboticvnApiClient chưa được khởi tạo");
        }
        if (!forceRefresh && config.getId() != null) {
            CachedCatalog cached = roboticvnCatalogCache.get(config.getId());
            if (cached != null
                    && Instant.now().toEpochMilli() - cached.fetchedAt().toEpochMilli() < ROBOTICVN_CATALOG_CACHE_TTL_MS) {
                return cached.products();
            }
        }
        SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> res =
                roboticvnApiClient.getAllProductsFlattened(config);
        if (!res.is2xx() || res.body() == null) {
            throw new BusinessException("Không thể tải sản phẩm từ Roboticvn: "
                    + (res.errorMessage() != null ? res.errorMessage() : "HTTP " + res.statusCode()));
        }
        if (config.getId() != null) {
            roboticvnCatalogCache.put(config.getId(), new CachedCatalog(Instant.now(), res.body()));
        }
        return res.body();
    }

    private List<SupplierAdminDtos.RemoteProductView> getRoboticvnRemoteProducts(SupplierConfig config, boolean refresh) {
        List<SupplierApiDtos.RemoteProduct> remoteList = loadRoboticvnCatalogCached(config, refresh);

        Map<String, List<Product>> linkedByVariant = productRepository.findBySupplierId(config.getId()).stream()
                .filter(p -> "EXTERNAL_API".equalsIgnoreCase(p.getDeliveryMode())
                        && p.getExternalVariantKey() != null && !p.getExternalVariantKey().isBlank())
                .collect(Collectors.groupingBy(Product::getExternalVariantKey));

        List<SupplierAdminDtos.RemoteProductView> views = new ArrayList<>();
        for (SupplierApiDtos.RemoteProduct rp : remoteList) {
            String variantKey = rp.getExternalVariantKey();
            if (variantKey == null || variantKey.isBlank()) continue;
            List<Product> linkedList = linkedByVariant.getOrDefault(variantKey, List.of());
            Product linked = linkedList.isEmpty() ? null : linkedList.get(0);
            BigDecimal suggestedPrice = rp.getPriceVnd() != null && rp.getPriceVnd().signum() > 0
                    ? pricingService.calculateProductSellPrice(null, config, rp.getPriceVnd())
                    : null;
            views.add(SupplierAdminDtos.RemoteProductView.builder()
                    .itemKey(variantKey)
                    .externalProductKey(rp.getExternalProductKey())
                    .externalVariantKey(variantKey)
                    .name(rp.getName())
                    .priceVnd(rp.getPriceVnd())
                    .priceUsdt(rp.getPriceUsdt())
                    .stock(rp.getStock() != null ? rp.getStock() : 0)
                    .description(rp.getDescription())
                    .thumbnail(rp.getThumbnail())
                    .deliveryInstructions(rp.getDeliveryInstructions())
                    .resellerNotes(rp.getResellerNotes())
                    .manualUpgrade(rp.isManualUpgrade())
                    .suggestedSellPriceVnd(suggestedPrice)
                    .linkedProductId(linked != null ? linked.getId() : null)
                    .linkedProductName(linked != null ? linked.getName() : null)
                    .linkedSellPriceVnd(linked != null ? linked.getPrice() : null)
                    .linkedProductCount(linkedList.size())
                    .build());
        }
        return views;
    }

    private List<SupplierAdminDtos.RemoteProductView> getQuangTrucRemoteProducts(SupplierConfig config) {
        if (quangTrucApiClient == null) {
            throw new BusinessException("QuangTrucApiClient chưa được khởi tạo");
        }
        SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> res =
                quangTrucApiClient.getProductsNormalized(config);
        if (!res.is2xx() || res.body() == null) {
            throw new BusinessException("Không thể tải sản phẩm từ QuangTruc: "
                    + (res.errorMessage() != null ? res.errorMessage() : "HTTP " + res.statusCode()));
        }

        Map<String, List<Product>> linkedByKey = productRepository.findBySupplierId(config.getId()).stream()
                .filter(p -> "EXTERNAL_API".equalsIgnoreCase(p.getDeliveryMode()) && p.resolveExternalProductKey() != null)
                .collect(Collectors.groupingBy(Product::resolveExternalProductKey));

        List<SupplierAdminDtos.RemoteProductView> views = new ArrayList<>();
        for (SupplierApiDtos.RemoteProduct rp : res.body()) {
            String key = rp.getExternalProductKey();
            if (key == null || key.isBlank()) continue;
            List<Product> linkedList = linkedByKey.getOrDefault(key, List.of());
            Product linked = linkedList.isEmpty() ? null : linkedList.get(0);
            BigDecimal suggestedPrice = rp.getPriceVnd() != null && rp.getPriceVnd().signum() > 0
                    ? pricingService.calculateProductSellPrice(null, config, rp.getPriceVnd())
                    : null;
            views.add(SupplierAdminDtos.RemoteProductView.builder()
                    .itemKey(key)
                    .externalProductKey(key)
                    .name(rp.getName())
                    .priceVnd(rp.getPriceVnd())
                    .priceUsdt(rp.getPriceUsdt())
                    .stock(rp.getStock() != null ? rp.getStock() : 0)
                    .description(rp.getDescription())
                    .deliveryInstructions(rp.getDeliveryInstructions())
                    .manualUpgrade(false)
                    .suggestedSellPriceVnd(suggestedPrice)
                    .linkedProductId(linked != null ? linked.getId() : null)
                    .linkedProductName(linked != null ? linked.getName() : null)
                    .linkedSellPriceVnd(linked != null ? linked.getPrice() : null)
                    .linkedProductCount(linkedList.size())
                    .build());
        }
        return views;
    }

    private List<SupplierAdminDtos.RemoteProductView> getCanBoSoRemoteProducts(SupplierConfig config) {
        if (canBoSoApiClient == null) {
            throw new BusinessException("CanBoSoApiClient chưa được khởi tạo");
        }
        SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> res =
                canBoSoApiClient.getProductsNormalized(config);
        if (!res.is2xx() || res.body() == null) {
            throw new BusinessException("Không thể tải sản phẩm từ CanBoSo: "
                    + (res.errorMessage() != null ? res.errorMessage() : "HTTP " + res.statusCode()));
        }
        return toKeyedRemoteProductViews(config, res.body());
    }

    private List<SupplierAdminDtos.RemoteProductView> getLeHaiRemoteProducts(SupplierConfig config) {
        if (leHaiApiClient == null) {
            throw new BusinessException("LeHaiApiClient chưa được khởi tạo");
        }
        SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> res =
                leHaiApiClient.getProductsNormalized(config);
        if (!res.is2xx() || res.body() == null) {
            throw new BusinessException("Không thể tải sản phẩm từ LeHaiPremium: "
                    + (res.errorMessage() != null ? res.errorMessage() : "HTTP " + res.statusCode()));
        }
        return toKeyedRemoteProductViews(config, res.body());
    }

    private List<SupplierAdminDtos.RemoteProductView> toKeyedRemoteProductViews(
            SupplierConfig config, List<SupplierApiDtos.RemoteProduct> remoteProducts) {
        Map<String, List<Product>> linkedByKey = productRepository.findBySupplierId(config.getId()).stream()
                .filter(p -> "EXTERNAL_API".equalsIgnoreCase(p.getDeliveryMode()) && p.resolveExternalProductKey() != null)
                .collect(Collectors.groupingBy(Product::resolveExternalProductKey));

        List<SupplierAdminDtos.RemoteProductView> views = new ArrayList<>();
        for (SupplierApiDtos.RemoteProduct rp : remoteProducts) {
            String key = rp.getExternalProductKey();
            if (key == null || key.isBlank()) continue;
            List<Product> linkedList = linkedByKey.getOrDefault(key, List.of());
            Product linked = linkedList.isEmpty() ? null : linkedList.get(0);
            BigDecimal suggestedPrice = rp.getPriceVnd() != null && rp.getPriceVnd().signum() > 0
                    ? pricingService.calculateProductSellPrice(null, config, rp.getPriceVnd())
                    : null;
            views.add(SupplierAdminDtos.RemoteProductView.builder()
                    .itemKey(key)
                    .externalProductKey(key)
                    .name(rp.getName())
                    .priceVnd(rp.getPriceVnd())
                    .priceUsdt(rp.getPriceUsdt())
                    .discountThreshold(rp.getDiscountThreshold())
                    .discountPriceVnd(rp.getDiscountPriceVnd())
                    .stock(rp.getStock() != null ? rp.getStock() : 0)
                    .description(rp.getDescription())
                    .thumbnail(rp.getThumbnail())
                    .resellerNotes(rp.getResellerNotes())
                    .manualUpgrade(rp.isManualUpgrade())
                    .purchaseType(rp.getPurchaseType())
                    .requiresCustomerEmail(rp.isRequiresCustomerEmail())
                    .requiresCustomerEmails(rp.isRequiresCustomerEmails())
                    .suggestedSellPriceVnd(suggestedPrice)
                    .linkedProductId(linked != null ? linked.getId() : null)
                    .linkedProductName(linked != null ? linked.getName() : null)
                    .linkedSellPriceVnd(linked != null ? linked.getPrice() : null)
                    .linkedProductCount(linkedList.size())
                    .build());
        }
        return views;
    }

    public QuangTrucApiDtos.CustomersResponse getQuangTrucCustomers(Long supplierId, String status, int page, int limit) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy nguồn hàng #" + supplierId));
        if (!PROVIDER_QUANGTRUC.equalsIgnoreCase(config.getProviderType())) {
            throw new BusinessException("Nguồn hàng này không hỗ trợ danh sách tài khoản gia hạn");
        }
        if (config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            throw new BusinessException("Vui lòng nhập và lưu API Key nguồn hàng trước");
        }
        if (quangTrucApiClient == null) {
            throw new BusinessException("QuangTrucApiClient chưa được khởi tạo");
        }
        SupplierApiClient.HttpCallResult<QuangTrucApiDtos.CustomersResponse> res =
                quangTrucApiClient.getCustomers(config, status, page, limit);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess()) {
            throw new BusinessException("Không thể tải danh sách tài khoản QuangTruc: "
                    + (res.errorMessage() != null ? res.errorMessage() : "HTTP " + res.statusCode()));
        }
        return res.body();
    }

    public SupplierAdminDtos.ImportRemoteProductsResponse importRemoteProducts(
            SupplierAdminDtos.ImportRemoteProductsRequest req) {
        return importRemoteProducts(getOrCreateDefaultConfig().getId(), req);
    }

    /**
     * Nhập sản phẩm từ API nguồn vào Shop.
     * Cố tình KHÔNG giữ @Transactional quanh lời gọi HTTP tới nguồn để tránh khóa connection pool TiDB;
     * chỉ mở transaction ngắn gọn ở bước ghi DB.
     */
    public SupplierAdminDtos.ImportRemoteProductsResponse importRemoteProducts(
            Long supplierId, SupplierAdminDtos.ImportRemoteProductsRequest req) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy nguồn hàng #" + supplierId));
        if (config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            throw new BusinessException("Chưa cấu hình API Key nguồn hàng");
        }

        List<String> requestedKeys = collectRequestedKeys(req);
        if (requestedKeys.isEmpty()) {
            throw new BusinessException("Vui lòng chọn ít nhất 1 sản phẩm từ nguồn để nhập vào shop");
        }

        if (PROVIDER_ROBOTICVN.equalsIgnoreCase(config.getProviderType())) {
            List<SupplierApiDtos.RemoteProduct> catalog = loadRoboticvnCatalogCached(config, false);
            return executeInTransaction(() -> persistImportedRoboticvnProducts(config, req, requestedKeys, catalog));
        }
        if (PROVIDER_QUANGTRUC.equalsIgnoreCase(config.getProviderType())) {
            if (quangTrucApiClient == null) {
                throw new BusinessException("QuangTrucApiClient chưa được khởi tạo");
            }
            SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> res =
                    quangTrucApiClient.getProductsNormalized(config);
            if (!res.is2xx() || res.body() == null) {
                throw new BusinessException("Không thể tải danh sách sản phẩm QuangTruc: " + res.errorMessage());
            }
            List<SupplierApiDtos.RemoteProduct> qtProducts = res.body();
            return executeInTransaction(() -> persistImportedQuangTrucProducts(config, req, requestedKeys, qtProducts));
        }
        if (PROVIDER_CANBOSO.equalsIgnoreCase(config.getProviderType())) {
            if (canBoSoApiClient == null) {
                throw new BusinessException("CanBoSoApiClient chưa được khởi tạo");
            }
            SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> res =
                    canBoSoApiClient.getProductsNormalized(config);
            if (!res.is2xx() || res.body() == null) {
                throw new BusinessException("Không thể tải danh sách sản phẩm CanBoSo: " + res.errorMessage());
            }
            List<SupplierApiDtos.RemoteProduct> cbProducts = res.body();
            return executeInTransaction(() -> persistImportedCanBoSoProducts(config, req, requestedKeys, cbProducts));
        }
        if (PROVIDER_LEHAIPREMIUM.equalsIgnoreCase(config.getProviderType())) {
            if (leHaiApiClient == null) {
                throw new BusinessException("LeHaiApiClient chưa được khởi tạo");
            }
            SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> res =
                    leHaiApiClient.getProductsNormalized(config);
            if (!res.is2xx() || res.body() == null) {
                throw new BusinessException("Không thể tải danh sách sản phẩm LeHaiPremium: " + res.errorMessage());
            }
            List<SupplierApiDtos.RemoteProduct> lhProducts = res.body();
            return executeInTransaction(() -> persistImportedLeHaiProducts(config, req, requestedKeys, lhProducts));
        }

        SupplierApiClient.HttpCallResult<SupplierApiDtos.ProductsResponse> res = apiClient.getProducts(config);
        if (!res.is2xx() || res.body() == null || !res.body().isSuccess() || res.body().getProducts() == null) {
            throw new BusinessException("Không thể tải danh sách sản phẩm nguồn: " + res.errorMessage());
        }
        List<SupplierApiDtos.RemoteProduct> tunProducts = res.body().getProducts();
        return executeInTransaction(() -> persistImportedTunVnMmoProducts(config, req, requestedKeys, tunProducts));
    }

    private <T> T executeInTransaction(java.util.function.Supplier<T> action) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(status -> action.get());
        }
        return action.get();
    }

    private Category resolveTargetCategory(Long categoryId) {
        return categoryId != null
                ? categoryRepository.findById(categoryId)
                    .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy danh mục #" + categoryId))
                : categoryRepository.findBySlug(Category.DEFAULT_SLUG)
                    .orElseThrow(() -> new BusinessException("Danh mục mặc định chưa được khởi tạo"));
    }

    private SupplierAdminDtos.ImportRemoteProductsResponse persistImportedRoboticvnProducts(
            SupplierConfig config,
            SupplierAdminDtos.ImportRemoteProductsRequest req,
            List<String> requestedVariantKeys,
            List<SupplierApiDtos.RemoteProduct> catalog) {
        Category category = resolveTargetCategory(req.getCategoryId());
        Map<String, SupplierApiDtos.RemoteProduct> remoteByVariant = catalog.stream()
                .filter(p -> p.getExternalVariantKey() != null && !p.getExternalVariantKey().isBlank())
                .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::getExternalVariantKey, Function.identity(), (a, b) -> a));

        int imported = 0;
        int skipped = 0;
        List<String> importedNames = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        String pricingMode = (req.getPricingMode() != null && !req.getPricingMode().isBlank())
                ? req.getPricingMode().trim().toUpperCase(Locale.ROOT)
                : "INHERIT_SUPPLIER";

        boolean allowDuplicate = Boolean.TRUE.equals(req.getAllowDuplicate());
        for (String variantKey : requestedVariantKeys) {
            SupplierApiDtos.RemoteProduct remote = remoteByVariant.get(variantKey);
            if (remote == null || remote.isManualUpgrade()) {
                skipped++;
                continue;
            }
            long existingCount = productRepository.countBySupplierIdAndExternalVariantKey(config.getId(), variantKey);
            if (!allowDuplicate && existingCount > 0) {
                skipped++;
                continue;
            }

            Map<String, String> attributes = new HashMap<>();
            if (remote.getDeliveryInstructions() != null && !remote.getDeliveryInstructions().isBlank()) {
                attributes.put("Hướng dẫn sử dụng", remote.getDeliveryInstructions().trim());
            }

            String safeImageUrl = (remote.getThumbnail() != null
                    && (remote.getThumbnail().startsWith("http://") || remote.getThumbnail().startsWith("https://")))
                    ? remote.getThumbnail().trim()
                    : null;

            String baseName = remote.getName() != null ? remote.getName().trim() : ("Roboticvn " + variantKey);
            String finalName = existingCount > 0 ? baseName + " (Gói " + (existingCount + 1) + ")" : baseName;

            Product product = Product.builder()
                    .category(category)
                    .name(finalName)
                    .slug(generateUniqueSlug(finalName, variantKey))
                    .description(remote.getDescription())
                    .imageUrl(safeImageUrl)
                    .deliveryMode("EXTERNAL_API")
                    .supplierId(config.getId())
                    .externalProductKey(remote.getExternalProductKey())
                    .externalVariantKey(variantKey)
                    .pricingMode(pricingMode)
                    .markupValue(req.getMarkupValue())
                    .minProfit(req.getMinProfit())
                    .supplierCostPrice(remote.getPriceVnd())
                    .stockCount(remote.getStock() != null ? Math.max(0, remote.getStock()) : 0)
                    .lastStockSyncedAt(now)
                    .accountFormat("Thông tin tài khoản")
                    .displayType("RAW")
                    .isActive(req.getIsActive() != null ? req.getIsActive() : true)
                    .attributes(attributes)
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

    private SupplierAdminDtos.ImportRemoteProductsResponse persistImportedQuangTrucProducts(
            SupplierConfig config,
            SupplierAdminDtos.ImportRemoteProductsRequest req,
            List<String> requestedKeys,
            List<SupplierApiDtos.RemoteProduct> remoteProducts) {
        Category category = resolveTargetCategory(req.getCategoryId());
        Map<String, SupplierApiDtos.RemoteProduct> remoteByKey = remoteProducts.stream()
                .filter(p -> p.getExternalProductKey() != null && !p.getExternalProductKey().isBlank())
                .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::getExternalProductKey, Function.identity(), (a, b) -> a));

        int imported = 0;
        int skipped = 0;
        List<String> importedNames = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        String pricingMode = (req.getPricingMode() != null && !req.getPricingMode().isBlank())
                ? req.getPricingMode().trim().toUpperCase(Locale.ROOT)
                : "INHERIT_SUPPLIER";

        boolean allowDuplicate = Boolean.TRUE.equals(req.getAllowDuplicate());
        for (String serviceKey : requestedKeys) {
            SupplierApiDtos.RemoteProduct remote = remoteByKey.get(serviceKey);
            if (remote == null) {
                skipped++;
                continue;
            }
            long existingCount = productRepository.countBySupplierIdAndExternalProductKey(config.getId(), serviceKey);
            if (!allowDuplicate && existingCount > 0) {
                skipped++;
                continue;
            }

            Map<String, String> attributes = new HashMap<>();
            if (remote.getDeliveryInstructions() != null && !remote.getDeliveryInstructions().isBlank()) {
                attributes.put("Hướng dẫn sử dụng", remote.getDeliveryInstructions().trim());
            }

            String baseName = remote.getName() != null ? remote.getName().trim() : serviceKey;
            String finalName = existingCount > 0 ? baseName + " (Gói " + (existingCount + 1) + ")" : baseName;

            Product product = Product.builder()
                    .category(category)
                    .name(finalName)
                    .slug(generateUniqueSlug(finalName, serviceKey))
                    .description(remote.getDescription())
                    .deliveryMode("EXTERNAL_API")
                    .supplierId(config.getId())
                    .externalProductKey(serviceKey)
                    .pricingMode(pricingMode)
                    .markupValue(req.getMarkupValue())
                    .minProfit(req.getMinProfit())
                    .supplierCostPrice(remote.getPriceVnd())
                    .stockCount(remote.getStock() != null ? Math.max(0, remote.getStock()) : 0)
                    .lastStockSyncedAt(now)
                    .accountFormat("Email mời")
                    .displayType("RAW")
                    .isActive(req.getIsActive() != null ? req.getIsActive() : true)
                    .attributes(attributes)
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

    private SupplierAdminDtos.ImportRemoteProductsResponse persistImportedCanBoSoProducts(
            SupplierConfig config,
            SupplierAdminDtos.ImportRemoteProductsRequest req,
            List<String> requestedKeys,
            List<SupplierApiDtos.RemoteProduct> remoteProducts) {
        return persistImportedKeyedProducts(config, req, requestedKeys, remoteProducts, "CanBoSo ", false);
    }

    private SupplierAdminDtos.ImportRemoteProductsResponse persistImportedLeHaiProducts(
            SupplierConfig config,
            SupplierAdminDtos.ImportRemoteProductsRequest req,
            List<String> requestedKeys,
            List<SupplierApiDtos.RemoteProduct> remoteProducts) {
        return persistImportedKeyedProducts(config, req, requestedKeys, remoteProducts, "LeHai ", true);
    }

    private SupplierAdminDtos.ImportRemoteProductsResponse persistImportedKeyedProducts(
            SupplierConfig config,
            SupplierAdminDtos.ImportRemoteProductsRequest req,
            List<String> requestedKeys,
            List<SupplierApiDtos.RemoteProduct> remoteProducts,
            String fallbackPrefix,
            boolean saveLeHaiMetadata) {
        Category category = resolveTargetCategory(req.getCategoryId());
        Map<String, SupplierApiDtos.RemoteProduct> remoteByKey = remoteProducts.stream()
                .filter(p -> p.getExternalProductKey() != null && !p.getExternalProductKey().isBlank())
                .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::getExternalProductKey, Function.identity(), (a, b) -> a));

        int imported = 0;
        int skipped = 0;
        List<String> importedNames = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        String pricingMode = (req.getPricingMode() != null && !req.getPricingMode().isBlank())
                ? req.getPricingMode().trim().toUpperCase(Locale.ROOT)
                : "INHERIT_SUPPLIER";

        boolean allowDuplicate = Boolean.TRUE.equals(req.getAllowDuplicate());
        for (String productKey : requestedKeys) {
            SupplierApiDtos.RemoteProduct remote = remoteByKey.get(productKey);
            if (remote == null || remote.isManualUpgrade()) {
                skipped++;
                continue;
            }
            long existingCount = productRepository.countBySupplierIdAndExternalProductKey(config.getId(), productKey);
            if (!allowDuplicate && existingCount > 0) {
                skipped++;
                continue;
            }

            String safeImageUrl = (remote.getThumbnail() != null
                    && (remote.getThumbnail().startsWith("http://") || remote.getThumbnail().startsWith("https://")))
                    ? remote.getThumbnail().trim()
                    : null;

            String baseName = remote.getName() != null ? remote.getName().trim() : (fallbackPrefix + productKey);
            String finalName = existingCount > 0 ? baseName + " (Gói " + (existingCount + 1) + ")" : baseName;

            Map<String, String> attrs = new HashMap<>();
            String accountFormat = "Thông tin tài khoản";
            if (saveLeHaiMetadata) {
                String pType = remote.getPurchaseType() != null && !remote.getPurchaseType().isBlank()
                        ? remote.getPurchaseType().trim().toLowerCase(Locale.ROOT)
                        : "instant";
                attrs.put(LeHaiApiClient.ATTR_PURCHASE_TYPE, pType);
                attrs.put(LeHaiApiClient.ATTR_REQUIRES_CUSTOMER_EMAIL,
                        String.valueOf(remote.isRequiresCustomerEmail() || remote.isRequiresCustomerEmails()));
                if ("chatgpt_business".equalsIgnoreCase(pType) || remote.isRequiresCustomerEmails()) {
                    accountFormat = "Email mời ChatGPT Business";
                }
            }

            Product product = Product.builder()
                    .category(category)
                    .name(finalName)
                    .slug(generateUniqueSlug(finalName, productKey))
                    .description(remote.getDescription())
                    .imageUrl(safeImageUrl)
                    .deliveryMode("EXTERNAL_API")
                    .supplierId(config.getId())
                    .externalProductKey(productKey)
                    .pricingMode(pricingMode)
                    .markupValue(req.getMarkupValue())
                    .minProfit(req.getMinProfit())
                    .supplierCostPrice(remote.getPriceVnd())
                    .supplierDiscountThreshold(remote.getDiscountThreshold())
                    .supplierDiscountPrice(remote.getDiscountPriceVnd())
                    .stockCount(remote.getStock() != null ? Math.max(0, remote.getStock()) : 0)
                    .lastStockSyncedAt(now)
                    .accountFormat(accountFormat)
                    .displayType("RAW")
                    .isActive(req.getIsActive() != null ? req.getIsActive() : true)
                    .attributes(attrs)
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

    private SupplierAdminDtos.ImportRemoteProductsResponse persistImportedTunVnMmoProducts(
            SupplierConfig config,
            SupplierAdminDtos.ImportRemoteProductsRequest req,
            List<String> requestedKeys,
            List<SupplierApiDtos.RemoteProduct> remoteProducts) {
        Category category = resolveTargetCategory(req.getCategoryId());
        Map<Long, SupplierApiDtos.RemoteProduct> remoteById = remoteProducts.stream()
                .filter(p -> p.getId() != null)
                .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::getId, Function.identity(), (a, b) -> a));

        int imported = 0;
        int skipped = 0;
        List<String> importedNames = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();

        String pricingMode = (req.getPricingMode() != null && !req.getPricingMode().isBlank())
                ? req.getPricingMode().trim().toUpperCase(Locale.ROOT)
                : "INHERIT_SUPPLIER";

        boolean allowDuplicate = Boolean.TRUE.equals(req.getAllowDuplicate());
        for (String key : requestedKeys) {
            Long extId;
            try {
                extId = Long.parseLong(key);
            } catch (NumberFormatException ex) {
                skipped++;
                continue;
            }
            SupplierApiDtos.RemoteProduct remote = remoteById.get(extId);
            if (remote == null) {
                skipped++;
                continue;
            }
            long existingCount = productRepository.countBySupplierIdAndExternalProductId(config.getId(), extId);
            if (!allowDuplicate && existingCount > 0) {
                skipped++;
                continue;
            }

            String baseName = remote.getName() != null ? remote.getName().trim() : ("Sản phẩm #" + extId);
            String finalName = existingCount > 0 ? baseName + " (Gói " + (existingCount + 1) + ")" : baseName;

            Product product = Product.builder()
                    .category(category)
                    .name(finalName)
                    .slug(generateUniqueSlug(finalName, String.valueOf(extId)))
                    .description(remote.getDescription())
                    .deliveryMode("EXTERNAL_API")
                    .supplierId(config.getId())
                    .externalProductId(extId)
                    .externalProductKey(String.valueOf(extId))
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
        return syncNow(getOrCreateDefaultConfig().getId());
    }

    public SupplierAdminDtos.SyncNowResponse syncNow(Long supplierId) {
        if (!supplierConfigRepository.existsById(supplierId)) {
            throw new ResourceNotFoundException("Không tìm thấy nguồn hàng #" + supplierId);
        }
        SupplierSyncService.SyncSummary summary = syncService.syncSupplier(supplierId);
        return SupplierAdminDtos.SyncNowResponse.builder()
                .syncedProducts(summary.syncedProducts())
                .updatedPrices(summary.updatedPrices())
                .balanceVnd(summary.balanceVnd())
                .error(summary.error())
                .build();
    }

    public SupplierAdminDtos.SupplierConfigResponse refreshBuffUnitCostIfNeeded(Long supplierId, boolean force) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId).orElse(null);
        if (config != null
                && !PROVIDER_ROBOTICVN.equalsIgnoreCase(config.getProviderType())
                && Boolean.TRUE.equals(config.getBuffEnabled())
                && config.getApiKeyEncrypted() != null && !config.getApiKeyEncrypted().isBlank()
                && (force || config.getBuffUnitCostVnd() == null || config.getBuffUnitCostVnd().signum() <= 0)) {
            syncService.syncBuffUnitCostOnly(config.getId());
        }
        return config != null ? getSupplierResponse(supplierId) : getDefaultConfigResponse();
    }

    private static List<String> collectRequestedKeys(SupplierAdminDtos.ImportRemoteProductsRequest req) {
        if (req == null) return List.of();
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        if (req.getExternalKeys() != null) {
            for (String k : req.getExternalKeys()) {
                if (k != null && !k.isBlank()) keys.add(k.trim());
            }
        }
        if (req.getExternalProductIds() != null) {
            for (Long id : req.getExternalProductIds()) {
                if (id != null) keys.add(String.valueOf(id));
            }
        }
        return new ArrayList<>(keys);
    }

    private static String resolveProviderType(String rawType, String rawBaseUrl) {
        if (rawType != null && !rawType.isBlank()) {
            String upper = rawType.trim().toUpperCase(Locale.ROOT);
            if (PROVIDER_ROBOTICVN.equals(upper) || PROVIDER_TUNVNMMO.equals(upper)
                    || PROVIDER_QUANGTRUC.equals(upper) || PROVIDER_CANBOSO.equals(upper)
                    || PROVIDER_LEHAIPREMIUM.equals(upper)) {
                return upper;
            }
            throw new BusinessException("Loại nguồn API không được hỗ trợ: " + rawType + " (chỉ hỗ trợ TUNVNMMO, ROBOTICVN, QUANGTRUC, CANBOSO, LEHAIPREMIUM)");
        }
        if (rawBaseUrl != null) {
            String lower = rawBaseUrl.toLowerCase(Locale.ROOT);
            if (lower.contains("roboticvn")) {
                return PROVIDER_ROBOTICVN;
            }
            if (lower.contains("quangtruc")) {
                return PROVIDER_QUANGTRUC;
            }
            if (lower.contains("canboso")) {
                return PROVIDER_CANBOSO;
            }
            if (lower.contains("lehaipremium") || lower.contains("lehai")) {
                return PROVIDER_LEHAIPREMIUM;
            }
        }
        return PROVIDER_TUNVNMMO;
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
        long linkedCount = productRepository.countBySupplierIdAndDeliveryModeIgnoreCase(c.getId(), "EXTERNAL_API");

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

    private String generateUniqueSlug(String name, String extKey) {
        String base = name == null ? "api-prod" : Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (base.isEmpty()) base = "api-prod";
        if (base.length() > 36) base = base.substring(0, 36).replaceAll("-+$", "");
        String cleanKey = extKey == null ? "item" : extKey.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
        if (cleanKey.length() > 10) {
            cleanKey = cleanKey.substring(cleanKey.length() - 10);
        }
        String candidate = base + "-api-" + cleanKey;
        int suffix = 1;
        while (productRepository.existsBySlug(candidate)) {
            candidate = base + "-api-" + cleanKey + "-" + (++suffix);
        }
        return candidate;
    }
}
