package com.botshop.supplier.repository;

import com.botshop.supplier.entity.SupplierConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SupplierConfigRepository extends JpaRepository<SupplierConfig, Long> {
    Optional<SupplierConfig> findFirstByOrderByIdAsc();
    Optional<SupplierConfig> findFirstByIsActiveTrueOrderByIdAsc();
    Optional<SupplierConfig> findFirstByIsActiveTrueAndBuffEnabledTrueOrderByIdAsc();
    List<SupplierConfig> findAllByOrderByIdAsc();
    List<SupplierConfig> findByIsActiveTrue();
}
