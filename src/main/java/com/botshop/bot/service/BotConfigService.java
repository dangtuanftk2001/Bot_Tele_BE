package com.botshop.bot.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotRuntimeManager;
import com.botshop.bot.dto.BotConfigDto;
import com.botshop.bot.dto.BotConfigSaveRequest;
import com.botshop.bot.dto.ConnectBotRequest;
import com.botshop.bot.dto.DisconnectBotRequest;
import com.botshop.bot.dto.MenuMessagesRequest;
import com.botshop.bot.dto.SetupStatusDto;
import com.botshop.bot.dto.WelcomeMessageRequest;
import com.botshop.bot.entity.BotConfigEntity;
import com.botshop.bot.event.BotConfigChangedEvent;
import com.botshop.bot.gateway.TelegramMessageGateway;
import com.botshop.bot.gateway.TelegramSendResult;
import com.botshop.bot.handlers.MenuBotHandler;
import com.botshop.bot.model.BotMode;
import com.botshop.bot.model.BotStatus;
import com.botshop.bot.model.TransitionResult;
import com.botshop.bot.repository.BotConfigRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.CryptoService;
import com.botshop.common.security.SensitiveActionRateLimiter;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.product.repository.ProductRepository;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

import java.net.URI;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class BotConfigService {

    private final BotConfigRepository repository;
    private final BotRuntimeManager runtimeManager;
    private final CryptoService cryptoService;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SensitiveActionRateLimiter rateLimiter;
    private final ApplicationEventPublisher eventPublisher;
    private final ProductRepository productRepository;
    private final PaymentConfigRepository paymentConfigRepository;
    private final BotConfig botConfig;
    private final MenuBotHandler menuBotHandler;
    private final TelegramMessageGateway telegramGateway;

    @Value("${app.telegram.webhook-enabled:false}")
    private boolean envWebhookEnabled;

    @Value("${app.telegram.webhook-url:}")
    private String envWebhookUrl;

    @Value("${app.base-url:}")
    private String appBaseUrl;

    @Transactional(readOnly = true)
    public BotConfigDto getActiveConfig() {
        return repository.findFirstByIsActiveTrue()
                .map(BotConfigDto::fromEntity)
                .orElse(null);
    }

    public BotConfigDto connectBot(ConnectBotRequest request, String currentUsername) {
        validateAdminStepUp(currentUsername, request.getAdminPassword(), "CONNECT_BOT");

        String plainToken = request.getBotToken().trim();
        String botUsername = verifyTelegramToken(plainToken);

        BotMode targetMode = request.getMode() != null 
                ? request.getMode() 
                : (envWebhookEnabled ? BotMode.WEBHOOK : BotMode.LONG_POLLING);

        String targetWebhookUrl = request.getWebhookUrl() != null && !request.getWebhookUrl().isBlank()
                ? request.getWebhookUrl().trim()
                : null;

        if (targetMode == BotMode.WEBHOOK && targetWebhookUrl == null) {
            if (envWebhookUrl != null && !envWebhookUrl.isBlank()) {
                targetWebhookUrl = envWebhookUrl.trim();
            } else if (appBaseUrl != null && !appBaseUrl.isBlank()) {
                targetWebhookUrl = appBaseUrl.replaceAll("/+$", "") + "/api/v1/telegram/webhook";
            }
        }

        String plainSecret = null;
        String encryptedSecret = null;
        if (targetMode == BotMode.WEBHOOK) {
            validateWebhookUrl(targetWebhookUrl);
            byte[] secretBytes = new byte[32];
            new SecureRandom().nextBytes(secretBytes);
            plainSecret = Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
            encryptedSecret = cryptoService.encrypt(plainSecret);
        }

        BotConfigEntity candidate = BotConfigEntity.builder()
                .botTokenEncrypted(cryptoService.encrypt(plainToken))
                .botUsername(botUsername)
                .maskedToken(cryptoService.maskToken(plainToken))
                .mode(targetMode)
                .webhookUrl(targetWebhookUrl)
                .webhookSecretEncrypted(encryptedSecret)
                .status(BotStatus.STARTING)
                .isActive(false)
                .build();
        candidate = repository.save(candidate);

        TransitionResult result = runtimeManager.startOrSwitchBot(candidate);
        if (!result.success()) {
            throw new BusinessException("Bot connection failed: " + result.errorMessage());
        }

        BotConfigEntity finalEntity = repository.findById(candidate.getId()).orElse(candidate);
        eventPublisher.publishEvent(new BotConfigChangedEvent(this, finalEntity.getId(), "CONNECT", currentUsername, "Connected @" + botUsername));
        return BotConfigDto.fromEntity(finalEntity);
    }

    public BotConfigDto updateConfig(BotConfigSaveRequest request, String currentUsername) {
        validateAdminStepUp(currentUsername, request.getAdminPassword(), "UPDATE_BOT_CONFIG");

        BotConfigEntity active = repository.findFirstByIsActiveTrue()
                .orElseThrow(() -> new BusinessException("No active bot configuration found to update"));

        if (Boolean.TRUE.equals(request.getClearWebhookSecret()) && request.getWebhookSecretToken() != null && !request.getWebhookSecretToken().isBlank()) {
            throw new BusinessException("Cannot both specify a new webhook secret and request to clear webhook secret");
        }

        if (request.getWebhookSecretToken() != null && request.getWebhookSecretToken().isBlank() && !Boolean.TRUE.equals(request.getClearWebhookSecret())) {
            throw new BusinessException("Webhook secret cannot be empty. Use clearWebhookSecret to remove it.");
        }

        String webhookUrl = request.getWebhookUrl() != null && !request.getWebhookUrl().isBlank()
                ? request.getWebhookUrl().trim()
                : active.getWebhookUrl();

        if (request.getMode() == BotMode.WEBHOOK) {
            validateWebhookUrl(webhookUrl);
        }

        boolean modeChanged = active.getMode() != request.getMode();
        boolean webhookUrlChanged = (active.getWebhookUrl() == null && webhookUrl != null)
                || (active.getWebhookUrl() != null && !active.getWebhookUrl().equals(webhookUrl));
        boolean secretChanged = (request.getWebhookSecretToken() != null && !request.getWebhookSecretToken().isBlank()) || Boolean.TRUE.equals(request.getClearWebhookSecret());

        if (modeChanged || webhookUrlChanged || secretChanged) {
            Long adminChatId = request.getAdminChatId() != null ? request.getAdminChatId() : active.getAdminChatId();
            String contactTelegram = request.getContactTelegram() != null ? request.getContactTelegram() : active.getContactTelegram();
            String contactPhone = request.getContactPhone() != null ? request.getContactPhone() : active.getContactPhone();

            String encryptedSecret = active.getWebhookSecretEncrypted();
            if (Boolean.TRUE.equals(request.getClearWebhookSecret())) {
                encryptedSecret = null;
            } else if (request.getWebhookSecretToken() != null && !request.getWebhookSecretToken().isBlank()) {
                encryptedSecret = cryptoService.encrypt(request.getWebhookSecretToken().trim());
            } else if (request.getMode() == BotMode.WEBHOOK && encryptedSecret == null) {
                byte[] secretBytes = new byte[32];
                new SecureRandom().nextBytes(secretBytes);
                String plainSecret = Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
                encryptedSecret = cryptoService.encrypt(plainSecret);
            }

            BotConfigEntity candidate = BotConfigEntity.builder()
                .botTokenEncrypted(active.getBotTokenEncrypted())
                .botUsername(active.getBotUsername())
                .maskedToken(active.getMaskedToken())
                .mode(request.getMode())
                .webhookUrl(webhookUrl)
                .webhookSecretEncrypted(encryptedSecret)
                .adminChatId(adminChatId)
                .orderActionGroupChatId(active.getOrderActionGroupChatId())
                .supplierStockGroupChatId(active.getSupplierStockGroupChatId())
                .walletGroupChatId(active.getWalletGroupChatId())
                .renewalGroupChatId(active.getRenewalGroupChatId())
                .contactTelegram(contactTelegram)
                .contactPhone(contactPhone)
                .welcomeMessage(active.getWelcomeMessage())
                .categoryMenuMessage(active.getCategoryMenuMessage())
                .categoryProductsMessage(active.getCategoryProductsMessage())
                .status(BotStatus.STARTING)
                .isActive(false)
                .build();
            candidate = repository.save(candidate);

            TransitionResult result = runtimeManager.startOrSwitchBot(candidate);
            if (!result.success()) {
                throw new BusinessException("Update bot config failed: " + result.errorMessage());
            }

            BotConfigEntity finalEntity = repository.findById(candidate.getId()).orElse(candidate);
            eventPublisher.publishEvent(new BotConfigChangedEvent(this, finalEntity.getId(), "SWITCH_MODE", currentUsername, "Mode switched to " + request.getMode()));
            return BotConfigDto.fromEntity(finalEntity);
        } else {
            BotConfigEntity updated = runtimeManager.updateMetadata(
                    request.getAdminChatId(),
                    request.getContactTelegram(),
                    request.getContactPhone()
            );
            eventPublisher.publishEvent(new BotConfigChangedEvent(this, updated.getId(), "UPDATE_METADATA", currentUsername, "Updated contact metadata"));
            return BotConfigDto.fromEntity(updated);
        }
    }

    /**
     * Cập nhật riêng lời chào /start.
     * KHÔNG gọi validateAdminStepUp: đây là nội dung hiển thị cho khách, không phải bí mật bot.
     * Đi đường riêng nên không bao giờ ghi đè adminChatId / contact khi Admin chỉ sửa chữ.
     */
    public BotConfigDto updateWelcomeMessage(WelcomeMessageRequest request, String currentUsername) {
        String value = (request.getWelcomeMessage() != null && !request.getWelcomeMessage().isBlank())
                ? request.getWelcomeMessage().trim()
                : null;

        BotConfigEntity updated = runtimeManager.updateWelcomeMessage(value);
        eventPublisher.publishEvent(new BotConfigChangedEvent(
                this, updated.getId(), "UPDATE_WELCOME_MESSAGE", currentUsername,
                value == null ? "Reset welcome message to default" : "Updated welcome message"));
        return BotConfigDto.fromEntity(updated);
    }

    /**
     * Cập nhật riêng tin nhắn menu danh mục và tin nhắn danh sách sản phẩm thuộc danh mục.
     * KHÔNG gọi validateAdminStepUp: đây là nội dung hiển thị cho khách, không phải bí mật bot.
     */
    public BotConfigDto updateMenuMessages(MenuMessagesRequest request, String currentUsername) {
        String categoryMenuMsg = (request.getCategoryMenuMessage() != null && !request.getCategoryMenuMessage().isBlank())
                ? request.getCategoryMenuMessage().trim()
                : null;
        String categoryProductsMsg = (request.getCategoryProductsMessage() != null && !request.getCategoryProductsMessage().isBlank())
                ? request.getCategoryProductsMessage().trim()
                : null;

        BotConfigEntity updated = runtimeManager.updateMenuMessages(categoryMenuMsg, categoryProductsMsg);
        eventPublisher.publishEvent(new BotConfigChangedEvent(
                this, updated.getId(), "UPDATE_MENU_MESSAGES", currentUsername,
                "Updated category menu & products messages"));
        return BotConfigDto.fromEntity(updated);
    }

    public BotConfigDto updateNotificationGroups(
            com.botshop.bot.dto.NotificationGroupsRequest request, String currentUsername) {
        BotConfigEntity updated = runtimeManager.updateNotificationGroups(
                request.getOrderActionGroupChatId(),
                request.getSupplierStockGroupChatId(),
                request.getWalletGroupChatId(),
                request.getRenewalGroupChatId());
        eventPublisher.publishEvent(new BotConfigChangedEvent(
                this, updated.getId(), "UPDATE_NOTIFICATION_GROUPS", currentUsername,
                "Updated 4 Telegram notification groups"));
        return BotConfigDto.fromEntity(updated);
    }

    public void sendTestNotificationToGroup(Long chatId, String groupName) {
        if (chatId == null) {
            throw new BusinessException("Vui lòng nhập Chat ID nhóm cần kiểm tra");
        }
        String safeName = (groupName != null && !groupName.isBlank())
                ? groupName.replace("*", "").replace("_", " ").trim()
                : "Thông báo Admin";
        SendMessage msg = new SendMessage();
        msg.setChatId(String.valueOf(chatId));
        msg.setText("✅ *KẾT NỐI GROUP THÔNG BÁO THÀNH CÔNG!*\n\n"
                + "• *Kênh:* " + safeName + "\n"
                + "• *Chat ID:* `" + chatId + "`\n\n"
                + "_Bot đã sẵn sàng gửi thông báo tự động vào nhóm này!_");
        msg.setParseMode("Markdown");
        TelegramSendResult res = telegramGateway.sendMessage(msg);
        if (!res.isSuccess()) {
            throw new BusinessException("Không gửi được vào Chat ID " + chatId
                    + ": " + (res.getErrorMessage() != null ? res.getErrorMessage() : "Hãy chắc chắn đã thêm Bot vào Group và cấp quyền gửi tin nhắn!"));
        }
    }

    /**
     * Gửi bản nháp tới Admin Chat ID bằng chính parser của Telegram.
     * Đây mới là bước validate thật: khung xem trước dựng bằng CSS không dùng parser của Telegram
     * nên không thể phát hiện markdown hỏng.
     */
    public void sendWelcomePreview(String draft) {
        Long adminChatId = botConfig.getAdminChatId();
        if (adminChatId == null) {
            throw new BusinessException("Chưa cấu hình Admin Chat ID — không biết gửi thử cho ai");
        }

        String template = (draft != null && !draft.isBlank()) ? draft : MenuBotHandler.DEFAULT_WELCOME_TEMPLATE;

        SendMessage msg = new SendMessage();
        msg.setChatId(String.valueOf(adminChatId));
        msg.setText(menuBotHandler.renderWelcome(template, "Mạnh", "Phạm", "manh_demo"));
        msg.setParseMode("Markdown");
        msg.setReplyMarkup(menuBotHandler.buildWelcomeInlineKeyboard());

        TelegramSendResult result = telegramGateway.sendMessage(msg);
        if (!result.isSuccess()) {
            // errorMessage là apiResponse gốc, ví dụ: "Bad Request: can't parse entities: ..."
            throw new BusinessException("Telegram từ chối tin nhắn: " + result.getErrorMessage());
        }
    }

    public void disconnectBot(DisconnectBotRequest request, String currentUsername) {
        validateAdminStepUp(currentUsername, request.getAdminPassword(), "DISCONNECT_BOT");

        BotConfigEntity active = repository.findFirstByIsActiveTrue()
                .orElseThrow(() -> new BusinessException("No active bot configuration to disconnect"));

        Long activeId = active.getId();
        boolean cleanupOk = runtimeManager.disconnectActiveBot(activeId);
        eventPublisher.publishEvent(new BotConfigChangedEvent(this, activeId, "DISCONNECT", currentUsername, "Disconnected bot"));

        if (!cleanupOk) {
            throw new BusinessException("Bot disconnected locally, but failed to delete Webhook on Telegram server");
        }
    }

    @Transactional(readOnly = true)
    public SetupStatusDto getSetupStatus() {
        Optional<BotConfigEntity> activeBot = repository.findFirstByIsActiveTrue();
        boolean botConnected = activeBot.isPresent() && activeBot.get().getStatus() == BotStatus.RUNNING;
        boolean productsCreated = productRepository.count() > 0;
        boolean paymentConfigured = paymentConfigRepository.count() > 0;

        return SetupStatusDto.builder()
                .botConnected(botConnected)
                .productsCreated(productsCreated)
                .paymentConfigured(paymentConfigured)
                .botUsername(activeBot.map(BotConfigEntity::getBotUsername).orElse(null))
                .build();
    }

    private void validateWebhookUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new BusinessException("Webhook URL is required when mode is WEBHOOK");
        }
        try {
            URI uri = URI.create(url.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                throw new BusinessException("Webhook URL must use HTTPS protocol (found: " + uri.getScheme() + ")");
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                throw new BusinessException("Webhook URL must contain a valid host");
            }
        } catch (IllegalArgumentException e) {
            throw new BusinessException("Invalid Webhook URL format: " + e.getMessage());
        }
    }

    private void validateAdminStepUp(String username, String rawPassword, String action) {
        rateLimiter.checkAllowed(username);
        User admin = userRepository.findByUsername(username)
                .orElseThrow(() -> new BusinessException("Admin user not found"));
        if (!passwordEncoder.matches(rawPassword, admin.getPassword())) {
            rateLimiter.recordFailedAttempt(username);
            throw new BusinessException("Incorrect admin password confirmation");
        }
        rateLimiter.reset(username);
    }

    @SuppressWarnings("unchecked")
    private String verifyTelegramToken(String token) {
        try {
            SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
            requestFactory.setConnectTimeout(5000);
            requestFactory.setReadTimeout(10000);

            RestClient restClient = RestClient.builder()
                    .requestFactory(requestFactory)
                    .build();

            Map<String, Object> response = restClient.get()
                    .uri("https://api.telegram.org/bot" + token + "/getMe")
                    .retrieve()
                    .body(Map.class);

            if (response != null && Boolean.TRUE.equals(response.get("ok"))) {
                Map<String, Object> result = (Map<String, Object>) response.get("result");
                if (result != null && result.get("username") != null) {
                    return (String) result.get("username");
                }
            }
            throw new BusinessException("Invalid Telegram Bot Token");
        } catch (Exception e) {
            log.error("Telegram getMe verification failed: {}", e.getMessage());
            throw new BusinessException("Cannot verify bot token with Telegram: " + e.getMessage());
        }
    }
}
