package com.botshop.voucher.repository;

import com.botshop.voucher.entity.VoucherUsage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface VoucherUsageRepository extends JpaRepository<VoucherUsage, Long> {

    long countByVoucherIdAndCustomerId(Long voucherId, Long customerId);

    long countByVoucherId(Long voucherId);
}
