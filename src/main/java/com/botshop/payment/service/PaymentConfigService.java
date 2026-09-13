package com.botshop.payment.service;

import com.botshop.common.exception.BusinessException;
import com.botshop.common.exception.ResourceNotFoundException;
import com.botshop.common.security.SensitiveActionRateLimiter;
import com.botshop.payment.dto.PaymentConfigDto;
import com.botshop.payment.dto.PaymentConfigSaveRequest;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.event.PaymentConfigChangedEvent;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@Service
public class PaymentConfigService {
    private final PaymentConfigRepository repository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SensitiveActionRateLimiter rateLimiter;
    private final ApplicationEventPublisher eventPublisher;

    public PaymentConfigService(
            PaymentConfigRepository repository,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            SensitiveActionRateLimiter rateLimiter,
            ApplicationEventPublisher eventPublisher
    ) {
        this.repository = repository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.eventPublisher = eventPublisher;
    }

    public List<PaymentConfigDto> getAllConfigs() {
        return repository.findAll().stream()
                .map(PaymentConfigDto::fromEntity)
                .collect(Collectors.toList());
    }

    @Transactional
    public PaymentConfigDto createConfig(PaymentConfigSaveRequest request, String currentUsername) {
        rejectDefaultMutation(request);
        validateSecretOperations(request);
        validateNewConfig(request);
        assertDefaultInvariantBeforeCreate();

        boolean isFirstConfig = repository.count() == 0;

        List<String> sensitiveFields = new ArrayList<>();
        sensitiveFields.add("CREATE_CONFIG");
        if (isFirstConfig) {
            sensitiveFields.add("isDefault");
        }

        verifyStepUpPassword(request.getAdminPassword(), currentUsername, null, sensitiveFields);

        PaymentConfig config = new PaymentConfig();
        applyFields(config, request);

        // Invariant: First config is ALWAYS active & default
        if (isFirstConfig) {
            config.setIsDefault(true);
            config.setIsActive(true);
        } else {
            config.setIsDefault(false);
        }

        validatePersistableConfig(config);

        try {
            PaymentConfig saved = repository.saveAndFlush(config);
            eventPublisher.publishEvent(new PaymentConfigChangedEvent(
                    currentUsername, saved.getId(), List.copyOf(sensitiveFields)
            ));
            return PaymentConfigDto.fromEntity(saved);
        } catch (DataIntegrityViolationException ex) {
            if (isSingleDefaultConstraintViolation(ex)) {
                log.error("Conflict creating default payment config concurrently", ex);
                throw new BusinessException("Đã có cấu hình mặc định khác được khởi tạo đồng thời. Vui lòng làm mới trang.");
            }
            throw ex;
        }
    }

    @Transactional
    public PaymentConfigDto updateConfig(Long id, PaymentConfigSaveRequest request, String currentUsername) {
        rejectDefaultMutation(request);
        validateSecretOperations(request);
        validateRequiredBankFieldsWhenProvided(request);

        PaymentConfig target = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payment config not found with id: " + id));

        validateDefaultInvariant(target, request);

        String bankName = normalize(request.getBankName());
        String accountNumber = normalize(request.getAccountNumber());
        String accountHolder = normalize(request.getAccountHolder());
        String bankCode = normalize(request.getBankCode());
        String webhookProvider = normalize(request.getWebhookProvider());
        String providerBankAccId = normalize(request.getProviderBankAccId());
        String webhookApiKey = normalize(request.getWebhookApiKey());
        String webhookSecret = normalize(request.getWebhookSecret());

        List<String> changedSensitiveFields = detectSensitiveChanges(
                target, bankName, accountNumber, accountHolder, bankCode,
                webhookProvider, providerBankAccId, webhookApiKey, webhookSecret,
                request.getClearWebhookApiKey(), request.getClearWebhookSecret(),
                request.getIsActive()
        );

        if (!changedSensitiveFields.isEmpty()) {
            verifyStepUpPassword(request.getAdminPassword(), currentUsername, target.getId(), changedSensitiveFields);
        }

        applyFields(target, request);
        validatePersistableConfig(target);

        PaymentConfig saved = repository.saveAndFlush(target);

        if (!changedSensitiveFields.isEmpty()) {
            eventPublisher.publishEvent(new PaymentConfigChangedEvent(
                    currentUsername, saved.getId(), List.copyOf(changedSensitiveFields)
            ));
        }

        return PaymentConfigDto.fromEntity(saved);
    }

