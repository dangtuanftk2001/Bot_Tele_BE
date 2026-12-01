package com.botshop.user.service;

import com.botshop.common.dto.PageResponse;
import com.botshop.security.SecurityUtil;
import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import com.botshop.user.dto.UserCreateRequest;
import com.botshop.user.dto.UserDTO;
import com.botshop.user.dto.UserUpdateRequest;
import com.botshop.user.dto.UserProfileUpdateRequest;
import com.botshop.user.dto.ChangePasswordRequest;
import com.botshop.user.dto.DeleteUserRequest;
import com.botshop.common.security.SensitiveActionRateLimiter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Slf4j
@Service
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SensitiveActionRateLimiter rateLimiter;
    private final com.botshop.order.repository.OrderRepository orderRepository;
    private final com.botshop.payment.repository.PaymentWebhookEventRepository paymentWebhookEventRepository;
    private final com.botshop.bot.repository.BotConfigAuditLogRepository botConfigAuditLogRepository;
    private final com.botshop.account.repository.AccountImportLogRepository accountImportLogRepository;
    private final com.botshop.notification.repository.UserNotificationReadRepository userNotificationReadRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.botshop.auth.service.RefreshSessionService refreshSessionService;

    public UserService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            SensitiveActionRateLimiter rateLimiter,
            com.botshop.order.repository.OrderRepository orderRepository,
            com.botshop.payment.repository.PaymentWebhookEventRepository paymentWebhookEventRepository,
            com.botshop.bot.repository.BotConfigAuditLogRepository botConfigAuditLogRepository,
            com.botshop.account.repository.AccountImportLogRepository accountImportLogRepository,
            com.botshop.notification.repository.UserNotificationReadRepository userNotificationReadRepository) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.orderRepository = orderRepository;
        this.paymentWebhookEventRepository = paymentWebhookEventRepository;
        this.botConfigAuditLogRepository = botConfigAuditLogRepository;
        this.accountImportLogRepository = accountImportLogRepository;
        this.userNotificationReadRepository = userNotificationReadRepository;
    }

    public PageResponse<UserDTO> getUsers(String status, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        Page<User> users;
        if ("TRASH".equalsIgnoreCase(status)) {
            users = userRepository.findAllByIsDeletedTrue(pageable);
        } else if ("ACTIVE".equalsIgnoreCase(status)) {
            users = userRepository.findAllByIsDeletedFalseAndIsActiveTrue(pageable);
        } else if ("LOCKED".equalsIgnoreCase(status)) {
            users = userRepository.findAllByIsDeletedFalseAndIsActiveFalse(pageable);
        } else {
            users = userRepository.findAllByIsDeletedFalse(pageable);
        }
        return PageResponse.of(users.map(this::mapToDTO));
    }

    public UserDTO getMe() {
        Long currentUserId = SecurityUtil.getCurrentUserId();
        User user = userRepository.findById(currentUserId)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy thông tin tài khoản"));
        return mapToDTO(user);
    }

    @Transactional
    public UserDTO createUser(UserCreateRequest request) {
        Long currentUserId = SecurityUtil.getCurrentUserId();
        // 1. Chỉ duy nhất SUPER ADMIN (ID = 1) mới được phép tạo tài khoản mới
        if (currentUserId != 1L) {
            throw new RuntimeException("Chỉ có SUPER ADMIN mới có quyền tạo tài khoản quản trị hoặc nhân viên mới!");
        }

        // 2. Nếu tạo tài khoản có quyền ADMIN -> Bắt buộc xác thực mật khẩu của Super Admin
        if (request.getRole() == Role.ADMIN) {
            User superAdmin = userRepository.findById(1L)
                    .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản Super Admin"));

            if (request.getAdminPassword() == null || request.getAdminPassword().isBlank()) {
                throw new RuntimeException("Vui lòng nhập mật khẩu xác nhận của bạn để tạo tài khoản ADMIN mới.");
            }
            rateLimiter.checkAllowed(superAdmin.getUsername());
            if (!passwordEncoder.matches(request.getAdminPassword(), superAdmin.getPassword())) {
                rateLimiter.recordFailedAttempt(superAdmin.getUsername());
                throw new RuntimeException("Mật khẩu xác nhận của Super Admin không chính xác.");
            }
            rateLimiter.reset(superAdmin.getUsername());
        }

        if (userRepository.findByUsernameAndIsDeletedFalse(request.getUsername()).isPresent()) {
            throw new RuntimeException("Tên đăng nhập đã tồn tại!");
        }

        User user = User.builder()
                .username(request.getUsername())
                .password(passwordEncoder.encode(request.getPassword()))
                .fullName(request.getFullName())
                .email(request.getEmail())
                .role(request.getRole())
                .phoneNumber(request.getPhoneNumber())
                .zalo(request.getZalo())
                .telegramUsername(request.getTelegramUsername())
                .isSupportContact(request.getIsSupportContact() != null ? request.getIsSupportContact() : true)
                .isActive(true)
                .isDeleted(false)
                .build();

        return mapToDTO(userRepository.save(user));
    }

    @Transactional
    public UserDTO updateMe(UserProfileUpdateRequest request) {
        Long currentUserId = SecurityUtil.getCurrentUserId();
        User user = userRepository.findById(currentUserId)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản"));

        user.setFullName(request.getFullName());
        user.setEmail(request.getEmail());
        user.setPhoneNumber(request.getPhoneNumber());
        user.setZalo(request.getZalo());
        user.setTelegramUsername(request.getTelegramUsername());
        if (request.getIsSupportContact() != null) {
            user.setIsSupportContact(request.getIsSupportContact());
        }
        if (request.getTelegramChatId() != null) {
            String newChatId = request.getTelegramChatId().trim();
            String oldChatId = user.getTelegramChatId() != null ? user.getTelegramChatId().trim() : "";
            if (!newChatId.equals(oldChatId)) {
                if (request.getCurrentPassword() == null || request.getCurrentPassword().isBlank()) {
                    throw new RuntimeException("Vui lòng nhập mật khẩu hiện tại để xác nhận thay đổi Telegram Chat ID nhận OTP.");
                }
                rateLimiter.checkAllowed(user.getUsername());
                if (!passwordEncoder.matches(request.getCurrentPassword(), user.getPassword())) {
                    rateLimiter.recordFailedAttempt(user.getUsername());
                    throw new RuntimeException("Mật khẩu hiện tại không chính xác.");
                }
                rateLimiter.reset(user.getUsername());
                log.info("User {} successfully updated Telegram Chat ID from '{}' to '{}'", user.getUsername(), oldChatId, newChatId);
            }
            user.setTelegramChatId(newChatId.isEmpty() ? null : newChatId);
        }

        return mapToDTO(userRepository.save(user));
    }

    @Transactional
    public UserDTO updateUser(Long id, UserUpdateRequest request) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản"));

        if (Boolean.TRUE.equals(user.getIsDeleted())) {
            throw new RuntimeException("Không thể chỉnh sửa tài khoản đang nằm trong Thùng rác! Vui lòng khôi phục trước.");
        }

        Long currentUserId = SecurityUtil.getCurrentUserId();

        // Kiểm tra hành động nhạy cảm: Nâng quyền ADMIN, Đổi mật khẩu người khác, Đổi Telegram Chat ID nhận OTP
        boolean isPromotingToAdmin = (request.getRole() == Role.ADMIN && user.getRole() != Role.ADMIN);
        boolean isResettingPassword = (request.getNewPassword() != null && !request.getNewPassword().trim().isEmpty());
        String requestedChatId = request.getTelegramChatId() != null ? request.getTelegramChatId().trim() : null;
        String currentChatId = user.getTelegramChatId() != null ? user.getTelegramChatId().trim() : "";
        boolean isChangingOtpChatId = requestedChatId != null && !requestedChatId.equals(currentChatId);

        // Nâng ADMIN = trao quyền cộng/hoàn tiền: đồng bộ với createUser, chỉ Super Admin
        if (isPromotingToAdmin && currentUserId != 1L) {
            throw new RuntimeException("Chỉ SUPER ADMIN mới có quyền nâng tài khoản lên ADMIN!");
        }
        // Chat ID nhận OTP quên mật khẩu = chìa khóa chiếm tài khoản.
        // Tự đổi của mình phải qua Hồ sơ cá nhân (/users/me, bắt mật khẩu hiện tại); đổi của người khác chỉ Super Admin.
        if (isChangingOtpChatId && currentUserId.equals(id)) {
            throw new RuntimeException("Vui lòng đổi Telegram Chat ID của bạn tại mục Hồ sơ cá nhân.");
        }
        if (isChangingOtpChatId && currentUserId != 1L) {
            throw new RuntimeException("Chỉ SUPER ADMIN mới có quyền đổi Telegram Chat ID nhận OTP của tài khoản khác!");
        }

        if (isPromotingToAdmin || isResettingPassword || isChangingOtpChatId) {
            User currentAdmin = userRepository.findById(currentUserId)
                    .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản quản trị"));

            if (request.getAdminPassword() == null || request.getAdminPassword().isBlank()) {
                String actionText = isPromotingToAdmin ? "nâng quyền ADMIN"
                        : isResettingPassword ? "đổi mật khẩu tài khoản này" : "đổi Telegram Chat ID nhận OTP";
                throw new RuntimeException("Vui lòng nhập mật khẩu xác nhận của bạn để " + actionText + ".");
            }
            rateLimiter.checkAllowed(currentAdmin.getUsername());
            if (!passwordEncoder.matches(request.getAdminPassword(), currentAdmin.getPassword())) {
                rateLimiter.recordFailedAttempt(currentAdmin.getUsername());
                throw new RuntimeException("Mật khẩu xác nhận không chính xác.");
            }
            rateLimiter.reset(currentAdmin.getUsername());
        }

        // Cập nhật thông tin cơ bản
        user.setFullName(request.getFullName());
        user.setEmail(request.getEmail());
        user.setPhoneNumber(request.getPhoneNumber());
        user.setZalo(request.getZalo());
        user.setTelegramUsername(request.getTelegramUsername());
        if (request.getIsSupportContact() != null) {
            user.setIsSupportContact(request.getIsSupportContact());
        }
        if (isChangingOtpChatId) {
            user.setTelegramChatId(requestedChatId.isEmpty() ? null : requestedChatId);
        }

        // Đổi quyền / khóa / đổi mật khẩu / đổi kênh nhận OTP phải thu hồi các token đang lưu hành
        boolean securityChanged = isChangingOtpChatId;

        // Xử lý quyền (Role & isActive) - Chỉ khi sửa người khác
        if (!currentUserId.equals(id)) {
            // Sửa người khác
            if (id == 1L) {
                throw new RuntimeException("Bạn không có quyền sửa tài khoản SUPER_ADMIN!");
            }
            if (currentUserId != 1L && user.getRole() == Role.ADMIN) {
                throw new RuntimeException("Bạn không có quyền sửa một ADMIN khác!");
            }
            securityChanged = securityChanged
                    || user.getRole() != request.getRole()
                    || !java.util.Objects.equals(user.getIsActive(), request.getIsActive());
            user.setRole(request.getRole());
            user.setIsActive(request.getIsActive());
        }

        // Đổi mật khẩu nếu có
        if (request.getNewPassword() != null && !request.getNewPassword().trim().isEmpty()) {
            user.setPassword(passwordEncoder.encode(request.getNewPassword()));
            securityChanged = true;
        }

        if (securityChanged) {
            user.bumpTokenVersion();
            if (refreshSessionService != null) {
                refreshSessionService.revokeAllForUser(user.getId());
            }
        }

        return mapToDTO(userRepository.save(user));
    }

    private void verifySuperAdminAuth(String adminPassword) {
        Long currentUserId = SecurityUtil.getCurrentUserId();
        if (currentUserId != 1L) {
            throw new RuntimeException("Chỉ có SUPER ADMIN mới có quyền thực hiện thao tác này!");
        }
        User superAdmin = userRepository.findByIdAndIsDeletedFalse(1L)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản Super Admin"));

        if (adminPassword == null || adminPassword.isBlank()) {
            throw new RuntimeException("Vui lòng nhập mật khẩu xác nhận của Super Admin.");
        }
        rateLimiter.checkAllowed(superAdmin.getUsername());
        if (!passwordEncoder.matches(adminPassword, superAdmin.getPassword())) {
            rateLimiter.recordFailedAttempt(superAdmin.getUsername());
            throw new RuntimeException("Mật khẩu xác nhận của Super Admin không chính xác.");
        }
        rateLimiter.reset(superAdmin.getUsername());
    }

    // 1. Chuyển vào Thùng rác
    @Transactional
    public void moveToTrash(Long id, DeleteUserRequest request) {
        if (id == 1L || SecurityUtil.getCurrentUserId().equals(id)) {
            throw new RuntimeException("Tuyệt đối không thể xóa tài khoản SUPER ADMIN!");
        }
        verifySuperAdminAuth(request != null ? request.getAdminPassword() : null);

        User targetUser = userRepository.findByIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản"));

        String oldUsername = targetUser.getUsername();
        targetUser.setIsDeleted(true);
        targetUser.setIsActive(false);
        targetUser.bumpTokenVersion();
        targetUser.setDeletedAt(LocalDateTime.now());
        targetUser.setUsername(oldUsername + "_DEL_" + System.currentTimeMillis());
        userRepository.save(targetUser);
        if (refreshSessionService != null) {
            refreshSessionService.revokeAllForUser(targetUser.getId());
        }

        log.info("Tài khoản [{}] (ID: {}) đã được chuyển vào Thùng rác", oldUsername, id);
    }

    // 2. Khôi phục từ Thùng rác
    @Transactional
    public UserDTO restoreFromTrash(Long id, DeleteUserRequest request) {
        verifySuperAdminAuth(request != null ? request.getAdminPassword() : null);

        User user = userRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản trong thùng rác"));

        if (!Boolean.TRUE.equals(user.getIsDeleted())) {
            throw new RuntimeException("Tài khoản này đang hoạt động, không cần khôi phục!");
        }

        String rawUsername = user.getUsername();
        String originalUsername = rawUsername.contains("_DEL_")
                ? rawUsername.substring(0, rawUsername.lastIndexOf("_DEL_"))
                : rawUsername;

        if (userRepository.existsByUsernameAndIsDeletedFalse(originalUsername)) {
            throw new RuntimeException("Tên đăng nhập '" + originalUsername + "' hiện đã được sử dụng bởi một tài khoản khác. Không thể khôi phục!");
        }

        user.setUsername(originalUsername);
        user.setIsDeleted(false);
        user.setIsActive(false); // Khôi phục ở trạng thái khóa để Super Admin chủ động mở lại
        user.setDeletedAt(null);
        user = userRepository.save(user);

        log.info("Đã khôi phục tài khoản [{}] từ Thùng rác", originalUsername);
        return mapToDTO(user);
    }

    // 3. Xóa vĩnh viễn khỏi Database
    @Transactional
    public void hardDelete(Long id, DeleteUserRequest request) {
        if (id == 1L) {
            throw new RuntimeException("Tuyệt đối không thể xóa tài khoản SUPER ADMIN!");
        }
        verifySuperAdminAuth(request != null ? request.getAdminPassword() : null);

        User user = userRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản trong thùng rác"));

        if (!Boolean.TRUE.equals(user.getIsDeleted())) {
            throw new RuntimeException("Vui lòng chuyển tài khoản vào Thùng rác trước khi xóa vĩnh viễn!");
        }

        String rawUsername = user.getUsername();
        String originalUsername = rawUsername.contains("_DEL_")
                ? rawUsername.substring(0, rawUsername.lastIndexOf("_DEL_"))
                : rawUsername;

        // Kiểm tra xem user này đã từng có hoạt động nào chưa
        boolean hasImportLog = accountImportLogRepository.existsByCreatedBy_Id(id);
        boolean hasManualDelivery = orderRepository.existsByManuallyDeliveredBy(originalUsername) 
                                 || orderRepository.existsByManuallyDeliveredBy(rawUsername);
        boolean hasResolvedPayment = paymentWebhookEventRepository.existsByResolvedBy(originalUsername)
                                  || paymentWebhookEventRepository.existsByResolvedBy(rawUsername);
        boolean hasAuditLog = botConfigAuditLogRepository.existsByPerformedBy(originalUsername)
                           || botConfigAuditLogRepository.existsByPerformedBy(rawUsername);

        if (hasImportLog || hasManualDelivery || hasResolvedPayment || hasAuditLog) {
            throw new RuntimeException("Không thể xóa vĩnh viễn! Tài khoản này đã từng có lịch sử nhập kho / xử lý đơn / kiểm toán. Dữ liệu bắt buộc phải lưu trữ trong Thùng rác để phục vụ đối soát an ninh!");
        }

        userNotificationReadRepository.deleteByUserId(id);
        userRepository.delete(user);

        log.info("Đã XÓA VĨNH VIỄN tài khoản ID: {} khỏi Database", id);
    }

    @Transactional
    public void changePassword(ChangePasswordRequest request) {
        Long currentUserId = SecurityUtil.getCurrentUserId();
        User user = userRepository.findById(currentUserId)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản"));

        if (!passwordEncoder.matches(request.getOldPassword(), user.getPassword())) {
            throw new RuntimeException("Mật khẩu hiện tại không chính xác!");
        }

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        user.bumpTokenVersion();
        userRepository.save(user);
        if (refreshSessionService != null) {
            refreshSessionService.revokeAllForUser(user.getId());
        }
    }

    private UserDTO mapToDTO(User user) {
        return UserDTO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .role(user.getRole())
                .isActive(user.getIsActive())
                .isDeleted(user.getIsDeleted())
                .deletedAt(user.getDeletedAt())
                .telegramChatId(user.getTelegramChatId())
                .phoneNumber(user.getPhoneNumber())
                .zalo(user.getZalo())
                .telegramUsername(user.getTelegramUsername())
                .isSupportContact(user.getIsSupportContact())
                .createdAt(user.getCreatedAt())
                .build();
    }
}
