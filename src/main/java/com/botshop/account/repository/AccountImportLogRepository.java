package com.botshop.account.repository;

import com.botshop.account.entity.AccountImportLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AccountImportLogRepository extends JpaRepository<AccountImportLog, Long> {
    boolean existsByCreatedBy_Id(Long userId);
}


