package com.botshop.supplier.repository;

import com.botshop.supplier.entity.SupplierSeat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SupplierSeatRepository extends JpaRepository<SupplierSeat, Long> {
    List<SupplierSeat> findByCustomerTelegramIdAndSupplierIdOrderByUpdatedAtDesc(Long customerTelegramId, Long supplierId);

    List<SupplierSeat> findByCustomerTelegramIdOrderByUpdatedAtDesc(Long customerTelegramId);

    Optional<SupplierSeat> findBySupplierIdAndRemoteOrderId(Long supplierId, String remoteOrderId);

    Optional<SupplierSeat> findFirstBySupplierIdAndEmailIgnoreCaseOrderByUpdatedAtDesc(Long supplierId, String email);
}
