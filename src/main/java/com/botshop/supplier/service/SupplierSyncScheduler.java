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

    private final SupplierConfigRepository supplierConfigRepository;
    private final SupplierSyncService supplierSyncService;
    private final ConcurrentHashMap<Long, Instant> lastRunBySupplier = new ConcurrentHashMap<>();

    @Scheduled(fixedDelay = 30000)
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
            if (lastRun != null && now.getEpochSecond() - lastRun.getEpochSecond() < interval) {
                continue;
            }
            lastRunBySupplier.put(supplier.getId(), now);
            try {
                supplierSyncService.syncSupplier(supplier.getId());
            } catch (Exception e) {
                log.warn("Scheduled supplier sync failed for supplier #{}: {}", supplier.getId(), e.getMessage());
            }
        }
    }
}
