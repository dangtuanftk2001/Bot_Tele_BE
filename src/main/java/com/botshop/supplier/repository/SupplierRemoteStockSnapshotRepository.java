package com.botshop.supplier.repository;

import com.botshop.supplier.entity.SupplierRemoteStockSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SupplierRemoteStockSnapshotRepository extends JpaRepository<SupplierRemoteStockSnapshot, Long> {
    List<SupplierRemoteStockSnapshot> findBySupplierId(Long supplierId);
}
