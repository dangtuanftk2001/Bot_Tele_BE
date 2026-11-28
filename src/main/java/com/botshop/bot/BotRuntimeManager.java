package com.botshop.bot;

import com.botshop.bot.entity.BotConfigEntity;
import com.botshop.bot.model.ActiveBotConfigSnapshot;
import com.botshop.bot.model.BotMode;
import com.botshop.bot.model.BotStatus;
import com.botshop.bot.model.TransitionResult;
import com.botshop.bot.repository.BotConfigRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.CryptoService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.telegram.telegrambots.meta.TelegramBotsApi;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.methods.updates.DeleteWebhook;
import org.telegram.telegrambots.meta.api.methods.updates.SetWebhook;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScopeAllPrivateChats;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.BotSession;
import org.telegram.telegrambots.updatesreceivers.DefaultBotSession;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.ReentrantLock;

@Service
@RequiredArgsConstructor
@Slf4j
public class BotRuntimeManager {

    private final BotConfig botConfig;
    private final BotInstanceFactory botFactory;
    private final BotConfigRepository repository;
    private final CryptoService cryptoService;
    private final TransactionTemplate transactionTemplate;

    private final ReentrantLock transitionLock = new ReentrantLock();

    private BotSession activeLongPollingSession = null;
    private BotSession candidateLongPollingSession = null;
    private BotShopTelegramBot activeBotInstance = null;

    @PostConstruct
    public void init() {
        // Chạy bất đồng bộ để không chặn luồng khởi động chính của Spring Boot
        CompletableFuture.runAsync(this::startupRestore);
    }

