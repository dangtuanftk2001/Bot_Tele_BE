package com.botshop.bot.service;

import com.botshop.bot.BotRuntimeManager;
import com.botshop.bot.dto.BotConfigDto;
import com.botshop.bot.dto.BotConfigSaveRequest;
import com.botshop.bot.dto.ConnectBotRequest;
import com.botshop.bot.dto.DisconnectBotRequest;
import com.botshop.bot.dto.MenuMessagesRequest;
import com.botshop.bot.entity.BotConfigEntity;
import com.botshop.bot.model.BotMode;
import com.botshop.bot.model.BotStatus;
import com.botshop.bot.model.TransitionResult;
import com.botshop.bot.repository.BotConfigRepository;
import com.botshop.common.exception.BusinessException;
import com.botshop.common.security.CryptoService;
import com.botshop.common.security.SensitiveActionRateLimiter;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.product.repository.ProductRepository;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BotConfigServiceTest {

    @Mock
    private BotConfigRepository repository;
    @Mock
    private BotRuntimeManager runtimeManager;
    @Mock
    private CryptoService cryptoService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private SensitiveActionRateLimiter rateLimiter;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private PaymentConfigRepository paymentConfigRepository;

    @InjectMocks
    private BotConfigService service;

    private User adminUser;
    private BotConfigEntity activeEntity;

    @BeforeEach
    void setUp() {
        adminUser = User.builder()
                .id(1L)
                .username("admin")
                .password("encoded_pass")
                .role(Role.ADMIN)
                .isActive(true)
                .build();

        activeEntity = BotConfigEntity.builder()
                .id(10L)
                .botUsername("test_bot")
                .botTokenEncrypted("enc_token_123")
                .maskedToken("1234...5678")
                .mode(BotMode.WEBHOOK)
                .webhookUrl("https://example.com/api/v1/telegram/webhook")
                .webhookSecretEncrypted("enc_secret_abc")
                .status(BotStatus.RUNNING)
                .isActive(true)
                .build();
    }

    private void mockAdminStepUpSuccess() {
        doNothing().when(rateLimiter).checkAllowed(anyString());
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
        when(passwordEncoder.matches("password123", "encoded_pass")).thenReturn(true);
    }

    @Test
    @DisplayName("1. Đổi secret nhưng không gửi webhookUrl -> Giữ nguyên webhookUrl cũ")
    void updateConfig_changeSecretWithoutUrl_preservesOldUrl() {
        mockAdminStepUpSuccess();
        when(repository.findFirstByIsActiveTrue()).thenReturn(Optional.of(activeEntity));
        when(cryptoService.encrypt("new_secret_123")).thenReturn("enc_new_secret");

        when(repository.save(any(BotConfigEntity.class))).thenAnswer(i -> {
            BotConfigEntity entity = i.getArgument(0);
            entity.setId(11L);
            return entity;
        });

        when(runtimeManager.startOrSwitchBot(any(BotConfigEntity.class)))
                .thenAnswer(i -> TransitionResult.ok(i.getArgument(0)));
        when(repository.findById(11L)).thenReturn(Optional.of(activeEntity));

        BotConfigSaveRequest request = new BotConfigSaveRequest();
        request.setMode(BotMode.WEBHOOK);
        request.setWebhookSecretToken("new_secret_123");
        request.setAdminPassword("password123");

        service.updateConfig(request, "admin");

        verify(repository).save(argThat(entity ->
                "https://example.com/api/v1/telegram/webhook".equals(entity.getWebhookUrl())
                && "enc_new_secret".equals(entity.getWebhookSecretEncrypted())
        ));
    }

    @Test
    @DisplayName("2. Kiểm tra validation URL Webhook -> Chặn URL http:// không an toàn")
    void updateConfig_invalidHttpUrl_throwsBusinessException() {
        mockAdminStepUpSuccess();
        when(repository.findFirstByIsActiveTrue()).thenReturn(Optional.of(activeEntity));

        BotConfigSaveRequest request = new BotConfigSaveRequest();
        request.setMode(BotMode.WEBHOOK);
        request.setWebhookUrl("http://insecure.example.com/webhook");
        request.setAdminPassword("password123");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                service.updateConfig(request, "admin")
        );
        assertTrue(ex.getMessage().contains("HTTPS protocol"));
    }

    @Test
    @DisplayName("3. Chặn gửi đồng thời secret mới và cờ clearWebhookSecret")
    void updateConfig_conflictingSecretOptions_throwsBusinessException() {
        mockAdminStepUpSuccess();
        when(repository.findFirstByIsActiveTrue()).thenReturn(Optional.of(activeEntity));

        BotConfigSaveRequest request = new BotConfigSaveRequest();
        request.setMode(BotMode.WEBHOOK);
        request.setWebhookSecretToken("secret123");
        request.setClearWebhookSecret(true);
        request.setAdminPassword("password123");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                service.updateConfig(request, "admin")
        );
        assertTrue(ex.getMessage().contains("Cannot both specify a new webhook secret and request to clear"));
    }

    @Test
    @DisplayName("4. Ngắt kết nối thất bại xoá Webhook từ xa -> Ném BusinessException thông báo cho Admin")
    void disconnectBot_remoteDeletionFails_throwsBusinessException() {
        mockAdminStepUpSuccess();
        when(repository.findFirstByIsActiveTrue()).thenReturn(Optional.of(activeEntity));
        when(runtimeManager.disconnectActiveBot(10L)).thenReturn(false);

        DisconnectBotRequest request = new DisconnectBotRequest();
        request.setAdminPassword("password123");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                service.disconnectBot(request, "admin")
        );
        assertTrue(ex.getMessage().contains("failed to delete Webhook on Telegram server"));
    }

    @Test
    @DisplayName("5. Cập nhật metadata mà không đổi mode/secret/URL -> Không tạo candidate mới, chỉ cập nhật RAM và DB")
    void updateMetadata_onlyUpdatesContactInfo() {
        mockAdminStepUpSuccess();
        when(repository.findFirstByIsActiveTrue()).thenReturn(Optional.of(activeEntity));

        BotConfigEntity updatedEntity = BotConfigEntity.builder()
                .id(10L)
                .botUsername("test_bot")
                .maskedToken("1234...5678")
                .mode(BotMode.WEBHOOK)
                .webhookUrl("https://example.com/api/v1/telegram/webhook")
                .adminChatId(999999L)
                .contactTelegram("@admin_support")
                .contactPhone("0912345678")
                .status(BotStatus.RUNNING)
                .isActive(true)
                .build();

        when(runtimeManager.updateMetadata(999999L, "@admin_support", "0912345678")).thenReturn(updatedEntity);

        BotConfigSaveRequest request = new BotConfigSaveRequest();
        request.setMode(BotMode.WEBHOOK);
        request.setWebhookUrl("https://example.com/api/v1/telegram/webhook");
        request.setAdminChatId(999999L);
        request.setContactTelegram("@admin_support");
        request.setContactPhone("0912345678");
        request.setAdminPassword("password123");

        BotConfigDto result = service.updateConfig(request, "admin");

        assertNotNull(result);
        assertEquals(999999L, result.getAdminChatId());
        assertEquals("@admin_support", result.getContactTelegram());
        verify(runtimeManager, never()).startOrSwitchBot(any());
        verify(runtimeManager).updateMetadata(999999L, "@admin_support", "0912345678");
    }

    @Test
    @DisplayName("6. Cập nhật tin nhắn menu danh mục & sản phẩm -> Không yêu cầu step-up password, trim và null khi rỗng")
    void updateMenuMessages_updatesWithoutStepUpPassword() {
        BotConfigEntity updatedEntity = BotConfigEntity.builder()
                .id(10L)
                .botUsername("test_bot")
                .maskedToken("1234...5678")
                .mode(BotMode.WEBHOOK)
                .categoryMenuMessage("Chọn danh mục bên dưới nhé 👇")
                .categoryProductsMessage(null)
                .status(BotStatus.RUNNING)
                .isActive(true)
                .build();

        when(runtimeManager.updateMenuMessages("Chọn danh mục bên dưới nhé 👇", null)).thenReturn(updatedEntity);

        MenuMessagesRequest request = new MenuMessagesRequest();
        request.setCategoryMenuMessage("  Chọn danh mục bên dưới nhé 👇  ");
        request.setCategoryProductsMessage("   ");

        BotConfigDto result = service.updateMenuMessages(request, "admin");

        assertNotNull(result);
        assertEquals("Chọn danh mục bên dưới nhé 👇", result.getCategoryMenuMessage());
        assertNull(result.getCategoryProductsMessage());
        verify(runtimeManager).updateMenuMessages("Chọn danh mục bên dưới nhé 👇", null);
        verifyNoInteractions(passwordEncoder);
    }
}
