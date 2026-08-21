package com.botshop.bot.repository;

import com.botshop.bot.entity.BotConfigEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface BotConfigRepository extends JpaRepository<BotConfigEntity, Long> {
    Optional<BotConfigEntity> findFirstByIsActiveTrue();
    Optional<BotConfigEntity> findByBotUsername(String botUsername);
}
