package com.botshop.supplier.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.dto.SupplierApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.entity.SupplierRemoteStockSnapshot;
import com.botshop.supplier.repository.SupplierRemoteStockSnapshotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Group 2 — Phát hiện sản phẩm có hàng mới / về thêm hàng từ TẤT CẢ nguồn API
 * (TunVnMMO, Roboticvn, QuangTruc), bao gồm CẢ các sản phẩm shop chưa import/chưa bán.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SupplierCatalogStockAlertService {

    private static final int MAX_ITEMS_PER_MESSAGE = 12;
    private static final String MD_UNSAFE = "*_`[]";

    private final SupplierRemoteStockSnapshotRepository snapshotRepository;
    private final ProductRepository productRepository;
    private final BotConfig botConfig;
    private final BotMessageSender messageSender;

    public record StockAlertItem(
            String remoteKey,
            String name,
            int previousStock,
            int newStock,
            BigDecimal priceVnd,
            boolean newProductOnSupplier,
            boolean soldOnShop
    ) {}

    /**
     * So sánh danh sách sản phẩm từ nguồn API với snapshot đã lưu trong DB, cập nhật snapshot
     * và gửi thông báo về Group 2 nếu có sản phẩm mới (stock > 0) hoặc tăng tồn kho.
     */
    public void evaluateAndNotify(SupplierConfig supplier, Map<String, SupplierApiDtos.RemoteProduct> remoteByKey) {
        if (supplier == null || supplier.getId() == null || remoteByKey == null || remoteByKey.isEmpty()) {
            return;
        }
        List<StockAlertItem> alerts = updateSnapshotsAndCollectAlerts(supplier, remoteByKey);
        if (alerts.isEmpty()) {
            return;
        }
        Long targetGroupId = botConfig != null ? botConfig.getSupplierStockGroupChatId() : null;
        if (targetGroupId == null || messageSender == null) {
            return;
        }

        List<String> messages = formatAlertMessages(supplier, alerts);
        CompletableFuture.runAsync(() -> {
            for (String msg : messages) {
                try {
                    messageSender.sendMessageToUser(targetGroupId, msg);
                } catch (Exception ex) {
                    log.warn("Không thể gửi cảnh báo hàng mới nguồn {} tới group {}: {}",
                            supplier.getName(), targetGroupId, ex.getMessage());
                }
            }
        });
    }

    @Transactional
    protected List<StockAlertItem> updateSnapshotsAndCollectAlerts(
            SupplierConfig supplier, Map<String, SupplierApiDtos.RemoteProduct> remoteByKey) {
        List<SupplierRemoteStockSnapshot> existingList = snapshotRepository.findBySupplierId(supplier.getId());
        boolean isInitialBaseline = existingList.isEmpty();

        Map<String, SupplierRemoteStockSnapshot> existingByKey = new HashMap<>(existingList.size());
        for (SupplierRemoteStockSnapshot snap : existingList) {
            existingByKey.put(snap.getRemoteKey(), snap);
        }

        // Xác định những sản phẩm đang được shop bán từ nguồn này
        Set<String> soldRemoteKeys = new HashSet<>();
        for (Product local : productRepository.findBySupplierId(supplier.getId())) {
            if (!"EXTERNAL_API".equalsIgnoreCase(local.getDeliveryMode())) continue;
            String key = SupplierSyncService.lookupKeyOf(local, supplier);
            if (key != null && !key.isBlank()) {
                soldRemoteKeys.add(key.trim());
            }
        }

        LocalDateTime now = LocalDateTime.now();
        List<SupplierRemoteStockSnapshot> toSave = new ArrayList<>();
        List<StockAlertItem> alerts = new ArrayList<>();

        for (Map.Entry<String, SupplierApiDtos.RemoteProduct> entry : remoteByKey.entrySet()) {
            String key = truncate(entry.getKey(), 160);
            SupplierApiDtos.RemoteProduct rp = entry.getValue();
            if (key == null || key.isBlank() || rp == null) continue;

            int newStock = rp.getStock() != null ? Math.max(0, rp.getStock()) : 0;
            String name = (rp.getName() != null && !rp.getName().isBlank()) ? truncate(rp.getName().trim(), 255) : key;
            BigDecimal priceVnd = rp.getPriceVnd();

            SupplierRemoteStockSnapshot snap = existingByKey.get(key);
            if (snap == null) {
                snap = SupplierRemoteStockSnapshot.builder()
                        .supplierId(supplier.getId())
                        .remoteKey(key)
                        .productName(name)
                        .lastStock(newStock)
                        .lastPriceVnd(priceVnd)
                        .updatedAt(now)
                        .build();
                toSave.add(snap);

                if (!isInitialBaseline && newStock > 0) {
                    alerts.add(new StockAlertItem(
                            key, name, 0, newStock, priceVnd, true, soldRemoteKeys.contains(key)));
                }
            } else {
                int prevStock = snap.getLastStock() != null ? snap.getLastStock() : 0;
                if (newStock > prevStock) {
                    alerts.add(new StockAlertItem(
                            key, name, prevStock, newStock, priceVnd, false, soldRemoteKeys.contains(key)));
                }
                boolean changed = prevStock != newStock
                        || !Objects.equals(snap.getProductName(), name)
                        || (priceVnd != null && (snap.getLastPriceVnd() == null || snap.getLastPriceVnd().compareTo(priceVnd) != 0));
                if (changed) {
                    snap.setProductName(name);
                    snap.setLastStock(newStock);
                    snap.setLastPriceVnd(priceVnd);
                    snap.setUpdatedAt(now);
                    toSave.add(snap);
                }
            }
        }

        if (!toSave.isEmpty()) {
            snapshotRepository.saveAll(toSave);
        }
        if (isInitialBaseline) {
            log.info("Đã khởi tạo baseline {} sản phẩm nguồn {} (#{}) cho Group hàng mới API",
                    toSave.size(), supplier.getName(), supplier.getId());
            return List.of();
        }
        return alerts;
    }

    List<String> formatAlertMessages(SupplierConfig supplier, List<StockAlertItem> alerts) {
        String supplierName = sanitize(supplier.getName() != null ? supplier.getName() : "Nguồn API");
        String provider = supplier.getProviderType() != null ? supplier.getProviderType().toUpperCase(Locale.ROOT) : "API";

        List<StockAlertItem> sorted = new ArrayList<>(alerts);
        sorted.sort(Comparator
                .comparingInt((StockAlertItem a) -> a.newProductOnSupplier() ? 0 : (a.previousStock() == 0 ? 1 : 2))
                .thenComparing((StockAlertItem a) -> !a.soldOnShop())
                .thenComparing(a -> a.name() != null ? a.name().toLowerCase(Locale.ROOT) : ""));

        long newCount = sorted.stream().filter(StockAlertItem::newProductOnSupplier).count();
        long backCount = sorted.stream().filter(a -> !a.newProductOnSupplier() && a.previousStock() == 0).count();
        long restockCount = sorted.size() - newCount - backCount;
        List<String> summaryParts = new ArrayList<>();
        if (newCount > 0) summaryParts.add(newCount + " SP mới");
        if (backCount > 0) summaryParts.add(backCount + " có hàng lại");
        if (restockCount > 0) summaryParts.add(restockCount + " về thêm");

        List<String> messages = new ArrayList<>();
        int totalPages = (sorted.size() + MAX_ITEMS_PER_MESSAGE - 1) / MAX_ITEMS_PER_MESSAGE;

        for (int page = 0; page < totalPages; page++) {
            int from = page * MAX_ITEMS_PER_MESSAGE;
            int to = Math.min(from + MAX_ITEMS_PER_MESSAGE, sorted.size());
            List<StockAlertItem> chunk = sorted.subList(from, to);

            StringBuilder sb = new StringBuilder();
            sb.append("📦 *NGUỒN API CÓ HÀNG MỚI — ").append(supplierName).append("* (`").append(provider).append("`)");
            if (totalPages > 1) {
                sb.append(" _(").append(page + 1).append("/").append(totalPages).append(")_");
            }
            sb.append("\n");
            if (page == 0 && !summaryParts.isEmpty()) {
                sb.append("📊 _Tổng: ").append(String.join(" • ", summaryParts)).append("_\n");
            }
            sb.append("\n");

            for (StockAlertItem item : chunk) {
                int delta = item.newStock() - item.previousStock();
                String badge;
                if (item.newProductOnSupplier()) {
                    badge = "🆕 *SP mới*";
                } else if (item.previousStock() == 0) {
                    badge = "🔥 *Có hàng lại*";
                } else {
                    badge = "📈 *Về thêm*";
                }
                String shopTag = item.soldOnShop() ? "✅ Đang bán" : "🏷️ Chưa bán";

                sb.append(badge).append(" • *").append(sanitize(item.name())).append("*\n");
                sb.append("   Tồn: ").append(item.previousStock()).append(" → *").append(item.newStock())
                        .append("* (*+").append(delta).append("*)");
                if (item.priceVnd() != null && item.priceVnd().signum() > 0) {
                    sb.append(" • Vốn: *").append(String.format(Locale.US, "%,dđ", item.priceVnd().longValue())).append("*");
                }
                sb.append(" • _").append(shopTag).append("_\n");
            }
            messages.add(sb.toString().trim());
        }
        return messages;
    }

    private static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (MD_UNSAFE.indexOf(c) < 0) sb.append(c);
        }
        return sb.toString().trim();
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
