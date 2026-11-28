package com.botshop.bot.dto;

import com.botshop.bot.entity.BotConfigEntity;
import com.botshop.bot.model.BotMode;
import com.botshop.bot.model.BotStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BotConfigDto {
    private Long id;
    private String botUsername;
    private String maskedToken;
    private BotMode mode;
    private String webhookUrl;
    private Long adminChatId;
    private Long orderActionGroupChatId;
    private Long supplierStockGroupChatId;
    private Long walletGroupChatId;
    private Long renewalGroupChatId;
    private String contactTelegram;
    private String contactPhone;
    private String welcomeMessage;
    private String categoryMenuMessage;
    private String categoryProductsMessage;
    private BotStatus status;
    private boolean isActive;
    private String errorMessage;
    private LocalDateTime updatedAt;

    public static BotConfigDto fromEntity(BotConfigEntity entity) {
        if (entity == null) return null;
        return BotConfigDto.builder()
                .id(entity.getId())
                .botUsername(entity.getBotUsername())
                .maskedToken(entity.getMaskedToken())
                .mode(entity.getMode())
                .webhookUrl(entity.getWebhookUrl())
                .adminChatId(entity.getAdminChatId())
                .orderActionGroupChatId(entity.getOrderActionGroupChatId())
                .supplierStockGroupChatId(entity.getSupplierStockGroupChatId())
                .walletGroupChatId(entity.getWalletGroupChatId())
                .renewalGroupChatId(entity.getRenewalGroupChatId())
                .contactTelegram(entity.getContactTelegram())
                .contactPhone(entity.getContactPhone())
                .welcomeMessage(entity.getWelcomeMessage())
                .categoryMenuMessage(entity.getCategoryMenuMessage())
                .categoryProductsMessage(entity.getCategoryProductsMessage())
                .status(entity.getStatus())
                .isActive(entity.isActive())
                .errorMessage(entity.getErrorMessage())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }
}