    private void startupRestore() {
        repository.findFirstByIsActiveTrue().ifPresent(activeConfig -> {
            log.info("Restoring active Telegram Bot on startup [ID: {}, Username: @{}]", activeConfig.getId(), activeConfig.getBotUsername());
            int maxAttempts = 5;
            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                transitionLock.lock();
                try {
                    String plainToken = cryptoService.decrypt(activeConfig.getBotTokenEncrypted());
                    if (!verifyTokenHealth(plainToken)) {
                        throw new IllegalStateException("Token health verification failed or timed out");
                    }

                    boolean reconcileOk = reconcileRemoteState(activeConfig, plainToken);
                    if (!reconcileOk) {
                        throw new IllegalStateException("Remote Webhook reconciliation failed or timed out");
                    }

                    TransitionResult result = startOrSwitchBot(activeConfig);
                    if (result.success()) {
                        log.info("Bot successfully restored on startup attempt {}/{}", attempt, maxAttempts);
                        return;
                    } else {
                        throw new IllegalStateException("Start bot failed: " + result.errorMessage());
                    }
                } catch (Exception e) {
                    log.warn("Startup restore attempt {}/{} failed: {}. Retrying...", attempt, maxAttempts, e.getMessage());
                    if (attempt == maxAttempts) {
                        log.error("Failed to restore active bot after {} attempts: {}", maxAttempts, e.getMessage());
                        transactionTemplate.executeWithoutResult(status -> {
                            activeConfig.setStatus(BotStatus.FAILED);
                            activeConfig.setErrorMessage("Startup restore failed: " + sanitizeErrorMessage(e.getMessage()));
                            repository.save(activeConfig);
                        });
                    }
                } finally {
                    transitionLock.unlock();
                }

                if (attempt < maxAttempts) {
                    try {
                        Thread.sleep(attempt * 2000L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        });
    }

    @SuppressWarnings("unchecked")
    private boolean reconcileRemoteState(BotConfigEntity activeConfig, String plainToken) {
        try {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(5000);
            factory.setReadTimeout(8000);

            RestClient restClient = RestClient.builder().requestFactory(factory).build();
            Map<String, Object> response = restClient.get()
                    .uri("https://api.telegram.org/bot" + plainToken + "/getWebhookInfo")
                    .retrieve()
                    .body(Map.class);

            if (response != null && Boolean.TRUE.equals(response.get("ok"))) {
                Map<String, Object> result = (Map<String, Object>) response.get("result");
                String remoteUrl = result != null ? (String) result.get("url") : null;
                boolean hasRemoteWebhook = remoteUrl != null && !remoteUrl.isBlank();

                if (activeConfig.getMode() == BotMode.LONG_POLLING && hasRemoteWebhook) {
                    log.info("Cleaning up lingering remote webhook for long polling mode on startup...");
                    BotShopTelegramBot tempBot = botFactory.createBot(plainToken, activeConfig.getBotUsername());
                    return executeRemoteDeleteWebhook(tempBot);
                } else if (activeConfig.getMode() == BotMode.WEBHOOK) {
                    if (!hasRemoteWebhook || !remoteUrl.equals(activeConfig.getWebhookUrl())) {
                        log.info("Re-synchronizing webhook URL on startup to: {}", activeConfig.getWebhookUrl());
                        String plainSecret = activeConfig.getWebhookSecretEncrypted() != null 
                                ? cryptoService.decrypt(activeConfig.getWebhookSecretEncrypted()) : null;
                        BotShopTelegramBot tempBot = botFactory.createBot(plainToken, activeConfig.getBotUsername());
                        return executeRemoteSetWebhook(tempBot, activeConfig.getWebhookUrl(), plainSecret);
                    }
                }
                return true;
            }
            return false;
        } catch (Exception e) {
            log.error("Startup Webhook reconciliation check failed: {}", e.getMessage());
            return false;
        }
    }

    @PreDestroy
    public void shutdown() {
        transitionLock.lock();
        try {
            stopActiveLongPolling();
            stopCandidateLongPolling();
            this.activeBotInstance = null;
            botConfig.clearSnapshot();
            log.info("BotRuntimeManager shutdown completed.");
        } finally {
            transitionLock.unlock();
        }
    }

    public TransitionResult startOrSwitchBot(BotConfigEntity candidate) {
        transitionLock.lock();
        try {
            BotConfigEntity oldActive = repository.findFirstByIsActiveTrue()
                    .filter(a -> !a.getId().equals(candidate.getId()))
                    .orElse(null);

            String candidateToken;
            String plainSecret;
            ActiveBotConfigSnapshot newSnapshot;
            BotShopTelegramBot newBot;

            try {
                candidateToken = cryptoService.decrypt(candidate.getBotTokenEncrypted());
                plainSecret = candidate.getWebhookSecretEncrypted() != null ? cryptoService.decrypt(candidate.getWebhookSecretEncrypted()) : null;

                newSnapshot = buildSnapshot(candidate, plainSecret);

                newBot = botFactory.createBot(candidateToken, candidate.getBotUsername());
            } catch (Exception e) {
                log.error("Failed to prepare candidate bot instance", e);
                boolean rollbackOk = executeFiveStepRollback(candidate, oldActive, "Preparation failed: " + e.getMessage(), null);
                return TransitionResult.fail("Candidate preparation failed: " + sanitizeErrorMessage(e.getMessage()), rollbackOk);
            }

            boolean runtimeSuccess = false;

            try {
                if (candidate.getMode() == BotMode.WEBHOOK) {
                    if (oldActive != null && oldActive.getMode() == BotMode.LONG_POLLING) {
                        stopActiveLongPolling();
                    }
                    runtimeSuccess = executeRemoteSetWebhook(newBot, candidate.getWebhookUrl(), plainSecret);
                } else {
                    if (oldActive != null) {
                        if (oldActive.getMode() == BotMode.WEBHOOK) {
                            String oldToken = cryptoService.decrypt(oldActive.getBotTokenEncrypted());
                            BotShopTelegramBot oldBot = botFactory.createBot(oldToken, oldActive.getBotUsername());
                            boolean oldDeleted = executeRemoteDeleteWebhook(oldBot);
                            if (!oldDeleted) {
                                log.error("Failed to delete old webhook for @{} when switching to Polling. Initiating rollback.", oldActive.getBotUsername());
                                boolean rollbackOk = executeFiveStepRollback(candidate, oldActive, "Failed to delete old webhook on Telegram when switching to Polling", newBot);
                                return TransitionResult.fail("Failed to delete old webhook on Telegram when switching to Polling", rollbackOk);
                            }
                        }
                        stopActiveLongPolling();
                    }
                    runtimeSuccess = startCandidateLongPolling(newBot);
                }

                if (runtimeSuccess) {
                    if (candidate.getMode() == BotMode.WEBHOOK && oldActive != null && oldActive.getMode() == BotMode.WEBHOOK) {
                        String oldToken = cryptoService.decrypt(oldActive.getBotTokenEncrypted());
                        if (!oldToken.equals(candidateToken)) {
                            try {
                                BotShopTelegramBot oldBot = botFactory.createBot(oldToken, oldActive.getBotUsername());
                                boolean oldDeleted = executeRemoteDeleteWebhook(oldBot);
                                if (!oldDeleted) {
                                    log.error("Failed to delete old webhook for @{}. Initiating rollback.", oldActive.getBotUsername());
                                    boolean rollbackOk = executeFiveStepRollback(candidate, oldActive, "Failed to delete old webhook on Telegram server", newBot);
                                    return TransitionResult.fail("Failed to delete old webhook on Telegram server", rollbackOk);
                                }
                                log.info("Successfully cleaned up old webhook for previous bot @{}", oldActive.getBotUsername());
                            } catch (Exception ex) {
                                log.error("Exception during old webhook cleanup. Initiating rollback.", ex);
                                boolean rollbackOk = executeFiveStepRollback(candidate, oldActive, "Exception cleaning up old webhook: " + ex.getMessage(), newBot);
                                return TransitionResult.fail("Exception cleaning up old webhook: " + ex.getMessage(), rollbackOk);
                            }
                        }
                    }

                    transactionTemplate.executeWithoutResult(status -> activateConfigInDb(candidate, oldActive));

                    if (candidate.getMode() == BotMode.LONG_POLLING) {
                        this.activeLongPollingSession = this.candidateLongPollingSession;
                        this.candidateLongPollingSession = null;
                    }
                    this.activeBotInstance = newBot;
                    botConfig.updateSnapshot(newSnapshot);
                    CompletableFuture.runAsync(() -> registerBotCommands(newBot));
                    log.info("Bot successfully transitioned to RUNNING for username @{}", candidate.getBotUsername());
                    return TransitionResult.ok(candidate);
                } else {
                    boolean rollbackOk = executeFiveStepRollback(candidate, oldActive, "Remote Telegram runtime setup failed", newBot);
                    return TransitionResult.fail("Remote Telegram runtime setup failed", rollbackOk);
                }
            } catch (Exception e) {
                log.error("Exception during bot runtime transition", e);
                boolean rollbackOk = executeFiveStepRollback(candidate, oldActive, e.getMessage(), newBot);
                return TransitionResult.fail("Bot runtime transition failed: " + sanitizeErrorMessage(e.getMessage()), rollbackOk);
            }
        } finally {
            transitionLock.unlock();
        }
    }

    private boolean executeFiveStepRollback(BotConfigEntity candidate, BotConfigEntity oldActive, String errorMsg, BotShopTelegramBot candidateBot) {
        log.warn("Executing 5-step strict rollback due to error: {}", errorMsg);

        // BƯỚC 1: Stop candidate session (polling) hoặc delete candidate webhook
        stopCandidateLongPolling();
        if (candidate.getMode() == BotMode.WEBHOOK && candidateBot != null) {
            executeRemoteDeleteWebhook(candidateBot);
        }

        // BƯỚC 2: DB candidate -> FAILED, is_active = false
        transactionTemplate.executeWithoutResult(status -> {
            candidate.setActive(false);
            candidate.setStatus(BotStatus.FAILED);
            candidate.setErrorMessage(sanitizeErrorMessage(errorMsg));
            repository.save(candidate);
        });

        if (oldActive == null) {
            return true;
        }

        // BƯỚC 3: Khôi phục Remote State của oldActive
        String token = cryptoService.decrypt(oldActive.getBotTokenEncrypted());
        String plainSecret = oldActive.getWebhookSecretEncrypted() != null ? cryptoService.decrypt(oldActive.getWebhookSecretEncrypted()) : null;

        ActiveBotConfigSnapshot oldSnapshot = buildSnapshot(oldActive, plainSecret);

        BotShopTelegramBot oldBot = botFactory.createBot(token, oldActive.getBotUsername());
        boolean remoteRestoreOk = false;

        if (oldActive.getMode() == BotMode.WEBHOOK) {
            remoteRestoreOk = executeRemoteSetWebhook(oldBot, oldActive.getWebhookUrl(), plainSecret);
        } else {
            remoteRestoreOk = startCandidateLongPolling(oldBot);
        }

        if (remoteRestoreOk) {
            // BƯỚC 4: Rollback thành công -> active old config
            if (oldActive.getMode() == BotMode.LONG_POLLING) {
                this.activeLongPollingSession = this.candidateLongPollingSession;
                this.candidateLongPollingSession = null;
            }
            this.activeBotInstance = oldBot;
            botConfig.updateSnapshot(oldSnapshot);

            transactionTemplate.executeWithoutResult(status -> {
                oldActive.setActive(true);
                oldActive.setStatus(BotStatus.RUNNING);
                oldActive.setErrorMessage(null);
                repository.save(oldActive);
            });
            log.info("Rollback succeeded. Restored old bot @{}", oldActive.getBotUsername());
            return true;
        } else {
            // BƯỚC 5: Rollback thất bại -> mark oldActive FAILED
            transactionTemplate.executeWithoutResult(status -> {
                oldActive.setActive(false);
                oldActive.setStatus(BotStatus.FAILED);
                oldActive.setErrorMessage("Rollback remote operation failed. Manual intervention required.");
                repository.save(oldActive);
            });
            this.activeBotInstance = null;
            botConfig.clearSnapshot();
            log.error("CRITICAL: Rollback failed for old bot @{}", oldActive.getBotUsername());
            return false;
        }
    }

    public BotConfigEntity updateMetadata(Long adminChatId, String contactTelegram, String contactPhone) {
        transitionLock.lock();
        try {
            BotConfigEntity active = repository.findFirstByIsActiveTrue()
                    .orElseThrow(() -> new BusinessException("No active bot configuration found to update metadata"));

            // Chi ghi de khi client thuc su gui gia tri. Truoc day gan thang => luu thieu mot
            // truong la XOA truong do (vi du: sua SDT ma bo trong Chat ID lam mat admin_chat_id).
            if (adminChatId != null) {
                active.setAdminChatId(adminChatId);
            }
            if (contactTelegram != null) {
                active.setContactTelegram(contactTelegram);
            }
            if (contactPhone != null) {
                active.setContactPhone(contactPhone);
            }
            active = repository.save(active);

            String plainSecret = active.getWebhookSecretEncrypted() != null ? cryptoService.decrypt(active.getWebhookSecretEncrypted()) : null;
            ActiveBotConfigSnapshot snapshot = buildSnapshot(active, plainSecret);
            botConfig.updateSnapshot(snapshot);
            log.info("Updated active bot metadata for @{}", active.getBotUsername());
            return active;
        } finally {
            transitionLock.unlock();
        }
    }

    /**
     * Cap nhat rieng loi chao /start. Duong di rieng biet voi updateMetadata nen khong
     * bao gio ghi de cac truong khac, va khong yeu cau xac thuc lai mat khau.
     *
     * @param welcomeMessage noi dung moi; null = khoi phuc template mac dinh.
     */
    public BotConfigEntity updateWelcomeMessage(String welcomeMessage) {
        transitionLock.lock();
        try {
            BotConfigEntity active = repository.findFirstByIsActiveTrue()
                    .orElseThrow(() -> new BusinessException("No active bot configuration found to update welcome message"));

            active.setWelcomeMessage(welcomeMessage);
            active = repository.save(active);

            String plainSecret = active.getWebhookSecretEncrypted() != null ? cryptoService.decrypt(active.getWebhookSecretEncrypted()) : null;
            botConfig.updateSnapshot(buildSnapshot(active, plainSecret));
            log.info("Updated welcome message for @{} ({} chars)",
                    active.getBotUsername(), welcomeMessage == null ? 0 : welcomeMessage.length());
            return active;
        } finally {
            transitionLock.unlock();
        }
    }

    /**
     * Cap nhat tin nhan menu danh muc va danh sach san pham trong danh muc.
     * Khong ghi de cac truong khac va khong yeu cau xac thuc lai mat khau.
     */
    public BotConfigEntity updateMenuMessages(String categoryMenuMessage, String categoryProductsMessage) {
        transitionLock.lock();
        try {
            BotConfigEntity active = repository.findFirstByIsActiveTrue()
                    .orElseThrow(() -> new BusinessException("No active bot configuration found to update menu messages"));

            active.setCategoryMenuMessage(categoryMenuMessage);
            active.setCategoryProductsMessage(categoryProductsMessage);
            active = repository.save(active);

            String plainSecret = active.getWebhookSecretEncrypted() != null ? cryptoService.decrypt(active.getWebhookSecretEncrypted()) : null;
            botConfig.updateSnapshot(buildSnapshot(active, plainSecret));
            log.info("Updated menu messages for @{} (categoryMenu={} chars, categoryProducts={} chars)",
                    active.getBotUsername(),
                    categoryMenuMessage == null ? 0 : categoryMenuMessage.length(),
                    categoryProductsMessage == null ? 0 : categoryProductsMessage.length());
            return active;
        } finally {
            transitionLock.unlock();
        }
    }

    public BotConfigEntity updateNotificationGroups(
            Long orderActionGroupChatId,
            Long supplierStockGroupChatId,
            Long walletGroupChatId,
            Long renewalGroupChatId) {
        transitionLock.lock();
        try {
            BotConfigEntity active = repository.findFirstByIsActiveTrue()
                    .orElseThrow(() -> new BusinessException("Chưa có cấu hình Telegram Bot đang hoạt động"));

            active.setOrderActionGroupChatId(orderActionGroupChatId);
            active.setSupplierStockGroupChatId(supplierStockGroupChatId);
            active.setWalletGroupChatId(walletGroupChatId);
            active.setRenewalGroupChatId(renewalGroupChatId);
            active = repository.save(active);

            String plainSecret = active.getWebhookSecretEncrypted() != null
                    ? cryptoService.decrypt(active.getWebhookSecretEncrypted())
                    : null;
            botConfig.updateSnapshot(buildSnapshot(active, plainSecret));
            log.info("Updated notification groups for @{} (orderAction={}, supplierStock={}, wallet={}, renewal={})",
                    active.getBotUsername(), orderActionGroupChatId, supplierStockGroupChatId, walletGroupChatId, renewalGroupChatId);
            return active;
        } finally {
            transitionLock.unlock();
        }
    }

    private ActiveBotConfigSnapshot buildSnapshot(BotConfigEntity entity, String plainSecret) {
        return new ActiveBotConfigSnapshot(
                entity.getBotUsername(),
                entity.getMode(),
                plainSecret,
                entity.getAdminChatId(),
                entity.getContactTelegram(),
                entity.getContactPhone(),
                entity.getWelcomeMessage(),
                entity.getCategoryMenuMessage(),
                entity.getCategoryProductsMessage(),
                entity.getOrderActionGroupChatId(),
                entity.getSupplierStockGroupChatId(),
                entity.getWalletGroupChatId(),
                entity.getRenewalGroupChatId()
        );
    }

    public boolean disconnectActiveBot(Long configId) {
        transitionLock.lock();
        try {
            BotConfigEntity active = repository.findById(configId).orElse(null);
            if (active == null) {
                return true;
            }

            stopActiveLongPolling();
            stopCandidateLongPolling();

            boolean cleanupSuccess = true;
            if (activeBotInstance != null && botConfig.getSnapshot() != null && botConfig.getSnapshot().getMode() == BotMode.WEBHOOK) {
                cleanupSuccess = executeRemoteDeleteWebhook(activeBotInstance);
            }
            this.activeBotInstance = null;
            botConfig.clearSnapshot();

            final boolean finalCleanup = cleanupSuccess;
            transactionTemplate.executeWithoutResult(status -> {
                active.setActive(false);
                if (finalCleanup) {
                    active.setStatus(BotStatus.DISCONNECTED);
                    active.setErrorMessage(null);
                } else {
                    active.setStatus(BotStatus.FAILED);
                    active.setErrorMessage("Remote webhook deletion failed during disconnect");
                }
                repository.save(active);
            });

            log.info("Bot [ID: {}] disconnected. Remote cleanup success: {}", configId, cleanupSuccess);
            return cleanupSuccess;
        } finally {
            transitionLock.unlock();
        }
    }

    public static java.util.List<BotCommand> buildDefaultBotCommands() {
        return java.util.List.of(
                new BotCommand("start", "🚀 Khởi động Bot & mở menu chính"),
                new BotCommand("menu", "🛒 Xem danh mục & mua sản phẩm"),
                new BotCommand("wallet", "💳 Xem ví & nạp tiền tự động"),
                new BotCommand("orders", "📦 Xem đơn hàng & tài khoản đã mua"),
                new BotCommand("buff", "⚡ Buff Token Muse AI"),
                new BotCommand("help", "ℹ️ Hướng dẫn sử dụng Bot"),
                new BotCommand("contact", "📞 Liên hệ Admin hỗ trợ")
        );
    }

    private void registerBotCommands(BotShopTelegramBot bot) {
        if (bot == null) return;
        try {
            java.util.List<BotCommand> commands = buildDefaultBotCommands();
            bot.execute(SetMyCommands.builder()
                    .commands(commands)
                    .scope(new BotCommandScopeAllPrivateChats())
                    .build());
            bot.execute(SetMyCommands.builder()
                    .commands(commands)
                    .build());
            log.info("Registered {} slash commands for @{}", commands.size(), bot.getBotUsername());
        } catch (Exception e) {
            log.warn("Failed to register Telegram slash commands for @{}: {}", bot.getBotUsername(), e.getMessage());
        }
    }

    private boolean executeRemoteSetWebhook(BotShopTelegramBot bot, String url, String secret) {
        try {
            SetWebhook setWebhook = SetWebhook.builder()
                    .url(url)
                    .secretToken(secret)
                    .dropPendingUpdates(false)
                    .build();
            Boolean result = bot.execute(setWebhook);
            return Boolean.TRUE.equals(result);
        } catch (TelegramApiException e) {
            log.error("Telegram execute SetWebhook failed: {}", e.getMessage());
            return false;
        }
    }

    private boolean executeRemoteDeleteWebhook(BotShopTelegramBot bot) {
        try {
            DeleteWebhook deleteWebhook = DeleteWebhook.builder()
                    .dropPendingUpdates(false)
                    .build();
            Boolean result = bot.execute(deleteWebhook);
            return Boolean.TRUE.equals(result);
        } catch (TelegramApiException e) {
            log.error("Telegram execute DeleteWebhook failed: {}", e.getMessage());
            return false;
        }
    }

    private boolean startCandidateLongPolling(BotShopTelegramBot bot) {
        try {
            TelegramBotsApi botsApi = new TelegramBotsApi(DefaultBotSession.class);
            this.candidateLongPollingSession = botsApi.registerBot(bot);
            return true;
        } catch (TelegramApiException e) {
            log.error("Failed to register candidate bot for long polling: {}", e.getMessage());
            return false;
        }
    }

    private void stopActiveLongPolling() {
        if (this.activeLongPollingSession != null && this.activeLongPollingSession.isRunning()) {
            this.activeLongPollingSession.stop();
            this.activeLongPollingSession = null;
        }
    }

    private void stopCandidateLongPolling() {
        if (this.candidateLongPollingSession != null && this.candidateLongPollingSession.isRunning()) {
            this.candidateLongPollingSession.stop();
            this.candidateLongPollingSession = null;
        }
    }

    protected void activateConfigInDb(BotConfigEntity newActive, BotConfigEntity oldActive) {
        if (oldActive != null) {
            oldActive.setActive(false);
            oldActive.setStatus(BotStatus.STOPPED);
            repository.save(oldActive);
        }
        newActive.setActive(true);
        newActive.setStatus(BotStatus.RUNNING);
        newActive.setErrorMessage(null);
        repository.save(newActive);
    }


    @SuppressWarnings("unchecked")
    private boolean verifyTokenHealth(String token) {
        try {
            SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
            requestFactory.setConnectTimeout(5000);
            requestFactory.setReadTimeout(8000);

            RestClient restClient = RestClient.builder().requestFactory(requestFactory).build();
            Map<String, Object> response = restClient.get()
                    .uri("https://api.telegram.org/bot" + token + "/getMe")
                    .retrieve()
                    .body(Map.class);
            return response != null && Boolean.TRUE.equals(response.get("ok"));
        } catch (Exception e) {
            log.warn("Token health verification check failed: {}", e.getMessage());
            return false;
        }
    }

    private String sanitizeErrorMessage(String rawMessage) {
        if (rawMessage == null) return "Unknown error";
        if (rawMessage.contains("Unauthorized")) return "Telegram token is unauthorized or revoked";
        if (rawMessage.contains("HTTPS")) return "Webhook URL must start with HTTPS";
        if (rawMessage.contains("Connection refused") || rawMessage.contains("timed out")) return "Connection to Telegram API timed out";
        return rawMessage.length() > 200 ? rawMessage.substring(0, 200) + "..." : rawMessage;
    }

    public BotShopTelegramBot getActiveBotInstance() {
        return this.activeBotInstance;
    }
}
