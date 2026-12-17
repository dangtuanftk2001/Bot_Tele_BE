package com.botshop.supplier.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BroadcastService;
import com.botshop.notification.service.NotificationService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.client.CanBoSoApiClient;
import com.botshop.supplier.client.LeHaiApiClient;
import com.botshop.supplier.client.QuangTrucApiClient;
import com.botshop.supplier.client.RoboticvnApiClient;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.RoboticvnApiDtos;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@Service
public class SupplierSyncService {

    private static final long LIVE_CACHE_TTL_MS = 30_000L;
    private static final long ROBOTICVN_LIVE_CACHE_TTL_MS = 60_000L; // Giảm tải giới hạn 120 req/phút khi khách bấm xem
                                                                     // SP

    private final SupplierConfigRepository supplierConfigRepository;
    private final ProductRepository productRepository;
    private final SupplierApiClient apiClient;
    private final SupplierPricingService pricingService;
    private final NotificationService notificationService;
    private final BotMessageSender messageSender;
    private final BotConfig botConfig;
    private final BroadcastService broadcastService;
    private final RoboticvnApiClient roboticvnApiClient;
    private final QuangTrucApiClient quangTrucApiClient;
    private final SupplierCatalogStockAlertService catalogStockAlertService;
    private final CanBoSoApiClient canBoSoApiClient;
    private final LeHaiApiClient leHaiApiClient;

    public SupplierSyncService(SupplierConfigRepository supplierConfigRepository,
            ProductRepository productRepository,
            SupplierApiClient apiClient,
            SupplierPricingService pricingService,
            NotificationService notificationService,
            BotMessageSender messageSender,
            BotConfig botConfig) {
        this(supplierConfigRepository, productRepository, apiClient, pricingService,
                notificationService, messageSender, botConfig, null, null, null, null, null, null);
    }

    public SupplierSyncService(SupplierConfigRepository supplierConfigRepository,
            ProductRepository productRepository,
            SupplierApiClient apiClient,
            SupplierPricingService pricingService,
            NotificationService notificationService,
            BotMessageSender messageSender,
            BotConfig botConfig,
            BroadcastService broadcastService) {
        this(supplierConfigRepository, productRepository, apiClient, pricingService,
                notificationService, messageSender, botConfig, broadcastService, null, null, null, null, null);
    }

    public SupplierSyncService(SupplierConfigRepository supplierConfigRepository,
            ProductRepository productRepository,
            SupplierApiClient apiClient,
            SupplierPricingService pricingService,
            NotificationService notificationService,
            BotMessageSender messageSender,
            BotConfig botConfig,
            BroadcastService broadcastService,
            RoboticvnApiClient roboticvnApiClient) {
        this(supplierConfigRepository, productRepository, apiClient, pricingService,
                notificationService, messageSender, botConfig, broadcastService, roboticvnApiClient, null, null, null, null);
    }

    public SupplierSyncService(SupplierConfigRepository supplierConfigRepository,
            ProductRepository productRepository,
            SupplierApiClient apiClient,
            SupplierPricingService pricingService,
            NotificationService notificationService,
            BotMessageSender messageSender,
            BotConfig botConfig,
            BroadcastService broadcastService,
            RoboticvnApiClient roboticvnApiClient,
            QuangTrucApiClient quangTrucApiClient) {
        this(supplierConfigRepository, productRepository, apiClient, pricingService,
                notificationService, messageSender, botConfig, broadcastService, roboticvnApiClient, quangTrucApiClient,
                null, null, null);
    }

    public SupplierSyncService(SupplierConfigRepository supplierConfigRepository,
            ProductRepository productRepository,
            SupplierApiClient apiClient,
            SupplierPricingService pricingService,
            NotificationService notificationService,
            BotMessageSender messageSender,
            BotConfig botConfig,
            BroadcastService broadcastService,
            RoboticvnApiClient roboticvnApiClient,
            QuangTrucApiClient quangTrucApiClient,
            SupplierCatalogStockAlertService catalogStockAlertService) {
        this(supplierConfigRepository, productRepository, apiClient, pricingService,
                notificationService, messageSender, botConfig, broadcastService, roboticvnApiClient, quangTrucApiClient,
                catalogStockAlertService, null, null);
    }

    public SupplierSyncService(SupplierConfigRepository supplierConfigRepository,
            ProductRepository productRepository,
            SupplierApiClient apiClient,
            SupplierPricingService pricingService,
            NotificationService notificationService,
            BotMessageSender messageSender,
            BotConfig botConfig,
            BroadcastService broadcastService,
            RoboticvnApiClient roboticvnApiClient,
            QuangTrucApiClient quangTrucApiClient,
            SupplierCatalogStockAlertService catalogStockAlertService,
            CanBoSoApiClient canBoSoApiClient) {
        this(supplierConfigRepository, productRepository, apiClient, pricingService,
                notificationService, messageSender, botConfig, broadcastService, roboticvnApiClient, quangTrucApiClient,
                catalogStockAlertService, canBoSoApiClient, null);
    }