    @Transactional
    public PaymentConfigDto makeDefault(Long id, String adminPassword, String currentUsername) {
        PaymentConfig target = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payment config not found with id: " + id));

        if (Boolean.TRUE.equals(target.getIsDefault()) && Boolean.TRUE.equals(target.getIsActive())) {
            return PaymentConfigDto.fromEntity(target);
        }

        verifyStepUpPassword(adminPassword, currentUsername, target.getId(), List.of("makeDefault"));

        try {
            repository.findDefaultForUpdate().ifPresent(old -> {
                old.setIsDefault(false);
                repository.saveAndFlush(old);
            });

            target.setIsDefault(true);
            target.setIsActive(true);
            validatePersistableConfig(target);

            PaymentConfig saved = repository.saveAndFlush(target);

            eventPublisher.publishEvent(new PaymentConfigChangedEvent(
                    currentUsername, saved.getId(), List.of("makeDefault")
            ));

            return PaymentConfigDto.fromEntity(saved);
        } catch (DataIntegrityViolationException ex) {
            if (isSingleDefaultConstraintViolation(ex)) {
                log.error("Race condition on makeDefault", ex);
                throw new BusinessException("Đã có thao tác chuyển cấu hình mặc định khác xảy ra đồng thời. Vui lòng làm mới trang.");
            }
            throw ex;
        }
    }

    private void assertDefaultInvariantBeforeCreate() {
        long totalConfigs = repository.count();
        if (totalConfigs > 0 && repository.findByIsDefaultTrue().isEmpty()) {
            throw new BusinessException("Hệ thống đang có cấu hình thanh toán nhưng chưa có cấu hình mặc định. Vui lòng kiểm tra và khắc phục dữ liệu trước.");
        }
    }

    private void verifyStepUpPassword(String adminPassword, String currentUsername, Long targetId, List<String> fields) {
        rateLimiter.checkAllowed(currentUsername);

        if (adminPassword == null || adminPassword.trim().isEmpty()) {
            log.warn("PAYMENT_CONFIG_SENSITIVE_UPDATE_REJECTED actor={} configId={} changedFields={} reason=MISSING_STEP_UP_PASSWORD",
                    currentUsername, targetId, fields);
            throw new BusinessException("Vui lòng nhập mật khẩu tài khoản Admin để xác nhận thao tác cấu hình thanh toán nhạy cảm!");
        }

        User currentUser = userRepository.findByUsername(currentUsername).orElse(null);
        boolean isValidAdmin = currentUser != null 
                && Boolean.TRUE.equals(currentUser.getIsActive())
                && currentUser.getRole() == com.botshop.user.Role.ADMIN
                && passwordEncoder.matches(adminPassword, currentUser.getPassword());

        if (!isValidAdmin) {
            rateLimiter.recordFailedAttempt(currentUsername);
            log.warn("PAYMENT_CONFIG_SENSITIVE_UPDATE_FAILED actor={} configId={} changedFields={} reason=INVALID_CREDENTIALS",
                    currentUsername, targetId, fields);
            throw new BusinessException("Không thể xác thực tài khoản quản trị viên. Vui lòng kiểm tra lại mật khẩu!");
        }

        rateLimiter.reset(currentUsername);
    }

    private void applyFields(PaymentConfig target, PaymentConfigSaveRequest request) {
        String bankName = normalize(request.getBankName());
        String accountNumber = normalize(request.getAccountNumber());
        String accountHolder = normalize(request.getAccountHolder());
        String bankCode = normalize(request.getBankCode());
        String webhookProvider = normalize(request.getWebhookProvider());
        String providerBankAccId = normalize(request.getProviderBankAccId());
        String webhookApiKey = normalize(request.getWebhookApiKey());
        String webhookSecret = normalize(request.getWebhookSecret());

        if (bankName != null) target.setBankName(bankName);
        if (accountNumber != null) target.setAccountNumber(accountNumber);
        if (accountHolder != null) target.setAccountHolder(accountHolder);
        if (bankCode != null) target.setBankCode(bankCode);
        if (request.getIsActive() != null) target.setIsActive(request.getIsActive());
        if (webhookProvider != null) target.setWebhookProvider(webhookProvider);
        if (providerBankAccId != null) target.setProviderBankAccId(providerBankAccId);
        if (request.getPaymentTimeoutMinutes() != null) target.setPaymentTimeoutMinutes(request.getPaymentTimeoutMinutes());
        if (request.getBankFeeType() != null) target.setBankFeeType(request.getBankFeeType());
        if (request.getBankFeeAmount() != null) target.setBankFeeAmount(request.getBankFeeAmount());
        if (request.getMaxPendingOrdersPerCustomer() != null) target.setMaxPendingOrdersPerCustomer(request.getMaxPendingOrdersPerCustomer());
        if (request.getGuideContent() != null) target.setGuideContent(request.getGuideContent());

        if (Boolean.TRUE.equals(request.getClearWebhookApiKey())) {
            target.setWebhookApiKey(null);
        } else if (webhookApiKey != null && !webhookApiKey.isEmpty()) {
            target.setWebhookApiKey(webhookApiKey);
        }

        if (Boolean.TRUE.equals(request.getClearWebhookSecret())) {
            target.setWebhookSecret(null);
        } else if (webhookSecret != null && !webhookSecret.isEmpty()) {
            target.setWebhookSecret(webhookSecret);
        }

        if (target.getIsActive() == null) target.setIsActive(true);
        if (target.getIsDefault() == null) target.setIsDefault(false);
        if (target.getPaymentTimeoutMinutes() == null) target.setPaymentTimeoutMinutes(15);
        if (target.getWebhookProvider() == null) target.setWebhookProvider("NONE");
        if (target.getBankFeeType() == null || target.getBankFeeType().isEmpty()) target.setBankFeeType("FIXED");
        if (target.getBankFeeAmount() == null) target.setBankFeeAmount(BigDecimal.ZERO);
        if (target.getMaxPendingOrdersPerCustomer() == null) target.setMaxPendingOrdersPerCustomer(0);
    }

