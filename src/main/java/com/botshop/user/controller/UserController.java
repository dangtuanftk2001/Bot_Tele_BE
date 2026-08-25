package com.botshop.user.controller;

import com.botshop.common.dto.PageResponse;

import com.botshop.user.dto.UserCreateRequest;
import com.botshop.user.dto.UserDTO;
import com.botshop.user.dto.UserUpdateRequest;
import com.botshop.user.dto.UserProfileUpdateRequest;
import com.botshop.user.dto.ChangePasswordRequest;
import com.botshop.user.dto.DeleteUserRequest;
import com.botshop.user.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    // Lấy thông tin cá nhân (Ai cũng lấy được)
    @GetMapping("/me")
    public ResponseEntity<UserDTO> getMe() {
        return ResponseEntity.ok(userService.getMe());
    }

    @PutMapping("/me")
    public ResponseEntity<UserDTO> updateMe(@Valid @RequestBody UserProfileUpdateRequest request) {
        return ResponseEntity.ok(userService.updateMe(request));
    }

    // Đổi mật khẩu cá nhân
    @PutMapping("/me/password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        userService.changePassword(request);
        return ResponseEntity.ok().build();
    }

    // Lấy danh sách (Chỉ ADMIN)
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping
    public ResponseEntity<PageResponse<UserDTO>> getUsers(
            @RequestParam(required = false, defaultValue = "ALL") String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(userService.getUsers(status, page, size));
    }

    // Tạo mới (Chỉ ADMIN)
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping
    public ResponseEntity<UserDTO> createUser(@Valid @RequestBody UserCreateRequest request) {
        return ResponseEntity.ok(userService.createUser(request));
    }

    // Cập nhật người khác (Chỉ ADMIN)
    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/{id}")
    public ResponseEntity<UserDTO> updateUser(@PathVariable Long id, @Valid @RequestBody UserUpdateRequest request) {
        return ResponseEntity.ok(userService.updateUser(id, request));
    }

    // Chuyển vào Thùng rác (Chỉ ADMIN)
    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> moveToTrash(@PathVariable Long id, @Valid @RequestBody DeleteUserRequest request) {
        userService.moveToTrash(id, request);
        return ResponseEntity.ok().build();
    }

    // Khôi phục từ Thùng rác (Chỉ ADMIN)
    @PreAuthorize("hasRole('ADMIN')")
    @PatchMapping("/{id}/restore")
    public ResponseEntity<UserDTO> restoreFromTrash(@PathVariable Long id, @Valid @RequestBody DeleteUserRequest request) {
        return ResponseEntity.ok(userService.restoreFromTrash(id, request));
    }

    // Xóa vĩnh viễn (Chỉ ADMIN)
    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/{id}/hard-delete")
    public ResponseEntity<Void> hardDelete(@PathVariable Long id, @Valid @RequestBody DeleteUserRequest request) {
        userService.hardDelete(id, request);
        return ResponseEntity.ok().build();
    }
}
