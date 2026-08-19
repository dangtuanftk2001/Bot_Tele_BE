package com.botshop.payment;

import com.botshop.common.exception.BusinessException;
import com.botshop.common.exception.ResourceNotFoundException;
import com.botshop.common.security.SensitiveActionRateLimiter;
import com.botshop.payment.dto.PaymentConfigDto;
import com.botshop.payment.dto.PaymentConfigSaveRequest;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.payment.service.PaymentConfigService;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentConfigSecurityTest {

    @Mock
    private PaymentConfigRepository paymentConfigRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Spy
    private SensitiveActionRateLimiter rateLimiter = new SensitiveActionRateLimiter();

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private PaymentConfigService paymentConfigService;

    private User adminUser;
    private PaymentConfig defaultConfig;

    @BeforeEach
    void setUp() {
        adminUser = new User();
        adminUser.setId(1L);
        adminUser.setUsername("admin");
        adminUser.setPassword("encodedPassword123");
        adminUser.setRole(Role.ADMIN);
        adminUser.setIsActive(true);

        defaultConfig = PaymentConfig.builder()
                .id(1L)
                .bankName("MBBank")
                .accountNumber("0123456789")
                .accountHolder("NGUYEN VAN A")
                .bankCode("MB")
                .isActive(true)
                .isDefault(true)
                .webhookProvider("SEPAY")
                .webhookApiKey("secretApiKey123")
                .webhookSecret("secretWebhookSecret123")
                .paymentTimeoutMinutes(15)
                .bankFeeType("FIXED")
                .bankFeeAmount(BigDecimal.ZERO)
                .build();
    }

    @Test
    void createConfig_whenSendingIsDefaultTrue_shouldReject() {
        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setBankName("MBBank");
        req.setAccountNumber("123");
        req.setAccountHolder("A");
        req.setRequestedIsDefault(true);
        req.setAdminPassword("correctPassword");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.createConfig(req, "admin"));
        assertTrue(ex.getMessage().contains("Không thể thay đổi cấu hình mặc định"));
    }

    @Test
    void createConfig_whenSendingIsDefaultFalse_shouldReject() {
        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setBankName("MBBank");
        req.setAccountNumber("123");
        req.setAccountHolder("A");
        req.setRequestedIsDefault(false);
        req.setAdminPassword("correctPassword");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.createConfig(req, "admin"));
        assertTrue(ex.getMessage().contains("Không thể thay đổi cấu hình mặc định"));
    }

    @Test
    void createConfig_whenFirstConfigWithoutIsDefault_shouldEnforceDefaultAndActive() {
        when(paymentConfigRepository.count()).thenReturn(0L);
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
        when(passwordEncoder.matches("correctPassword", "encodedPassword123")).thenReturn(true);
        when(paymentConfigRepository.saveAndFlush(any(PaymentConfig.class))).thenAnswer(invocation -> {
            PaymentConfig p = invocation.getArgument(0);
            p.setId(10L);
            return p;
        });

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setBankName("Techcombank");
        req.setAccountNumber("999999999");
        req.setAccountHolder("TRAN VAN B");
        req.setAdminPassword("correctPassword");

        PaymentConfigDto result = paymentConfigService.createConfig(req, "admin");

        assertNotNull(result);
        assertTrue(result.getIsDefault());
        assertTrue(result.getIsActive());
        verify(paymentConfigRepository).saveAndFlush(argThat(PaymentConfig::getIsDefault));
    }

    @Test
    void createConfig_whenExistingConfigsHaveNoDefault_shouldReject() {
        when(paymentConfigRepository.count()).thenReturn(2L);
        when(paymentConfigRepository.findByIsDefaultTrue()).thenReturn(Optional.empty());

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setBankName("Techcombank");
        req.setAccountNumber("999999999");
        req.setAccountHolder("TRAN VAN B");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.createConfig(req, "admin"));
        assertTrue(ex.getMessage().contains("chưa có cấu hình mặc định"));
    }

    @Test
    void createConfig_whenLacksRequiredBankFields_shouldThrowBusinessException() {
        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setBankName("MBBank");
        req.setAccountNumber("   ");
        req.setAccountHolder("A");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.createConfig(req, "admin"));
        assertTrue(ex.getMessage().contains("bắt buộc khi tạo cấu hình mới"));
    }

    @Test
    void createConfig_shouldAlwaysRequireStepUpPassword() {
        when(paymentConfigRepository.count()).thenReturn(0L);

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setBankName("MBBank");
        req.setAccountNumber("123456");
        req.setAccountHolder("A");
        req.setAdminPassword(null);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.createConfig(req, "admin"));
        assertTrue(ex.getMessage().contains("Vui lòng nhập mật khẩu tài khoản Admin"));
    }

    @Test
    void updateConfig_whenSendingRequestedIsDefault_shouldThrowBusinessException() {
        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setRequestedIsDefault(true);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Không thể thay đổi cấu hình mặc định qua endpoint này"));
    }

    @Test
    void updateConfig_whenBlankingOutAccountNumber_shouldThrowBusinessException() {
        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setAccountNumber("   ");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Số tài khoản không được để trống"));
    }

    @Test
    void updateConfig_whenBlankingOutBankName_shouldThrowBusinessException() {
        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setBankName("");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Tên ngân hàng không được để trống"));
    }

    @Test
    void updateConfig_whenChangingAccountNumberWithoutPassword_shouldThrowBusinessException() {
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setAccountNumber("999999999");
        req.setAdminPassword(null);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Vui lòng nhập mật khẩu tài khoản Admin"));
    }

    @Test
    void updateConfig_whenChangingBankCodeWithoutPassword_shouldThrowBusinessException() {
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setBankCode("VCB");
        req.setAdminPassword(null);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Vui lòng nhập mật khẩu"));
    }

    @Test
    void updateConfig_whenChangingProviderBankAccIdWithoutPassword_shouldThrowBusinessException() {
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setProviderBankAccId("acc_999");
        req.setAdminPassword(null);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Vui lòng nhập mật khẩu"));
    }

    @Test
    void updateConfig_whenChangingWebhookSecretWithoutPassword_shouldThrowBusinessException() {
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setWebhookSecret("newSecret123");
        req.setAdminPassword(null);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Vui lòng nhập mật khẩu"));
    }

    @Test
    void updateConfig_whenInactivatingDefaultConfig_shouldThrowBusinessException() {
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setIsActive(false);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Không thể tắt cấu hình thanh toán đang là mặc định"));
    }

    @Test
    void updateConfig_whenOnlyChangingTimeoutOrGuide_shouldSaveWithoutPassword() {
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));
        when(paymentConfigRepository.saveAndFlush(any(PaymentConfig.class))).thenAnswer(i -> i.getArgument(0));

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setPaymentTimeoutMinutes(30);
        req.setGuideContent("Huong dan thanh toan moi");
        req.setAdminPassword(null);

        PaymentConfigDto result = paymentConfigService.updateConfig(1L, req, "admin");

        assertNotNull(result);
        assertEquals(30, result.getPaymentTimeoutMinutes());
        assertEquals("Huong dan thanh toan moi", result.getGuideContent());
        verify(userRepository, never()).findByUsername(any());
    }

    @Test
    void updateConfig_whenSecretIsNull_shouldKeepExistingSecret() {
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));
        when(paymentConfigRepository.saveAndFlush(any(PaymentConfig.class))).thenAnswer(i -> i.getArgument(0));

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setWebhookApiKey(null);
        req.setWebhookSecret(null);

        PaymentConfigDto result = paymentConfigService.updateConfig(1L, req, "admin");

        assertNotNull(result);
        assertEquals("secretApiKey123", defaultConfig.getWebhookApiKey());
        assertEquals("secretWebhookSecret123", defaultConfig.getWebhookSecret());
    }

    @Test
    void updateConfig_whenClearSecretFlagIsTrue_shouldEraseSecret() {
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
        when(passwordEncoder.matches("correctPassword", "encodedPassword123")).thenReturn(true);
        when(paymentConfigRepository.saveAndFlush(any(PaymentConfig.class))).thenAnswer(i -> i.getArgument(0));

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setClearWebhookApiKey(true);
        req.setClearWebhookSecret(true);
        req.setAdminPassword("correctPassword");

        PaymentConfigDto result = paymentConfigService.updateConfig(1L, req, "admin");

        assertNotNull(result);
        assertNull(defaultConfig.getWebhookApiKey());
        assertNull(defaultConfig.getWebhookSecret());
        assertFalse(result.getIsWebhookApiKeyConfigured());
        assertFalse(result.getIsWebhookSecretConfigured());
    }

    @Test
    void updateConfig_whenConflictingSecretAndClearFlag_shouldThrowBusinessException() {
        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setWebhookApiKey("newApiKey");
        req.setClearWebhookApiKey(true);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Không thể vừa cập nhật vừa xóa Webhook API Key"));
    }

    @Test
    void updateConfig_whenIdNotExists_shouldThrow404() {
        when(paymentConfigRepository.findById(999L)).thenReturn(Optional.empty());

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        assertThrows(ResourceNotFoundException.class, () ->
                paymentConfigService.updateConfig(999L, req, "admin"));
    }

    @Test
    void updateConfig_whenPasswordIsWrong_shouldNotModifyAnyField() {
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
        when(passwordEncoder.matches("wrongPassword", "encodedPassword123")).thenReturn(false);

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setAccountNumber("999999999");
        req.setAdminPassword("wrongPassword");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Không thể xác thực tài khoản quản trị viên"));
        verify(paymentConfigRepository, never()).saveAndFlush(any());
        assertEquals("0123456789", defaultConfig.getAccountNumber());
    }

    @Test
    void getAllConfigs_shouldNeverExposeWebhookSecretOrApiKeyInResponseDto() {
        when(paymentConfigRepository.findAll()).thenReturn(List.of(defaultConfig));

        List<PaymentConfigDto> configs = paymentConfigService.getAllConfigs();

        assertEquals(1, configs.size());
        PaymentConfigDto dto = configs.get(0);
        assertTrue(dto.getIsWebhookApiKeyConfigured());
        assertTrue(dto.getIsWebhookSecretConfigured());
    }

    @Test
    void updateConfig_whenUserIsInactiveOrNonAdmin_shouldThrowBusinessException() {
        adminUser.setIsActive(false);
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setAccountNumber("999999999");
        req.setAdminPassword("correctPassword");

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.updateConfig(1L, req, "admin"));
        assertTrue(ex.getMessage().contains("Không thể xác thực tài khoản quản trị viên"));
    }

    @Test
    void updateConfig_whenValuesDifferOnlyByWhitespace_shouldNormalizeAndDetectCorrectly() {
        when(paymentConfigRepository.findById(1L)).thenReturn(Optional.of(defaultConfig));
        when(paymentConfigRepository.saveAndFlush(any(PaymentConfig.class))).thenAnswer(i -> i.getArgument(0));

        PaymentConfigSaveRequest req = new PaymentConfigSaveRequest();
        req.setBankName("  MBBank  ");
        req.setAccountNumber(" 0123456789 ");
        req.setAccountHolder(" NGUYEN VAN A ");
        req.setAdminPassword(null);

        PaymentConfigDto result = paymentConfigService.updateConfig(1L, req, "admin");

        assertNotNull(result);
        assertEquals("MBBank", defaultConfig.getBankName());
        assertEquals("0123456789", defaultConfig.getAccountNumber());
        assertEquals("NGUYEN VAN A", defaultConfig.getAccountHolder());
    }

    @Test
    void makeDefault_whenPasswordIsWrong_shouldNotChangeDefault() {
        PaymentConfig secondaryConfig = PaymentConfig.builder()
                .id(2L)
                .bankName("VCB")
                .accountNumber("987654321")
                .accountHolder("LE VAN C")
                .isDefault(false)
                .isActive(true)
                .build();

        when(paymentConfigRepository.findById(2L)).thenReturn(Optional.of(secondaryConfig));
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
        when(passwordEncoder.matches("wrongPass", "encodedPassword123")).thenReturn(false);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.makeDefault(2L, "wrongPass", "admin"));

        assertTrue(ex.getMessage().contains("Không thể xác thực tài khoản quản trị viên"));
        assertFalse(secondaryConfig.getIsDefault());
    }

    @Test
    void makeDefault_whenConcurrentRaceCondition_shouldHandleSpecificSingleDefaultConstraint() {
        PaymentConfig secondaryConfig = PaymentConfig.builder()
                .id(2L)
                .bankName("VCB")
                .accountNumber("987654321")
                .accountHolder("LE VAN C")
                .isDefault(false)
                .isActive(true)
                .build();

        when(paymentConfigRepository.findById(2L)).thenReturn(Optional.of(secondaryConfig));
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(adminUser));
        when(passwordEncoder.matches("correctPassword", "encodedPassword123")).thenReturn(true);
        when(paymentConfigRepository.findDefaultForUpdate()).thenReturn(Optional.of(defaultConfig));

        ConstraintViolationException cve = new ConstraintViolationException(
                "Duplicate entry for key 'uk_payment_config_single_default'",
                new SQLException("Duplicate entry"),
                "uk_payment_config_single_default"
        );
        DataIntegrityViolationException dive = new DataIntegrityViolationException("Constraint violation", cve);

        when(paymentConfigRepository.saveAndFlush(any(PaymentConfig.class))).thenThrow(dive);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                paymentConfigService.makeDefault(2L, "correctPassword", "admin"));

        assertTrue(ex.getMessage().contains("Đã có thao tác chuyển cấu hình mặc định khác xảy ra đồng thời"));
    }
}
