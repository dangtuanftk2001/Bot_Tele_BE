package com.botshop.bot.repository;

import com.botshop.bot.entity.BotConfigAuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface BotConfigAuditLogRepository extends JpaRepository<BotConfigAuditLog, Long> {
    List<BotConfigAuditLog> findByBotConfigIdOrderByCreatedAtDesc(Long botConfigId);
    boolean existsByPerformedBy(String performedBy);
}
