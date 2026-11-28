package com.botshop.bot;

import com.botshop.bot.entity.BotConfigEntity;
import com.botshop.bot.model.ActiveBotConfigSnapshot;
import com.botshop.bot.model.BotMode;
import com.botshop.bot.repository.BotConfigRepository;
import com.botshop.user.Role;
import com.botshop.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicReference;

@Component
@RequiredArgsConstructor
public class BotConfig {

    private final AtomicReference<ActiveBotConfigSnapshot> snapshotRef = new AtomicReference<>(null);
    private final UserRepository userRepository;
    private final BotConfigRepository botConfigRepository;

    public ActiveBotConfigSnapshot getSnapshot() {
        return snapshotRef.get();
    }

    public void updateSnapshot(ActiveBotConfigSnapshot newSnapshot) {
        snapshotRef.set(newSnapshot);
    }

    public void clearSnapshot() {
        snapshotRef.set(null);
    }

    public String getUsername() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null && snap.getBotUsername() != null) {
            return snap.getBotUsername();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getBotUsername)
                .orElse(null);
    }

    public Long getAdminChatId() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null && snap.getAdminChatId() != null) {
            return snap.getAdminChatId();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getAdminChatId)
                .orElse(null);
    }

    /** Group 1: Đơn cần xử lý (đơn thủ công + đơn bị lỗi). Fallback về adminChatId nếu chưa cấu hình riêng. */
    public Long getOrderActionGroupChatId() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null) {
            return snap.getOrderActionGroupChatId();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getOrderActionGroupChatId)
                .orElse(null);
    }

    public Long resolveOrderActionChatId() {
        Long groupId = getOrderActionGroupChatId();
        return groupId != null ? groupId : getAdminChatId();
    }

    /** Group 2: Sản phẩm có hàng mới / về thêm ở các nguồn API (kể cả SP chưa bán). */
    public Long getSupplierStockGroupChatId() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null) {
            return snap.getSupplierStockGroupChatId();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getSupplierStockGroupChatId)
                .orElse(null);
    }

    /** Group 3: Biến động tiền / Ví (nạp tiền, trừ tiền, hoàn tiền, điều chỉnh). */
    public Long getWalletGroupChatId() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null) {
            return snap.getWalletGroupChatId();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getWalletGroupChatId)
                .orElse(null);
    }

    /** Group 4: Đơn hàng cần gia hạn / sắp hết hạn. */
    public Long getRenewalGroupChatId() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null) {
            return snap.getRenewalGroupChatId();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getRenewalGroupChatId)
                .orElse(null);
    }

    public boolean isConfiguredAdminGroup(Long chatId) {
        if (chatId == null) return false;
        return java.util.Objects.equals(getAdminChatId(), chatId)
                || java.util.Objects.equals(getOrderActionGroupChatId(), chatId)
                || java.util.Objects.equals(getSupplierStockGroupChatId(), chatId)
                || java.util.Objects.equals(getWalletGroupChatId(), chatId)
                || java.util.Objects.equals(getRenewalGroupChatId(), chatId);
    }

    public String getContactTelegram() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null && snap.getContactTelegram() != null) {
            return snap.getContactTelegram();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getContactTelegram)
                .orElse(null);
    }

    public String getContactPhone() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null && snap.getContactPhone() != null) {
            return snap.getContactPhone();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getContactPhone)
                .orElse(null);
    }

    public String getWelcomeMessage() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null && snap.getWelcomeMessage() != null) {
            return snap.getWelcomeMessage();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getWelcomeMessage)
                .orElse(null);
    }

    public String getCategoryMenuMessage() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null) {
            return snap.getCategoryMenuMessage();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getCategoryMenuMessage)
                .orElse(null);
    }

    public String getCategoryProductsMessage() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        if (snap != null) {
            return snap.getCategoryProductsMessage();
        }
        return botConfigRepository.findFirstByIsActiveTrue()
                .map(BotConfigEntity::getCategoryProductsMessage)
                .orElse(null);
    }

    public boolean isWebhookEnabled() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        return snap != null && snap.getMode() == BotMode.WEBHOOK;
    }

    public String getWebhookSecretToken() {
        ActiveBotConfigSnapshot snap = snapshotRef.get();
        return snap != null ? snap.getWebhookSecretPlain() : null;
    }

    public boolean isAdminUser(Long telegramUserId) {
        if (telegramUserId == null) return false;
        Long adminChat = getAdminChatId();
        if (adminChat != null && adminChat.equals(telegramUserId)) {
            return true;
        }
        return userRepository.existsByRoleAndTelegramChatIdAndIsActiveTrue(Role.ADMIN, String.valueOf(telegramUserId));
    }
}