    @Autowired
    public SupplierSyncService(SupplierConfigRepository supplierConfigRepository,
            ProductRepository productRepository,
            SupplierApiClient apiClient,
            SupplierPricingService pricingService,
            NotificationService notificationService,
            BotMessageSender messageSender,
            BotConfig botConfig,
            @Autowired(required = false) @org.springframework.context.annotation.Lazy BroadcastService broadcastService,
            @Autowired(required = false) RoboticvnApiClient roboticvnApiClient,
            @Autowired(required = false) QuangTrucApiClient quangTrucApiClient,
            @Autowired(required = false) SupplierCatalogStockAlertService catalogStockAlertService,
            @Autowired(required = false) CanBoSoApiClient canBoSoApiClient,
            @Autowired(required = false) LeHaiApiClient leHaiApiClient) {
        this.supplierConfigRepository = supplierConfigRepository;
        this.productRepository = productRepository;
        this.apiClient = apiClient;
        this.pricingService = pricingService;
        this.notificationService = notificationService;
        this.messageSender = messageSender;
        this.botConfig = botConfig;
        this.broadcastService = broadcastService;
        this.roboticvnApiClient = roboticvnApiClient;
        this.quangTrucApiClient = quangTrucApiClient;
        this.catalogStockAlertService = catalogStockAlertService;
        this.canBoSoApiClient = canBoSoApiClient;
        this.leHaiApiClient = leHaiApiClient;
    }

    private record CachedProducts(Instant fetchedAt, Map<String, SupplierApiDtos.RemoteProduct> byKey) {
    }

    private record RestockBroadcastTask(Product product, int addedStock, String customTemplate) {
    }

    private final ConcurrentHashMap<Long, CachedProducts> liveProductCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CachedProducts> roboticvnProductCache = new ConcurrentHashMap<>();

    public record SyncSummary(int syncedProducts, int updatedPrices, BigDecimal balanceVnd, String error) {
    }

    public static boolean isRoboticvn(SupplierConfig config) {
        return config != null && RoboticvnApiClient.PROVIDER_TYPE.equalsIgnoreCase(config.getProviderType());
    }

    public static boolean isQuangTruc(SupplierConfig config) {
        return config != null && QuangTrucApiClient.PROVIDER_TYPE.equalsIgnoreCase(config.getProviderType());
    }

    public static boolean isCanBoSo(SupplierConfig config) {
        return config != null && CanBoSoApiClient.PROVIDER_TYPE.equalsIgnoreCase(config.getProviderType());
    }

    public static boolean isLeHai(SupplierConfig config) {
        return config != null && LeHaiApiClient.PROVIDER_TYPE.equalsIgnoreCase(config.getProviderType());
    }

    public static String lookupKeyOf(Product product, SupplierConfig config) {
        if (product == null)
            return null;
        if (isRoboticvn(config)) {
            return product.getExternalVariantKey() != null && !product.getExternalVariantKey().isBlank()
                    ? product.getExternalVariantKey().trim()
                    : null;
        }
        if (isQuangTruc(config) || isCanBoSo(config) || isLeHai(config)) {
            return product.resolveExternalProductKey();
        }
        if (product.getExternalProductId() != null) {
            return String.valueOf(product.getExternalProductId());
        }
        return product.resolveExternalProductKey();
    }

