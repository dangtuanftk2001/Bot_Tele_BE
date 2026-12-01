package com.botshop.supplier.service;

import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class SupplierSyncScheduler {

    private static final long ROBOTICVN_FULL_CATALOG_SCAN_INTERVAL_SEC = 300L; // 5 phút/lần cho Group 2
    private static final long ROBOTICVN_FULL_CATALOG_INITIAL_DELAY_SEC = 60L;  // Chờ 60s sau khởi động mới quét full catalog

    private final SupplierConfigRepository supplierConfigRepository;
    private final SupplierSyncService supplierSyncService;
    private final Instant startedAt = Instant.now();
    private final ConcurrentHashMap<Long, Instant> lastRunBySupplier = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Instant> lastRoboticvnFullScanBySupplier = new ConcurrentHashMap<>();

    @Scheduled(initialDelay = 15000, fixedDelay = 30000)
    public void scheduledSync() {
        List<SupplierConfig> activeSuppliers = supplierConfigRepository.findByIsActiveTrue();
        Instant now = Instant.now();
        for (SupplierConfig supplier : activeSuppliers) {
            if (supplier.getApiKeyEncrypted() == null || supplier.getApiKeyEncrypted().isBlank()) {
                continue;
            }
            int interval = (supplier.getSyncIntervalSeconds() != null && supplier.getSyncIntervalSeconds() >= 15)
                    ? supplier.getSyncIntervalSeconds()
                    : 60;
            Instant lastRun = lastRunBySupplier.get(supplier.getId());
            if (lastRun == null || now.getEpochSecond() - lastRun.getEpochSecond() >= interval) {
                lastRunBySupplier.put(supplier.getId(), now);
                try {
                    supplierSyncService.syncSupplier(supplier.getId());
                } catch (Exception e) {
                    log.warn("Scheduled supplier sync failed for supplier #{}: {}", supplier.getId(), e.getMessage());
                }
            }

            if (SupplierSyncService.isRoboticvn(supplier)
                    && now.getEpochSecond() - startedAt.getEpochSecond() >= ROBOTICVN_FULL_CATALOG_INITIAL_DELAY_SEC) {
                Instant lastFullScan = lastRoboticvnFullScanBySupplier.get(supplier.getId());
                if (lastFullScan == null || now.getEpochSecond() - lastFullScan.getEpochSecond() >= ROBOTICVN_FULL_CATALOG_SCAN_INTERVAL_SEC) {
                    lastRoboticvnFullScanBySupplier.put(supplier.getId(), now);
                    try {
                        supplierSyncService.scanRoboticvnFullCatalogForStockAlerts(supplier.getId());
                    } catch (Exception e) {
                        log.warn("Roboticvn full catalog alert scan failed for supplier #{}: {}", supplier.getId(), e.getMessage());
                    }
                }
            }
        }
    }
}
