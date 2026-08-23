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
import com.botshop.common.security.SensitiveActionRateLimiter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SensitiveActionRateLimiter rateLimiter;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder, SensitiveActionRateLimiter rateLimiter) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
    }

    public PageResponse<UserDTO> getUsers(int page, int size) {
        Page<User> users = userRepository.findAll(PageRequest.of(page, size));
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

        if (userRepository.findByUsername(request.getUsername()).isPresent()) {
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

        Long currentUserId = SecurityUtil.getCurrentUserId();

        // Kiểm tra hành động nhạy cảm: Nâng quyền ADMIN hoặc Đổi mật khẩu người khác
        boolean isPromotingToAdmin = (request.getRole() == Role.ADMIN && user.getRole() != Role.ADMIN);
        boolean isResettingPassword = (request.getNewPassword() != null && !request.getNewPassword().trim().isEmpty());

        if (isPromotingToAdmin || isResettingPassword) {
            User currentAdmin = userRepository.findById(currentUserId)
                    .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản quản trị"));

            if (request.getAdminPassword() == null || request.getAdminPassword().isBlank()) {
                String actionText = isPromotingToAdmin ? "nâng quyền ADMIN" : "đổi mật khẩu tài khoản này";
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
        if (request.getTelegramChatId() != null) {
            String telegramChatId = request.getTelegramChatId().trim();
            user.setTelegramChatId(telegramChatId.isEmpty() ? null : telegramChatId);
        }

        // Xử lý quyền (Role & isActive) - Chỉ khi sửa người khác
        if (!currentUserId.equals(id)) {
            // Sửa người khác
            if (id == 1L) {
                throw new RuntimeException("Bạn không có quyền sửa tài khoản SUPER_ADMIN!");
            }
            if (currentUserId != 1L && user.getRole() == Role.ADMIN) {
                throw new RuntimeException("Bạn không có quyền sửa một ADMIN khác!");
            }
            user.setRole(request.getRole());
            user.setIsActive(request.getIsActive());
        }

        // Đổi mật khẩu nếu có
        if (request.getNewPassword() != null && !request.getNewPassword().trim().isEmpty()) {
            user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        }

        return mapToDTO(userRepository.save(user));
    }

    @Transactional
    public void deleteUser(Long id) {
        if (id == 1L) {
            throw new RuntimeException("Tuyệt đối không thể khóa/xóa tài khoản SUPER_ADMIN!");
        }

        Long currentUserId = SecurityUtil.getCurrentUserId();
        if (currentUserId.equals(id)) {
            throw new RuntimeException("Bạn không thể tự xóa/khóa tài khoản của chính mình!");
        }

        User targetUser = userRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản"));

        if (currentUserId != 1L && targetUser.getRole() == Role.ADMIN) {
            throw new RuntimeException("Bạn không có quyền khóa một ADMIN khác!");
        }

        // Soft Delete
        targetUser.setIsActive(false);
        userRepository.save(targetUser);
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
        userRepository.save(user);
    }

    private UserDTO mapToDTO(User user) {
        return UserDTO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .role(user.getRole())
                .isActive(user.getIsActive())
                .telegramChatId(user.getTelegramChatId())
                .phoneNumber(user.getPhoneNumber())
                .zalo(user.getZalo())
                .telegramUsername(user.getTelegramUsername())
                .isSupportContact(user.getIsSupportContact())
                .createdAt(user.getCreatedAt())
                .build();
    }
}