    /**
     * Đồng bộ tồn kho, giá nguồn và số dư ví cho 1 nhà cung cấp.
     * Chạy gọi HTTP ngoài DB transaction rồi mới cập nhật DB để không giữ
     * connection.
     */
    public SyncSummary syncSupplier(Long supplierId) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId).orElse(null);
        if (config == null || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            return new SyncSummary(0, 0, null, "Chưa cấu hình API Key nguồn hàng");
        }

        Map<String, SupplierApiDtos.RemoteProduct> remoteByKey = Collections.emptyMap();
        Set<String> resolvedRoboticvnProductKeys = null;
        SupplierApiDtos.BalanceResponse balanceBody = null;
        BigDecimal buffUnitCostVnd = null;
        String error = null;
        boolean productsFetchedOk = false;

        if (isRoboticvn(config)) {
            if (roboticvnApiClient == null) {
                return new SyncSummary(0, 0, null, "Chưa kích hoạt RoboticvnApiClient");
            }
            Set<String> linkedProductKeys = productRepository.findBySupplierId(supplierId).stream()
                    .filter(p -> "EXTERNAL_API".equalsIgnoreCase(p.getDeliveryMode()))
                    .map(Product::resolveExternalProductKey)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toCollection(LinkedHashSet::new));

            SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> balRes = (config
                    .getLastRemoteUsername() != null && !config.getLastRemoteUsername().isBlank())
                            ? roboticvnApiClient.getWalletBalanceOnly(config)
                            : roboticvnApiClient.getBalance(config);
            if (balRes.is2xx() && balRes.body() != null && balRes.body().isSuccess()) {
                balanceBody = balRes.body();
            } else {
                error = "Lỗi kiểm tra số dư Roboticvn: "
                        + (balRes.errorMessage() != null ? balRes.errorMessage() : "Không rõ");
            }

            if (!linkedProductKeys.isEmpty()) {
                RoboticvnApiClient.BatchFetchResult batch = roboticvnApiClient.getProductsByKeysDetailed(config,
                        linkedProductKeys);
                resolvedRoboticvnProductKeys = batch.resolvedProductKeys();
                if (!batch.resolvedProductKeys().isEmpty()) {
                    Instant nowInstant = Instant.now();
                    remoteByKey = batch.products().stream()
                            .filter(p -> p.resolveRemoteKey() != null)
                            .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::resolveRemoteKey, p -> p,
                                    (a, b) -> a));
                    liveProductCache.put(supplierId, new CachedProducts(nowInstant, remoteByKey));
                    cacheRoboticvnVariantsByProduct(supplierId, batch.products(), nowInstant);
                    productsFetchedOk = true;
                }
                if (batch.partialError() != null && error == null) {
                    error = "Lỗi đồng bộ sản phẩm Roboticvn: " + batch.partialError();
                    log.warn("Roboticvn supplier #{} product sync partial/failed: {}", supplierId, error);
                }
            }
        } else if (isQuangTruc(config)) {
            if (quangTrucApiClient == null) {
                return new SyncSummary(0, 0, null, "Chưa kích hoạt QuangTrucApiClient");
            }
            SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> balRes = quangTrucApiClient
                    .getBalance(config);
            if (balRes.is2xx() && balRes.body() != null && balRes.body().isSuccess()) {
                balanceBody = balRes.body();
            } else {
                error = "Lỗi kiểm tra ví QuangTruc: "
                        + (balRes.errorMessage() != null ? balRes.errorMessage() : "Không rõ");
            }
            SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> prodRes = quangTrucApiClient
                    .getProductsNormalized(config);
            if (prodRes.is2xx() && prodRes.body() != null) {
                remoteByKey = prodRes.body().stream()
                        .filter(p -> p.resolveRemoteKey() != null)
                        .collect(
                                Collectors.toMap(SupplierApiDtos.RemoteProduct::resolveRemoteKey, p -> p, (a, b) -> a));
                liveProductCache.put(supplierId, new CachedProducts(Instant.now(), remoteByKey));
                productsFetchedOk = true;
            } else {
                error = "Lỗi đồng bộ sản phẩm QuangTruc: "
                        + (prodRes.errorMessage() != null ? prodRes.errorMessage() : "Không rõ");
                log.warn("QuangTruc supplier #{} product sync failed: {}", supplierId, error);
            }
        } else if (isCanBoSo(config)) {
            if (canBoSoApiClient == null) {
                return new SyncSummary(0, 0, null, "Chưa kích hoạt CanBoSoApiClient");
            }
            SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> balRes = canBoSoApiClient
                    .getBalance(config);
            if (balRes.is2xx() && balRes.body() != null && balRes.body().isSuccess()) {
                balanceBody = balRes.body();
            } else {
                error = "Lỗi kiểm tra ví CanBoSo: "
                        + (balRes.errorMessage() != null ? balRes.errorMessage() : "Không rõ");
            }
            SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> prodRes = canBoSoApiClient
                    .getProductsNormalized(config);
            if (prodRes.is2xx() && prodRes.body() != null) {
                remoteByKey = prodRes.body().stream()
                        .filter(p -> p.resolveRemoteKey() != null)
                        .collect(
                                Collectors.toMap(SupplierApiDtos.RemoteProduct::resolveRemoteKey, p -> p, (a, b) -> a));
                liveProductCache.put(supplierId, new CachedProducts(Instant.now(), remoteByKey));
                productsFetchedOk = true;
            } else {
                error = "Lỗi đồng bộ sản phẩm CanBoSo: "
                        + (prodRes.errorMessage() != null ? prodRes.errorMessage() : "Không rõ");
                log.warn("CanBoSo supplier #{} product sync failed: {}", supplierId, error);
            }
        } else if (isLeHai(config)) {
            if (leHaiApiClient == null) {
                return new SyncSummary(0, 0, null, "Chưa kích hoạt LeHaiApiClient");
            }
            SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> balRes = leHaiApiClient
                    .getBalance(config);
            if (balRes.is2xx() && balRes.body() != null && balRes.body().isSuccess()) {
                balanceBody = balRes.body();
            } else {
                error = "Lỗi kiểm tra ví LeHaiPremium: "
                        + (balRes.errorMessage() != null ? balRes.errorMessage() : "Không rõ");
            }
            SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> prodRes = leHaiApiClient
                    .getProductsNormalized(config);
            if (prodRes.is2xx() && prodRes.body() != null) {
                remoteByKey = prodRes.body().stream()
                        .filter(p -> p.resolveRemoteKey() != null)
                        .collect(
                                Collectors.toMap(SupplierApiDtos.RemoteProduct::resolveRemoteKey, p -> p, (a, b) -> a));
                liveProductCache.put(supplierId, new CachedProducts(Instant.now(), remoteByKey));
                productsFetchedOk = true;
            } else {
                error = "Lỗi đồng bộ sản phẩm LeHaiPremium: "
                        + (prodRes.errorMessage() != null ? prodRes.errorMessage() : "Không rõ");
                log.warn("LeHaiPremium supplier #{} product sync failed: {}", supplierId, error);
            }
        } else {
            SupplierApiClient.HttpCallResult<SupplierApiDtos.ProductsResponse> prodRes = apiClient.getProducts(config);
            SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> balRes = apiClient.getBalance(config);

            if (prodRes.is2xx() && prodRes.body() != null && prodRes.body().isSuccess()
                    && prodRes.body().getProducts() != null) {
                remoteByKey = prodRes.body().getProducts().stream()
                        .filter(p -> p.resolveRemoteKey() != null)
                        .collect(
                                Collectors.toMap(SupplierApiDtos.RemoteProduct::resolveRemoteKey, p -> p, (a, b) -> a));
                liveProductCache.put(supplierId, new CachedProducts(Instant.now(), remoteByKey));
                productsFetchedOk = true;
            } else {
                error = "Lỗi đồng bộ sản phẩm: "
                        + (prodRes.errorMessage() != null ? prodRes.errorMessage() : "Không rõ");
                log.warn("Supplier #{} product sync failed: {}", supplierId, error);
            }

            balanceBody = (balRes.is2xx() && balRes.body() != null && balRes.body().isSuccess()) ? balRes.body() : null;
            if (balanceBody == null && error == null) {
                error = "Lỗi kiểm tra số dư: " + (balRes.errorMessage() != null ? balRes.errorMessage() : "Không rõ");
            }

            buffUnitCostVnd = Boolean.TRUE.equals(config.getBuffEnabled())
                    ? probeBuffUnitCostVnd(config)
                    : null;
        }

        List<RestockBroadcastTask> restockTasks = new ArrayList<>();
        SyncSummary summary = applySyncResults(
                supplierId, remoteByKey, resolvedRoboticvnProductKeys, productsFetchedOk, balanceBody, buffUnitCostVnd,
                error, restockTasks);
        triggerRestockBroadcasts(restockTasks);
        // Với Roboticvn, sync định kỳ 60s chỉ tải SP đã liên kết -> để
        // scanRoboticvnFullCatalogForStockAlerts quét trọn bộ
        // tránh khởi tạo baseline thiếu rồi báo nhầm cả trăm SP cũ ở lần quét full đầu
        // tiên.
        if (productsFetchedOk && !isRoboticvn(config) && catalogStockAlertService != null && !remoteByKey.isEmpty()) {
            try {
                catalogStockAlertService.evaluateAndNotify(config, remoteByKey);
            } catch (Exception ex) {
                log.warn("Lỗi kiểm tra cảnh báo hàng mới nguồn #{}: {}", supplierId, ex.getMessage());
            }
        }
        return summary;
    }

    /**
     * Quét toàn bộ catalog Roboticvn (kể cả sản phẩm chưa import bán) với tần suất
     * thưa (~5 phút/lần)
     * để báo hàng mới về Group 2 mà vẫn tôn trọng tuyệt đối giới hạn 120 req/phút.
     */
    public void scanRoboticvnFullCatalogForStockAlerts(Long supplierId) {
        if (catalogStockAlertService == null || roboticvnApiClient == null
                || botConfig == null || botConfig.getSupplierStockGroupChatId() == null) {
            return;
        }
        SupplierConfig config = supplierConfigRepository.findById(supplierId).orElse(null);
        if (config == null || !Boolean.TRUE.equals(config.getIsActive()) || !isRoboticvn(config)
                || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            return;
        }
        SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> allRes = roboticvnApiClient
                .getAllProductsFlattened(config);
        if (allRes.is2xx() && allRes.body() != null && !allRes.body().isEmpty()) {
            Map<String, SupplierApiDtos.RemoteProduct> allByKey = allRes.body().stream()
                    .filter(p -> p.resolveRemoteKey() != null)
                    .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::resolveRemoteKey, p -> p, (a, b) -> a));
            catalogStockAlertService.evaluateAndNotify(config, allByKey);
        }
    }

    /**
     * Truy vấn đơn giá gốc Buff Token Muse AI cho 1B (VNĐ) qua /api/buff/check (chỉ
     * báo giá, không trừ tiền).
     * Nếu 1B không hợp lệ sẽ tự thử 10B rồi chia đều.
     */
    public BigDecimal probeBuffUnitCostVnd(SupplierConfig config) {
        if (config == null || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            return null;
        }
        BigDecimal unitCost = probeBuffWithOrderText(config, "ABBADJ 1", 1);
        if (unitCost != null) {
            return unitCost;
        }
        return probeBuffWithOrderText(config, "ABBADJ 10", 10);
    }

    private BigDecimal probeBuffWithOrderText(SupplierConfig config, String ordersText, int fallbackQty) {
        try {
            SupplierApiClient.HttpCallResult<SupplierApiDtos.BuffCheckResponse> res = apiClient.checkBuffOrder(config,
                    ordersText);
            if (!res.is2xx() || res.body() == null || !res.body().isSuccess()) {
                return null;
            }
            BigDecimal totalCost = res.body().getSellPriceVnd();
            if (totalCost == null || totalCost.signum() <= 0) {
                return null;
            }
            int totalB = 0;
            if (res.body().getOrdersBreakdown() != null) {
                for (SupplierApiDtos.BuffBreakdownItem item : res.body().getOrdersBreakdown()) {
                    if (Boolean.TRUE.equals(item.getValid()) && item.getQuantityB() != null
                            && item.getQuantityB() > 0) {
                        totalB += item.getQuantityB();
                    }
                }
            }
            int divisor = totalB > 0 ? totalB : fallbackQty;
            return totalCost.divide(BigDecimal.valueOf(divisor), 2, java.math.RoundingMode.HALF_UP);
        } catch (Exception e) {
            log.debug("Probe buff unit cost ({}) failed: {}", ordersText, e.getMessage());
            return null;
        }
    }

    /**
     * Đồng bộ nhanh giá gốc Buff Token 1B ngoài DB transaction và lưu cache vào
     * supplier_config.
     */
    public BigDecimal syncBuffUnitCostOnly(Long supplierId) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId).orElse(null);
        if (config == null || !Boolean.TRUE.equals(config.getBuffEnabled())
                || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            return null;
        }
        BigDecimal unitCost = probeBuffUnitCostVnd(config);
        if (unitCost != null && unitCost.signum() > 0) {
            saveBuffUnitCost(supplierId, unitCost);
        }
        return unitCost;
    }

    @Transactional
    protected void saveBuffUnitCost(Long supplierId, BigDecimal unitCost) {
        supplierConfigRepository.findById(supplierId).ifPresent(cfg -> {
            cfg.setBuffUnitCostVnd(unitCost);
            cfg.setBuffCostSyncedAt(LocalDateTime.now());
            supplierConfigRepository.save(cfg);
        });
    }

    @Transactional
    protected SyncSummary applySyncResults(Long supplierId,
            Map<String, SupplierApiDtos.RemoteProduct> remoteByKey,
            Set<String> resolvedRoboticvnProductKeys,
            boolean productsFetchedOk,
            SupplierApiDtos.BalanceResponse balanceBody,
            BigDecimal buffUnitCostVnd,
            String initialError,
            List<RestockBroadcastTask> restockTasks) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId).orElse(null);
        if (config == null) {
            return new SyncSummary(0, 0, null, "Không tìm thấy cấu hình nguồn hàng");
        }

        int synced = 0;
        int priceChanged = 0;
        LocalDateTime now = LocalDateTime.now();

        if (productsFetchedOk) {
            List<Product> linkedProducts = productRepository.findBySupplierId(supplierId);
            for (Product product : linkedProducts) {
                String lookupKey = lookupKeyOf(product, config);
                if (!"EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode()) || lookupKey == null) {
                    continue;
                }
                SupplierApiDtos.RemoteProduct remote = remoteByKey.get(lookupKey);
                if (remote == null) {
                    // Với Roboticvn, chỉ đặt stock = 0 khi sản phẩm cha đã thực sự trả về 2xx/404
                    // (tránh reset nhầm khi bị 429/timeout)
                    if (isRoboticvn(config) && resolvedRoboticvnProductKeys != null) {
                        String parentKey = product.resolveExternalProductKey();
                        if (parentKey == null || !resolvedRoboticvnProductKeys.contains(parentKey)) {
                            continue;
                        }
                    }
                    // Sản phẩm không còn trên API nguồn -> đặt tồn kho về 0 nếu khác 0
                    if (product.getStockCount() == null || product.getStockCount() != 0) {
                        product.setStockCount(0);
                        product.setLastStockSyncedAt(now);
                        productRepository.save(product);
                    }
                    synced++;
                    continue;
                }
                int oldStock = product.getStockCount() != null ? product.getStockCount() : 0;
                BigDecimal oldCost = product.getSupplierCostPrice();
                BigDecimal oldSell = product.getPrice();
                String oldDescription = product.getDescription();
                Map<String, String> oldAttrs = product.getAttributes() != null
                        ? new HashMap<>(product.getAttributes()) : null;
                boolean updatedPrice = applyRemoteProductToLocal(product, config, remote, now);
                if (updatedPrice) {
                    priceChanged++;
                }
                int newStock = product.getStockCount() != null ? product.getStockCount() : 0;
                boolean restockQueued = queueRestockIfEligible(config, product, oldStock, newStock, now, restockTasks);
                boolean changed = updatedPrice
                        || restockQueued
                        || !Objects.equals(oldStock, product.getStockCount())
                        || !Objects.equals(oldDescription, product.getDescription())
                        || !Objects.equals(oldAttrs, product.getAttributes())
                        || (oldCost == null ? product.getSupplierCostPrice() != null
                                : (product.getSupplierCostPrice() == null
                                        || oldCost.compareTo(product.getSupplierCostPrice()) != 0))
                        || (oldSell == null ? product.getPrice() != null
                                : (product.getPrice() == null || oldSell.compareTo(product.getPrice()) != 0));
                if (changed) {
                    productRepository.save(product);
                }
                synced++;
            }
        }

        BigDecimal balanceVnd = config.getLastBalanceVnd();
        boolean shouldSendLowBalanceAlert = false;
        boolean configDirty = false;
        if (buffUnitCostVnd != null && buffUnitCostVnd.signum() > 0) {
            config.setBuffUnitCostVnd(buffUnitCostVnd);
            config.setBuffCostSyncedAt(now);
            configDirty = true;
        }
        if (balanceBody != null) {
            balanceVnd = balanceBody.getBalanceVnd();
            config.setLastBalanceVnd(balanceBody.getBalanceVnd());
            config.setLastBalanceUsdt(balanceBody.getBalanceUsdt());
            config.setLastUsdtVndRate(balanceBody.getUsdtVnd());
            config.setLastRemoteUsername(balanceBody.getUsername());
            config.setLastBalanceCheckedAt(now);

            BigDecimal threshold = config.getLowBalanceThresholdVnd();
            if (Boolean.TRUE.equals(config.getIsActive())
                    && balanceVnd != null && threshold != null && threshold.signum() > 0
                    && balanceVnd.compareTo(threshold) < 0) {
                boolean recentlyAlerted = config.getLowBalanceAlertedAt() != null
                        && config.getLowBalanceAlertedAt().isAfter(now.minusHours(6));
                if (!recentlyAlerted) {
                    config.setLowBalanceAlertedAt(now);
                    shouldSendLowBalanceAlert = true;
                }
            } else if (balanceVnd != null && threshold != null && balanceVnd.compareTo(threshold) >= 0) {
                config.setLowBalanceAlertedAt(null);
            }
            configDirty = true;
        }
        if (configDirty) {
            supplierConfigRepository.save(config);
        }

        if (shouldSendLowBalanceAlert && balanceVnd != null) {
            String msg = String.format(
                    "Số dư ví nguồn \"%s\" hiện chỉ còn %,dđ (dưới ngưỡng cảnh báo %,dđ). Vui lòng nạp thêm để tránh đơn hàng bị hoàn tiền tự động!",
                    config.getName(), balanceVnd.longValue(), config.getLowBalanceThresholdVnd().longValue());
            notificationService.createNotification("Cảnh báo số dư ví nguồn thấp", msg, "SUPPLIER",
                    String.valueOf(config.getId()));
            sendAdminTelegramAlert("⚠️ *CẢNH BÁO SỐ DƯ VÍ NGUỒN THẤP*\n\n" + msg);
        }

        return new SyncSummary(synced, priceChanged, balanceVnd, initialError);
    }

    /**
     * Cập nhật 1 sản phẩm local theo dữ liệu mới nhất từ API nguồn.
     * Trả true nếu giá bán (product.price) thay đổi.
     */
    public boolean applyRemoteProductToLocal(Product product, SupplierConfig config,
            SupplierApiDtos.RemoteProduct remote, LocalDateTime now) {
        int newStock = remote.getStock() != null ? Math.max(0, remote.getStock()) : 0;
        product.setStockCount(newStock);
        product.setSupplierCostPrice(remote.getPriceVnd());
        product.setSupplierDiscountThreshold(remote.getDiscountThreshold());
        product.setSupplierDiscountPrice(remote.getDiscountPriceVnd());
        product.setLastStockSyncedAt(now);
        if (remote.getDescription() != null && !remote.getDescription().isBlank()) {
            product.setDescription(remote.getDescription().trim());
        }

        if (isLeHai(config) || remote.getPurchaseType() != null) {
            Map<String, String> attrs = product.getAttributes() != null
                    ? new HashMap<>(product.getAttributes())
                    : new HashMap<>();
            String pType = remote.getPurchaseType() != null && !remote.getPurchaseType().isBlank()
                    ? remote.getPurchaseType().trim().toLowerCase(Locale.ROOT)
                    : "instant";
            attrs.put(LeHaiApiClient.ATTR_PURCHASE_TYPE, pType);
            attrs.put(LeHaiApiClient.ATTR_REQUIRES_CUSTOMER_EMAIL,
                    String.valueOf(remote.isRequiresCustomerEmail() || remote.isRequiresCustomerEmails()));
            product.setAttributes(attrs);
        }

        if (remote.getPriceVnd() == null || remote.getPriceVnd().signum() <= 0) {
            return false;
        }

        BigDecimal oldSellPrice = product.getPrice();
        if (!"FIXED".equalsIgnoreCase(product.getPricingMode())) {
            BigDecimal newSellPrice = pricingService.calculateProductSellPrice(product, config, remote.getPriceVnd());
            if (newSellPrice != null && newSellPrice.signum() > 0
                    && (oldSellPrice == null || oldSellPrice.compareTo(newSellPrice) != 0)) {
                product.setPrice(newSellPrice);
                return true;
            }
        }
        return false;
    }

    /**
     * Làm mới tồn kho & giá nóng cho 1 sản phẩm EXTERNAL_API (dùng cache 30 giây để
     * bấm xem trên bot mượt).
     */
    public Product refreshProductLiveIfExternal(Product product, boolean bypassCache) {
        if (product == null || !"EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode())
                || product.getSupplierId() == null) {
            return product;
        }
        SupplierConfig config = supplierConfigRepository.findById(product.getSupplierId()).orElse(null);
        if (config == null || !Boolean.TRUE.equals(config.getIsActive())
                || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            return product;
        }

        SupplierApiDtos.RemoteProduct remote;
        if (isRoboticvn(config)) {
            remote = fetchRoboticvnRemoteProduct(config, product.resolveExternalProductKey(),
                    product.getExternalVariantKey(), bypassCache);
        } else if (isQuangTruc(config)) {
            remote = fetchQuangTrucRemoteProduct(config, product.resolveExternalProductKey(), bypassCache);
        } else if (isCanBoSo(config)) {
            remote = fetchCanBoSoRemoteProduct(config, product.resolveExternalProductKey(), bypassCache);
        } else if (isLeHai(config)) {
            remote = fetchLeHaiRemoteProduct(config, product.resolveExternalProductKey(), bypassCache);
        } else {
            if (product.getExternalProductId() == null) {
                return product;
            }
            remote = fetchRemoteProduct(config, product.getExternalProductId(), bypassCache);
        }
        if (remote == null) {
            return product;
        }
        int oldStock = product.getStockCount() != null ? product.getStockCount() : 0;
        BigDecimal oldCost = product.getSupplierCostPrice();
        String oldDescription = product.getDescription();
        LocalDateTime now = LocalDateTime.now();
        boolean priceChanged = applyRemoteProductToLocal(product, config, remote, now);
        int newStock = product.getStockCount() != null ? product.getStockCount() : 0;
        List<RestockBroadcastTask> restockTasks = new ArrayList<>();
        boolean restockQueued = queueRestockIfEligible(config, product, oldStock, newStock, now, restockTasks);
        boolean changed = priceChanged
                || restockQueued
                || !Objects.equals(oldStock, product.getStockCount())
                || !Objects.equals(oldDescription, product.getDescription())
                || (oldCost == null ? product.getSupplierCostPrice() != null
                        : (product.getSupplierCostPrice() == null
                                || oldCost.compareTo(product.getSupplierCostPrice()) != 0));
        Product result = changed ? productRepository.save(product) : product;
        triggerRestockBroadcasts(restockTasks);
        return result;
    }

    private boolean queueRestockIfEligible(SupplierConfig config,
            Product product,
            int oldStock,
            int newStock,
            LocalDateTime now,
            List<RestockBroadcastTask> restockTasks) {
        if (broadcastService == null || restockTasks == null || config == null || product == null) {
            return false;
        }
        if (!Boolean.TRUE.equals(config.getIsActive()) || !Boolean.TRUE.equals(config.getRestockBroadcastEnabled())) {
            return false;
        }
        if (!Boolean.TRUE.equals(product.getIsActive()) || newStock <= oldStock) {
            return false;
        }
        if (product.getCategory() != null) {
            try {
                if (!Boolean.TRUE.equals(product.getCategory().getIsActive())) {
                    return false;
                }
            } catch (Exception ignored) {
                // Tránh LazyInitializationException nếu product được truyền từ luồng ngoài
                // session Hibernate
            }
        }
        if (product.getPrice() == null || product.getPrice().signum() <= 0) {
            return false;
        }
        int cooldownMin = (config.getRestockCooldownMinutes() != null && config.getRestockCooldownMinutes() >= 0)
                ? config.getRestockCooldownMinutes()
                : 30;
        if (cooldownMin > 0
                && product.getLastRestockNotifiedAt() != null
                && product.getLastRestockNotifiedAt().isAfter(now.minusMinutes(cooldownMin))) {
            return false;
        }
        product.setLastRestockNotifiedAt(now);
        String customTpl = config.getRestockBroadcastTemplate();
        restockTasks.add(new RestockBroadcastTask(
                product,
                newStock - oldStock,
                customTpl != null && !customTpl.isBlank() ? customTpl : null));
        return true;
    }

    private void triggerRestockBroadcasts(List<RestockBroadcastTask> restockTasks) {
        if (broadcastService == null || restockTasks == null || restockTasks.isEmpty()) {
            return;
        }
        for (RestockBroadcastTask task : restockTasks) {
            try {
                log.info("Kích hoạt phát sóng hàng mới về từ nguồn API cho sản phẩm #{} ({}): +{}",
                        task.product().getId(), task.product().getName(), task.addedStock());
                broadcastService.sendProductStockNotification(task.product(), task.addedStock(), task.customTemplate());
            } catch (Exception e) {
                log.warn("Lỗi phát sóng hàng mới về cho sản phẩm #{}: {}", task.product().getId(), e.getMessage());
            }
        }
    }

    public SupplierApiDtos.RemoteProduct fetchRoboticvnRemoteProduct(
            SupplierConfig config, String productKey, String variantKey, boolean bypassCache) {
        if (config == null || roboticvnApiClient == null
                || productKey == null || productKey.isBlank()
                || variantKey == null || variantKey.isBlank()) {
            return null;
        }
        String cacheKey = config.getId() + ":" + productKey.trim();
        if (!bypassCache) {
            long nowMs = Instant.now().toEpochMilli();
            CachedProducts perProduct = roboticvnProductCache.get(cacheKey);
            if (perProduct != null && nowMs - perProduct.fetchedAt().toEpochMilli() < ROBOTICVN_LIVE_CACHE_TTL_MS) {
                SupplierApiDtos.RemoteProduct hit = perProduct.byKey().get(variantKey);
                if (hit != null)
                    return hit;
            }
            CachedProducts cached = liveProductCache.get(config.getId());
            if (cached != null && nowMs - cached.fetchedAt().toEpochMilli() < ROBOTICVN_LIVE_CACHE_TTL_MS) {
                SupplierApiDtos.RemoteProduct hit = cached.byKey().get(variantKey);
                if (hit != null)
                    return hit;
            }
        }
        SupplierApiClient.HttpCallResult<RoboticvnApiDtos.ProductDetailResponse> res = roboticvnApiClient
                .getProductDetail(config, productKey);
        if (res.is2xx() && res.body() != null && res.body().getData() != null) {
            List<SupplierApiDtos.RemoteProduct> variants = RoboticvnApiClient
                    .flattenProductDetail(res.body().getData());
            cacheRoboticvnVariantsByProduct(config.getId(), variants, Instant.now());
            for (SupplierApiDtos.RemoteProduct rp : variants) {
                if (variantKey.equals(rp.getExternalVariantKey())) {
                    return rp;
                }
            }
        }
        return null;
    }

    private void cacheRoboticvnVariantsByProduct(Long supplierId, List<SupplierApiDtos.RemoteProduct> variants,
            Instant fetchedAt) {
        if (supplierId == null || variants == null || variants.isEmpty())
            return;
        Map<String, Map<String, SupplierApiDtos.RemoteProduct>> grouped = new HashMap<>();
        for (SupplierApiDtos.RemoteProduct rp : variants) {
            if (rp.getExternalProductKey() == null || rp.getExternalVariantKey() == null)
                continue;
            grouped.computeIfAbsent(rp.getExternalProductKey().trim(), k -> new HashMap<>())
                    .put(rp.getExternalVariantKey().trim(), rp);
        }
        for (Map.Entry<String, Map<String, SupplierApiDtos.RemoteProduct>> e : grouped.entrySet()) {
            roboticvnProductCache.put(supplierId + ":" + e.getKey(), new CachedProducts(fetchedAt, e.getValue()));
        }
    }

    public SupplierApiDtos.RemoteProduct fetchQuangTrucRemoteProduct(
            SupplierConfig config, String serviceId, boolean bypassCache) {
        if (config == null || quangTrucApiClient == null || serviceId == null || serviceId.isBlank()) {
            return null;
        }
        String key = serviceId.trim();
        if (!bypassCache) {
            CachedProducts cached = liveProductCache.get(config.getId());
            if (cached != null
                    && Instant.now().toEpochMilli() - cached.fetchedAt().toEpochMilli() < LIVE_CACHE_TTL_MS) {
                return cached.byKey().get(key);
            }
        }
        SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> res = quangTrucApiClient
                .getProductsNormalized(config);
        if (res.is2xx() && res.body() != null) {
            Map<String, SupplierApiDtos.RemoteProduct> byKey = res.body().stream()
                    .filter(p -> p.resolveRemoteKey() != null)
                    .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::resolveRemoteKey, p -> p, (a, b) -> a));
            liveProductCache.put(config.getId(), new CachedProducts(Instant.now(), byKey));
            return byKey.get(key);
        }
        return null;
    }

    public SupplierApiDtos.RemoteProduct fetchCanBoSoRemoteProduct(
            SupplierConfig config, String productIdKey, boolean bypassCache) {
        if (config == null || canBoSoApiClient == null || productIdKey == null || productIdKey.isBlank()) {
            return null;
        }
        return fetchNormalizedRemoteProduct(config, productIdKey, bypassCache,
                () -> canBoSoApiClient.getProductsNormalized(config));
    }

    public SupplierApiDtos.RemoteProduct fetchLeHaiRemoteProduct(
            SupplierConfig config, String productIdKey, boolean bypassCache) {
        if (config == null || leHaiApiClient == null || productIdKey == null || productIdKey.isBlank()) {
            return null;
        }
        return fetchNormalizedRemoteProduct(config, productIdKey, bypassCache,
                () -> leHaiApiClient.getProductsNormalized(config));
    }

    private SupplierApiDtos.RemoteProduct fetchNormalizedRemoteProduct(
            SupplierConfig config,
            String productIdKey,
            boolean bypassCache,
            java.util.function.Supplier<SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>>> loader) {
        String key = productIdKey.trim();
        if (!bypassCache) {
            CachedProducts cached = liveProductCache.get(config.getId());
            if (cached != null
                    && Instant.now().toEpochMilli() - cached.fetchedAt().toEpochMilli() < LIVE_CACHE_TTL_MS) {
                return cached.byKey().get(key);
            }
        }
        SupplierApiClient.HttpCallResult<List<SupplierApiDtos.RemoteProduct>> res = loader.get();
        if (res.is2xx() && res.body() != null) {
            Map<String, SupplierApiDtos.RemoteProduct> byKey = res.body().stream()
                    .filter(p -> p.resolveRemoteKey() != null)
                    .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::resolveRemoteKey, p -> p, (a, b) -> a));
            liveProductCache.put(config.getId(), new CachedProducts(Instant.now(), byKey));
            return byKey.get(key);
        }
        return null;
    }

    public SupplierApiDtos.RemoteProduct fetchRemoteProduct(SupplierConfig config, Long externalProductId,
            boolean bypassCache) {
        if (config == null || externalProductId == null) {
            return null;
        }
        String key = String.valueOf(externalProductId);
        if (!bypassCache) {
            CachedProducts cached = liveProductCache.get(config.getId());
            if (cached != null
                    && Instant.now().toEpochMilli() - cached.fetchedAt().toEpochMilli() < LIVE_CACHE_TTL_MS) {
                return cached.byKey().get(key);
            }
        }
        SupplierApiClient.HttpCallResult<SupplierApiDtos.ProductsResponse> res = apiClient.getProducts(config);
        if (res.is2xx() && res.body() != null && res.body().isSuccess() && res.body().getProducts() != null) {
            Map<String, SupplierApiDtos.RemoteProduct> byKey = res.body().getProducts().stream()
                    .filter(p -> p.resolveRemoteKey() != null)
                    .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::resolveRemoteKey, p -> p, (a, b) -> a));
            liveProductCache.put(config.getId(), new CachedProducts(Instant.now(), byKey));
            return byKey.get(key);
        }
        return null;
    }

    public void updateCachedBalance(Long supplierId, BigDecimal newBalanceVnd) {
        if (supplierId == null || newBalanceVnd == null)
            return;
        supplierConfigRepository.findById(supplierId).ifPresent(cfg -> {
            cfg.setLastBalanceVnd(newBalanceVnd);
            cfg.setLastBalanceCheckedAt(LocalDateTime.now());
            supplierConfigRepository.save(cfg);
        });
    }

    public void sendAdminTelegramAlert(String markdownMessage) {
        if (botConfig == null || messageSender == null)
            return;
        Long groupId = botConfig.getOrderActionGroupChatId();
        Long targetChatId = (groupId != null && groupId != 0L) ? groupId : botConfig.getAdminChatId();
        if (targetChatId != null && targetChatId != 0L) {
            try {
                messageSender.sendMessageToUser(targetChatId, markdownMessage);
            } catch (Exception e) {
                log.warn("Không thể gửi cảnh báo Telegram cho Admin (chatId={}): {}", targetChatId, e.getMessage());
            }
        }
    }
}
