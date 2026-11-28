package com.botshop.voucher.repository;

import com.botshop.voucher.entity.Voucher;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface VoucherRepository extends JpaRepository<Voucher, Long>, JpaSpecificationExecutor<Voucher> {

    Optional<Voucher> findByCode(String code);

    Optional<Voucher> findByCodeAndIsDeletedFalse(String code);

    Optional<Voucher> findByIdAndIsDeletedFalse(Long id);

    @Query("SELECT DISTINCT v FROM Voucher v LEFT JOIN FETCH v.applicableProducts "
            + "WHERE v.isActive = true AND v.isDeleted = false AND v.autoApply = true")
    List<Voucher> findActiveAutoApplyVouchers();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM Voucher v WHERE v.id = :id AND v.isDeleted = false")
    Optional<Voucher> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM Voucher v WHERE v.code = :code AND v.isDeleted = false")
    Optional<Voucher> findByCodeForUpdate(@Param("code") String code);
}
