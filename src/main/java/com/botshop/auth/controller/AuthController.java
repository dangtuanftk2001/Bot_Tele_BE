package com.botshop.auth.controller;

import com.botshop.auth.dto.AuthResponse;
import com.botshop.auth.dto.LoginRequest;
import com.botshop.auth.dto.RegisterRequest;
import com.botshop.auth.dto.ForgotPasswordRequest;
import com.botshop.auth.dto.ResetPasswordRequest;
import com.botshop.auth.service.AuthService;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import com.botshop.security.SecurityUtil;

import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    @Autowired
    private AuthenticationManager authenticationManager;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private SecurityUtil securityUtil;

    @Autowired
    private AuthService authService;

    @PostMapping("/login")
    public ResponseEntity<?> authenticateUser(@Valid @RequestBody LoginRequest loginRequest) {

        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        loginRequest.getUsername(),
                        loginRequest.getPassword()
                )
        );

        SecurityContextHolder.getContext().setAuthentication(authentication);

        // Fetch user from DB to embed information into Token
        User user = userRepository.findByUsername(loginRequest.getUsername()).orElseThrow();

        String accessToken = securityUtil.createAccessToken(user.getUsername(), user);
        String refreshToken = securityUtil.createRefreshToken(user.getUsername(), user);

        AuthResponse response = new AuthResponse(
                accessToken,
                "Bearer",
                user.getId(),
                user.getUsername(),
                user.getFullName(),
                user.getRole().name(),
                user.getIsActive(),
                user.getCreatedAt()
        );

        return ResponseEntity.ok(response);
    }

    @PostMapping("/register")
    public ResponseEntity<?> registerUser(@Valid @RequestBody RegisterRequest registerRequest) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN)
                .body("Chức năng đăng ký tài khoản công khai đã bị khóa vì lý do an ninh. Vui lòng liên hệ Admin.");
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        authService.generateAndSendOtp(request);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/reset-password")
    public ResponseEntity<?> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request);
        return ResponseEntity.ok().build();
    }
}
