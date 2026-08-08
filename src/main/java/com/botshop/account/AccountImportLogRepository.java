package com.botshop.account;

import com.botshop.account.AccountImportLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AccountImportLogRepository extends JpaRepository<AccountImportLog, Long> {
}


