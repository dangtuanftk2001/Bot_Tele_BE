package com.botshop.bot.repository;

import com.botshop.bot.entity.TelegramUpdateInbox;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface TelegramUpdateInboxRepository extends JpaRepository<TelegramUpdateInbox, Long> {

       @Modifying
       @Transactional
       @Query(value = "INSERT IGNORE INTO telegram_update_inbox (update_id, payload_json, status, attempts, created_at, updated_at) "
                     +
                     "VALUES (:updateId, :payloadJson, 'RECEIVED', 0, :now, :now)", nativeQuery = true)
       int insertIgnoreUpdate(@Param("updateId") Long updateId, @Param("payloadJson") String payloadJson, @Param("now") LocalDateTime now);

       @Modifying
       @Transactional
       @Query("UPDATE TelegramUpdateInbox t SET t.status = 'PROCESSING', t.attempts = t.attempts + 1, t.lockedUntil = :lockedUntil "
                     +
                     "WHERE t.updateId = :updateId AND (t.status = 'RECEIVED' OR (t.status = 'PROCESSING' AND t.lockedUntil < :now) OR (t.status = 'FAILED' AND t.attempts < 5))")
       int claimUpdate(@Param("updateId") Long updateId, @Param("lockedUntil") LocalDateTime lockedUntil, @Param("now") LocalDateTime now);

       @Modifying
       @Transactional
       @Query("UPDATE TelegramUpdateInbox t SET t.status = :status, t.lastError = :lastError, " +
                     "t.processedAt = CASE WHEN :status = 'PROCESSED' THEN :now ELSE t.processedAt END, " +
                     "t.lockedUntil = NULL WHERE t.updateId = :updateId")
       int updateStatus(@Param("updateId") Long updateId, @Param("status") String status,
                     @Param("lastError") String lastError, @Param("now") LocalDateTime now);

       @Query("SELECT t FROM TelegramUpdateInbox t WHERE (t.status = 'PROCESSING' AND t.lockedUntil < :now) " +
                     "OR (t.status = 'FAILED' AND t.attempts < :maxAttempts) ORDER BY t.createdAt ASC")
       List<TelegramUpdateInbox> findStalledOrFailedUpdates(@Param("now") LocalDateTime now,
                     @Param("maxAttempts") int maxAttempts);
}