    private void rejectDefaultMutation(PaymentConfigSaveRequest request) {
        if (request.getRequestedIsDefault() != null) {
            throw new BusinessException("Không thể thay đổi cấu hình mặc định qua endpoint này. Vui lòng sử dụng chức năng chuyển mặc định (/make-default).");
        }
    }

    private void validateRequiredBankFieldsWhenProvided(PaymentConfigSaveRequest request) {
        rejectBlankIfProvided("Tên ngân hàng", request.getBankName());
        rejectBlankIfProvided("Số tài khoản", request.getAccountNumber());
        rejectBlankIfProvided("Tên chủ tài khoản", request.getAccountHolder());
    }

    private void rejectBlankIfProvided(String fieldName, String value) {
        if (value != null && value.trim().isEmpty()) {
            throw new BusinessException(fieldName + " không được để trống!");
        }
    }

    private void validatePersistableConfig(PaymentConfig config) {
        if (!hasText(config.getBankName()) || !hasText(config.getAccountNumber()) || !hasText(config.getAccountHolder())) {
            throw new BusinessException("Cấu hình thanh toán thiếu thông tin ngân hàng bắt buộc (Tên ngân hàng, Số tài khoản, Chủ tài khoản)!");
        }
    }

    private void validateDefaultInvariant(PaymentConfig target, PaymentConfigSaveRequest request) {
        if (Boolean.TRUE.equals(target.getIsDefault()) && Boolean.FALSE.equals(request.getIsActive())) {
            throw new BusinessException("Không thể tắt cấu hình thanh toán đang là mặc định! Vui lòng chuyển cấu hình mặc định sang tài khoản khác trước.");
        }
    }

    private void validateNewConfig(PaymentConfigSaveRequest request) {
        if (!hasText(request.getBankName()) || !hasText(request.getAccountNumber()) || !hasText(request.getAccountHolder())) {
            throw new BusinessException("Tên ngân hàng, số tài khoản và tên chủ tài khoản là bắt buộc khi tạo cấu hình mới!");
        }
    }

    private void validateSecretOperations(PaymentConfigSaveRequest request) {
        if (Boolean.TRUE.equals(request.getClearWebhookApiKey()) && hasText(request.getWebhookApiKey())) {
            throw new BusinessException("Không thể vừa cập nhật vừa xóa Webhook API Key trong cùng một yêu cầu!");
        }
        if (Boolean.TRUE.equals(request.getClearWebhookSecret()) && hasText(request.getWebhookSecret())) {
            throw new BusinessException("Không thể vừa cập nhật vừa xóa Webhook Secret trong cùng một yêu cầu!");
        }
    }

    private boolean isSingleDefaultConstraintViolation(DataIntegrityViolationException ex) {
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof org.hibernate.exception.ConstraintViolationException cve) {
                if ("uk_payment_config_single_default".equalsIgnoreCase(cve.getConstraintName())) {
                    return true;
                }
            }
            String message = cause.getMessage();
            if (message != null && message.contains("uk_payment_config_single_default")) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private List<String> detectSensitiveChanges(
            PaymentConfig target, String bankName, String accountNumber, String accountHolder, String bankCode,
            String webhookProvider, String providerBankAccId, String webhookApiKey, String webhookSecret,
            Boolean clearApiKey, Boolean clearSecret, Boolean isActive
    ) {
        List<String> changes = new ArrayList<>();
        if (isChanged(target.getBankName(), bankName)) changes.add("bankName");
        if (isChanged(target.getAccountNumber(), accountNumber)) changes.add("accountNumber");
        if (isChanged(target.getAccountHolder(), accountHolder)) changes.add("accountHolder");
        if (isChanged(target.getBankCode(), bankCode)) changes.add("bankCode");
        if (isChanged(target.getProviderBankAccId(), providerBankAccId)) changes.add("providerBankAccId");
        if (isChanged(target.getWebhookProvider(), webhookProvider)) changes.add("webhookProvider");
        if (isActive != null && !Objects.equals(target.getIsActive(), isActive)) changes.add("isActive");

        if (Boolean.TRUE.equals(clearApiKey) || (webhookApiKey != null && !webhookApiKey.isEmpty())) {
            changes.add("webhookApiKey");
        }
        if (Boolean.TRUE.equals(clearSecret) || (webhookSecret != null && !webhookSecret.isEmpty())) {
            changes.add("webhookSecret");
        }

        return changes;
    }

    private String normalize(String value) {
        return value == null ? null : value.trim();
    }

    private boolean isChanged(String oldVal, String newVal) {
        if (newVal == null) return false;
        if (oldVal == null) return !newVal.isEmpty();
        return !oldVal.equals(newVal);
    }

    private boolean hasText(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
