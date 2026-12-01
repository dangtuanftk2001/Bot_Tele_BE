package com.botshop.auth.controller;

import com.botshop.auth.dto.AuthResponse;
import com.botshop.auth.dto.LoginRequest;
import com.botshop.auth.dto.RegisterRequest;
import com.botshop.auth.dto.ForgotPasswordRequest;
import com.botshop.auth.dto.ResetPasswordRequest;
import com.botshop.auth.service.AuthService;
import com.botshop.auth.service.RefreshSessionService;
import com.botshop.common.security.SensitiveActionRateLimiter;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import com.botshop.security.SecurityUtil;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public static final String REFRESH_COOKIE_NAME = "botshop_refresh_token";
    private static final String REFRESH_COOKIE_PATH = "/api/v1/auth";

    @Autowired
    private AuthenticationManager authenticationManager;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SecurityUtil securityUtil;

    @Autowired
    private AuthService authService;

    @Autowired
    private SensitiveActionRateLimiter rateLimiter;

    @Autowired
    private RefreshSessionService refreshSessionService;

    @Value("${app.auth.cookie-secure:false}")
    private boolean cookieSecure;

    @Value("${app.auth.cookie-same-site:Lax}")
    private String cookieSameSite;

    @Value("${app.jwt.refreshExpirationMs:604800000}")
    private long refreshExpirationMs;

    @PostMapping("/login")
    public ResponseEntity<?> authenticateUser(@Valid @RequestBody LoginRequest loginRequest,
            HttpServletRequest request) {

        String normalizedUsername = loginRequest.getUsername() != null
                ? loginRequest.getUsername().trim().toLowerCase(Locale.ROOT)
                : "";
        String ipKey = "LOGIN_IP_" + request.getRemoteAddr() + "_" + normalizedUsername;
        String userKey = "LOGIN_USER_" + normalizedUsername;
        rateLimiter.checkAllowed(ipKey, 5, "Bạn đã đăng nhập sai quá nhiều lần. Vui lòng thử lại sau 10 phút.");
        rateLimiter.checkAllowed(userKey, 20, "Tài khoản tạm khóa đăng nhập 10 phút do sai mật khẩu quá nhiều lần.");

        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(
                            loginRequest.getUsername(),
                            loginRequest.getPassword()
                    )
            );
        } catch (AuthenticationException ex) {
            rateLimiter.recordFailedAttempt(ipKey);
            rateLimiter.recordFailedAttempt(userKey);
            throw ex;
        }
        rateLimiter.reset(ipKey);
        rateLimiter.reset(userKey);

        SecurityContextHolder.getContext().setAuthentication(authentication);

        User user = userRepository.findByUsername(loginRequest.getUsername()).orElseThrow();
        String accessToken = securityUtil.createAccessToken(user.getUsername(), user);
        String rawRefreshToken = refreshSessionService.issueNewSession(user);

        // Refresh Token chỉ được truyền qua HttpOnly Cookie, KHÔNG trả về trong JSON body (chống XSS đọc localStorage)
        AuthResponse response = new AuthResponse(
                accessToken,
                null,
                "Bearer",
                user.getId(),
                user.getUsername(),
                user.getFullName(),
                user.getRole().name(),
                user.getIsActive(),
                user.getCreatedAt()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, buildRefreshCookie(rawRefreshToken).toString())
                .body(response);
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refreshToken(
            @CookieValue(name = REFRESH_COOKIE_NAME, required = false) String cookieRefreshToken
    ) {
        if (cookieRefreshToken == null || cookieRefreshToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.SET_COOKIE, clearRefreshCookie().toString())
                    .body(Map.of("message", "Phiên đăng nhập đã hết hạn, vui lòng đăng nhập lại"));
        }

        try {
            RefreshSessionService.RotationResult rotated = refreshSessionService.rotateSession(cookieRefreshToken);
            User user = rotated.user();
            String newAccessToken = securityUtil.createAccessToken(user.getUsername(), user);

            return ResponseEntity.ok()
                    .header(HttpHeaders.SET_COOKIE, buildRefreshCookie(rotated.newRefreshToken()).toString())
                    .body(Map.of(
                            "token", newAccessToken,
                            "user", Map.of(
                                    "id", user.getId(),
                                    "username", user.getUsername(),
                                    "fullName", user.getFullName() != null ? user.getFullName() : "",
                                    "role", user.getRole().name()
                            )
                    ));
        } catch (RefreshSessionService.InvalidRefreshSessionException ex) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.SET_COOKIE, clearRefreshCookie().toString())
                    .body(Map.of("message", ex.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.SET_COOKIE, clearRefreshCookie().toString())
                    .body(Map.of("message", "Refresh token không hợp lệ hoặc đã hết hạn"));
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(
            @CookieValue(name = REFRESH_COOKIE_NAME, required = false) String cookieRefreshToken,
            @RequestParam(defaultValue = "false") boolean allSessions
    ) {
        refreshSessionService.revokeByRawToken(cookieRefreshToken);
        if (allSessions) {
            Long currentUserId = SecurityUtil.getCurrentUserId();
            if (currentUserId != null) {
                userRepository.findById(currentUserId).ifPresent(u -> {
                    u.bumpTokenVersion();
                    userRepository.save(u);
                    refreshSessionService.revokeAllForUser(currentUserId);
                });
            }
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearRefreshCookie().toString())
                .body(Map.of("message", "Đã đăng xuất an toàn"));
    }

    @PostMapping("/register")
    public ResponseEntity<?> registerUser(@Valid @RequestBody RegisterRequest registerRequest) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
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

    private ResponseCookie buildRefreshCookie(String rawToken) {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from(REFRESH_COOKIE_NAME, rawToken)
                .httpOnly(true)
                .secure(cookieSecure)
                .path(REFRESH_COOKIE_PATH)
                .maxAge(Duration.ofMillis(Math.max(60_000L, refreshExpirationMs)))
                .sameSite(cookieSameSite);
        return builder.build();
    }

    private ResponseCookie clearRefreshCookie() {
        return ResponseCookie.from(REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(cookieSecure)
                .path(REFRESH_COOKIE_PATH)
                .maxAge(Duration.ZERO)
                .sameSite(cookieSameSite)
                .build();
    }
}
