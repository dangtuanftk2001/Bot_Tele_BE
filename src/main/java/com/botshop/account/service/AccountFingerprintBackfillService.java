package com.botshop.account.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Component
@Order(10)
@RequiredArgsConstructor
public class AccountFingerprintBackfillService implements CommandLineRunner {

    private static final String JOB_NAME = "ACCOUNT_FINGERPRINT_BACKFILL_V2";

    private final AccountRepository accountRepository;
    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;

    @Override
    @Transactional
    public void run(String... args) {
        Boolean completed = jdbcTemplate.queryForObject(
                "SELECT completed FROM maintenance_job WHERE job_name = ? FOR UPDATE",
                Boolean.class,
                JOB_NAME
        );
        if (Boolean.TRUE.equals(completed)) {
            return;
        }

        long lastId = 0L;
        int backfilled = 0;
        int duplicates = 0;

        while (true) {
            List<Account> batch = accountRepository
                    .findTop500ByIdGreaterThanOrderByIdAsc(lastId);
            if (batch.isEmpty()) {
                break;
            }

            for (Account account : batch) {
                lastId = account.getId();
                String fingerprint = AccountService.calculateFingerprint(account.getAccountData());
                if (fingerprint == null) {
                    fingerprint = quarantineFingerprint(account.getId(), "EMPTY");
                    if ("AVAILABLE".equals(account.getStatus())) {
                        account.setStatus("QUARANTINED");
                    }
                    duplicates++;
                } else {
                    Account existing = accountRepository
                            .findFirstByProductIdAndCredentialFingerprint(account.getProduct().getId(), fingerprint)
                            .orElse(null);
                    if (existing != null && !existing.getId().equals(account.getId())) {
                        log.error("Duplicate legacy credential detected: accountId={}, originalAccountId={}, status={}",
                                account.getId(), existing.getId(), account.getStatus());
                        if (statusPriority(account.getStatus()) > statusPriority(existing.getStatus())) {
                            // A SOLD/RESERVED row is stronger financial evidence than an AVAILABLE
                            // duplicate. Move the weaker row away from the canonical fingerprint.
                            if ("AVAILABLE".equals(existing.getStatus())) {
                                existing.setStatus("QUARANTINED");
                            }
                            existing.setCredentialFingerprint(
                                    quarantineFingerprint(existing.getId(), fingerprint));
                            accountRepository.saveAndFlush(existing);
                        } else {
                            if ("AVAILABLE".equals(account.getStatus())) {
                                account.setStatus("QUARANTINED");
                            }
                            // Preserve SOLD/RESERVED audit rows while keeping the unique index valid.
                            fingerprint = quarantineFingerprint(account.getId(), fingerprint);
                        }
                        duplicates++;
                    } else {
                        backfilled++;
                    }
                }

                account.setCredentialFingerprint(fingerprint);
                accountRepository.saveAndFlush(account);
            }

            entityManager.clear();
        }

        jdbcTemplate.update(
                "UPDATE maintenance_job SET completed = TRUE, completed_at = CURRENT_TIMESTAMP, last_error = NULL WHERE job_name = ?",
                JOB_NAME
        );
        log.info("Account fingerprint backfill completed: backfilled={}, duplicateOrInvalid={}", backfilled, duplicates);
    }

    private String quarantineFingerprint(Long accountId, String sourceFingerprint) {
        return AccountService.calculateFingerprint(List.of(
                "QUARANTINED_LEGACY_ACCOUNT",
                String.valueOf(accountId),
                sourceFingerprint
        ));
    }

    private int statusPriority(String status) {
        if ("SOLD".equals(status)) return 3;
        if ("RESERVED".equals(status)) return 2;
        if ("AVAILABLE".equals(status)) return 1;
        return 0;
    }
}
