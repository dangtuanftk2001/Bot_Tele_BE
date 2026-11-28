package com.botshop.bot.entity;

import com.botshop.bot.model.BotMode;
import com.botshop.bot.model.BotStatus;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

@Entity
@Table(name = "bot_config")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BotConfigEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "bot_token_encrypted", nullable = false)
    private String botTokenEncrypted;

    @Column(name = "bot_username", nullable = false, length = 100)
    private String botUsername;

    @Column(name = "masked_token", nullable = false, length = 50)
    private String maskedToken;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "mode", nullable = false, length = 20)
    private BotMode mode;

    @Column(name = "webhook_url")
    private String webhookUrl;

    @Column(name = "webhook_secret_encrypted", length = 500)
    private String webhookSecretEncrypted;

    @Column(name = "admin_chat_id")
    private Long adminChatId;

    /** Group 1: Đơn cần xử lý (đơn thủ công mới + đơn bị lỗi cần can thiệp). */
    @Column(name = "order_action_group_chat_id")
    private Long orderActionGroupChatId;

    /** Group 2: Sản phẩm có hàng mới / về thêm hàng ở tất cả nguồn API (kể cả SP chưa bán). */
    @Column(name = "supplier_stock_group_chat_id")
    private Long supplierStockGroupChatId;

    /** Group 3: Biến động tiền / Ví (nạp tiền, trừ tiền, hoàn tiền, điều chỉnh). */
    @Column(name = "wallet_group_chat_id")
    private Long walletGroupChatId;

    /** Group 4: Đơn hàng cần gia hạn / sắp hết hạn (ChatGPT Plus/Business & SP có thời hạn). */
    @Column(name = "renewal_group_chat_id")
    private Long renewalGroupChatId;

    @Column(name = "contact_telegram", length = 100)
    private String contactTelegram;

    @Column(name = "contact_phone", length = 50)
    private String contactPhone;

    /** Lời chào /start do Admin tự soạn. NULL = dùng template mặc định trong MenuBotHandler. */
    @Column(name = "welcome_message", columnDefinition = "TEXT")
    private String welcomeMessage;

    /** Tin nhắn hiển thị khi bấm "Xem sản phẩm" (/menu). NULL = dùng mặc định trong ProductBotHandler. */
    @Column(name = "category_menu_message", columnDefinition = "TEXT")
    private String categoryMenuMessage;

    /** Tin nhắn hiển thị khi chọn 1 danh mục sản phẩm. NULL = dùng mặc định trong ProductBotHandler. */
    @Column(name = "category_products_message", columnDefinition = "TEXT")
    private String categoryProductsMessage;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private BotStatus status = BotStatus.DISCONNECTED;

    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private boolean isActive = false;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
