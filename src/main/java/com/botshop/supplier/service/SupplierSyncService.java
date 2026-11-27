package com.botshop.supplier.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BroadcastService;
import com.botshop.notification.service.NotificationService;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.client.SupplierApiClient;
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

    private final SupplierConfigRepository supplierConfigRepository;
    private final ProductRepository productRepository;
    private final SupplierApiClient apiClient;
    private final SupplierPricingService pricingService;
    private final NotificationService notificationService;
    private final BotMessageSender messageSender;
    private final BotConfig botConfig;
    private final BroadcastService broadcastService;

    public SupplierSyncService(SupplierConfigRepository supplierConfigRepository,
                               ProductRepository productRepository,
                               SupplierApiClient apiClient,
                               SupplierPricingService pricingService,
                               NotificationService notificationService,
                               BotMessageSender messageSender,
                               BotConfig botConfig) {
        this(supplierConfigRepository, productRepository, apiClient, pricingService,
                notificationService, messageSender, botConfig, null);
    }

    @Autowired
    public SupplierSyncService(SupplierConfigRepository supplierConfigRepository,
                               ProductRepository productRepository,
                               SupplierApiClient apiClient,
                               SupplierPricingService pricingService,
                               NotificationService notificationService,
                               BotMessageSender messageSender,
                               BotConfig botConfig,
                               @Autowired(required = false) @org.springframework.context.annotation.Lazy BroadcastService broadcastService) {
        this.supplierConfigRepository = supplierConfigRepository;
        this.productRepository = productRepository;
        this.apiClient = apiClient;
        this.pricingService = pricingService;
        this.notificationService = notificationService;
        this.messageSender = messageSender;
        this.botConfig = botConfig;
        this.broadcastService = broadcastService;
    }

    private record CachedProducts(Instant fetchedAt, Map<Long, SupplierApiDtos.RemoteProduct> byId) {}
    private record RestockBroadcastTask(Product product, int addedStock, String customTemplate) {}
    private final ConcurrentHashMap<Long, CachedProducts> liveProductCache = new ConcurrentHashMap<>();

    public record SyncSummary(int syncedProducts, int updatedPrices, BigDecimal balanceVnd, String error) {}

    /**
     * Đồng bộ tồn kho, giá nguồn và số dư ví cho 1 nhà cung cấp.
     * Chạy gọi HTTP ngoài DB transaction rồi mới cập nhật DB để không giữ connection.
     */
    public SyncSummary syncSupplier(Long supplierId) {
        SupplierConfig config = supplierConfigRepository.findById(supplierId).orElse(null);
        if (config == null || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            return new SyncSummary(0, 0, null, "Chưa cấu hình API Key nguồn hàng");
        }

        SupplierApiClient.HttpCallResult<SupplierApiDtos.ProductsResponse> prodRes = apiClient.getProducts(config);
        SupplierApiClient.HttpCallResult<SupplierApiDtos.BalanceResponse> balRes = apiClient.getBalance(config);

        Map<Long, SupplierApiDtos.RemoteProduct> remoteById = Collections.emptyMap();
        String error = null;
        if (prodRes.is2xx() && prodRes.body() != null && prodRes.body().isSuccess() && prodRes.body().getProducts() != null) {
            remoteById = prodRes.body().getProducts().stream()
                    .filter(p -> p.getId() != null)
                    .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::getId, p -> p, (a, b) -> a));
            liveProductCache.put(supplierId, new CachedProducts(Instant.now(), remoteById));
        } else {
            error = "Lỗi đồng bộ sản phẩm: " + (prodRes.errorMessage() != null ? prodRes.errorMessage() : "Không rõ");
            log.warn("Supplier #{} product sync failed: {}", supplierId, error);
        }

        SupplierApiDtos.BalanceResponse balanceBody =
                (balRes.is2xx() && balRes.body() != null && balRes.body().isSuccess()) ? balRes.body() : null;
        if (balanceBody == null && error == null) {
            error = "Lỗi kiểm tra số dư: " + (balRes.errorMessage() != null ? balRes.errorMessage() : "Không rõ");
        }

        BigDecimal buffUnitCostVnd = Boolean.TRUE.equals(config.getBuffEnabled())
                ? probeBuffUnitCostVnd(config)
                : null;

        List<RestockBroadcastTask> restockTasks = new ArrayList<>();
        SyncSummary summary = applySyncResults(supplierId, remoteById, balanceBody, buffUnitCostVnd, error, restockTasks);
        triggerRestockBroadcasts(restockTasks);
        return summary;
    }

    /**
     * Truy vấn đơn giá gốc Buff Token Muse AI cho 1B (VNĐ) qua /api/buff/check (chỉ báo giá, không trừ tiền).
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
            SupplierApiClient.HttpCallResult<SupplierApiDtos.BuffCheckResponse> res =
                    apiClient.checkBuffOrder(config, ordersText);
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
                    if (Boolean.TRUE.equals(item.getValid()) && item.getQuantityB() != null && item.getQuantityB() > 0) {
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
     * Đồng bộ nhanh giá gốc Buff Token 1B ngoài DB transaction và lưu cache vào supplier_config.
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
                                           Map<Long, SupplierApiDtos.RemoteProduct> remoteById,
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

        if (!remoteById.isEmpty()) {
            List<Product> linkedProducts = productRepository.findBySupplierId(supplierId);
            for (Product product : linkedProducts) {
                if (!"EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode()) || product.getExternalProductId() == null) {
                    continue;
                }
                SupplierApiDtos.RemoteProduct remote = remoteById.get(product.getExternalProductId());
                if (remote == null) {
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
                boolean updatedPrice = applyRemoteProductToLocal(product, config, remote, now);
                if (updatedPrice) {
                    priceChanged++;
                }
                int newStock = product.getStockCount() != null ? product.getStockCount() : 0;
                boolean restockQueued = queueRestockIfEligible(config, product, oldStock, newStock, now, restockTasks);
                boolean changed = updatedPrice
                        || restockQueued
                        || !Objects.equals(oldStock, product.getStockCount())
                        || (oldCost == null ? product.getSupplierCostPrice() != null
                                : (product.getSupplierCostPrice() == null || oldCost.compareTo(product.getSupplierCostPrice()) != 0))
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
            notificationService.createNotification("Cảnh báo số dư ví nguồn thấp", msg, "SUPPLIER", String.valueOf(config.getId()));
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
     * Làm mới tồn kho & giá nóng cho 1 sản phẩm EXTERNAL_API (dùng cache 8 giây để bấm xem trên bot mượt).
     */
    public Product refreshProductLiveIfExternal(Product product, boolean bypassCache) {
        if (product == null || !"EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode())
                || product.getSupplierId() == null || product.getExternalProductId() == null) {
            return product;
        }
        SupplierConfig config = supplierConfigRepository.findById(product.getSupplierId()).orElse(null);
        if (config == null || !Boolean.TRUE.equals(config.getIsActive())
                || config.getApiKeyEncrypted() == null || config.getApiKeyEncrypted().isBlank()) {
            return product;
        }

        SupplierApiDtos.RemoteProduct remote = fetchRemoteProduct(config, product.getExternalProductId(), bypassCache);
        if (remote == null) {
            return product;
        }
        int oldStock = product.getStockCount() != null ? product.getStockCount() : 0;
        BigDecimal oldCost = product.getSupplierCostPrice();
        LocalDateTime now = LocalDateTime.now();
        boolean priceChanged = applyRemoteProductToLocal(product, config, remote, now);
        int newStock = product.getStockCount() != null ? product.getStockCount() : 0;
        List<RestockBroadcastTask> restockTasks = new ArrayList<>();
        boolean restockQueued = queueRestockIfEligible(config, product, oldStock, newStock, now, restockTasks);
        boolean changed = priceChanged
                || restockQueued
                || !Objects.equals(oldStock, product.getStockCount())
                || (oldCost == null ? product.getSupplierCostPrice() != null
                        : (product.getSupplierCostPrice() == null || oldCost.compareTo(product.getSupplierCostPrice()) != 0));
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
                // Tránh LazyInitializationException nếu product được truyền từ luồng ngoài session Hibernate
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

    public SupplierApiDtos.RemoteProduct fetchRemoteProduct(SupplierConfig config, Long externalProductId, boolean bypassCache) {
        if (config == null || externalProductId == null) {
            return null;
        }
        if (!bypassCache) {
            CachedProducts cached = liveProductCache.get(config.getId());
            if (cached != null && Instant.now().toEpochMilli() - cached.fetchedAt().toEpochMilli() < LIVE_CACHE_TTL_MS) {
                return cached.byId().get(externalProductId);
            }
        }
        SupplierApiClient.HttpCallResult<SupplierApiDtos.ProductsResponse> res = apiClient.getProducts(config);
        if (res.is2xx() && res.body() != null && res.body().isSuccess() && res.body().getProducts() != null) {
            Map<Long, SupplierApiDtos.RemoteProduct> byId = res.body().getProducts().stream()
                    .filter(p -> p.getId() != null)
                    .collect(Collectors.toMap(SupplierApiDtos.RemoteProduct::getId, p -> p, (a, b) -> a));
            liveProductCache.put(config.getId(), new CachedProducts(Instant.now(), byId));
            return byId.get(externalProductId);
        }
        return null;
    }

    public void updateCachedBalance(Long supplierId, BigDecimal newBalanceVnd) {
        if (supplierId == null || newBalanceVnd == null) return;
        supplierConfigRepository.findById(supplierId).ifPresent(cfg -> {
            cfg.setLastBalanceVnd(newBalanceVnd);
            cfg.setLastBalanceCheckedAt(LocalDateTime.now());
            supplierConfigRepository.save(cfg);
        });
    }

    public void sendAdminTelegramAlert(String markdownMessage) {
        Long adminChatId = botConfig != null ? botConfig.getAdminChatId() : null;
        if (adminChatId != null && messageSender != null) {
            try {
                messageSender.sendMessageToUser(adminChatId, markdownMessage);
            } catch (Exception e) {
                log.warn("Không thể gửi cảnh báo Telegram cho Admin: {}", e.getMessage());
            }
        }
    }
}
