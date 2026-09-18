package com.botshop.security;

import java.time.Instant;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import com.botshop.user.User;

@Service
public class SecurityUtil {

    public static final MacAlgorithm JWT_ALGORITHM = MacAlgorithm.HS512;

    @Value("${app.jwt.expirationMs}")
    private long accessTokenExpirationMs;

    @Value("${app.jwt.refreshExpirationMs:604800000}")
    private long refreshTokenExpirationMs;

    private final JwtEncoder jwtEncoder;
    private final JwtDecoder jwtDecoder;

    public SecurityUtil(JwtEncoder jwtEncoder, JwtDecoder jwtDecoder) {
        this.jwtEncoder = jwtEncoder;
        this.jwtDecoder = jwtDecoder;
    }

    public Jwt checkValidRefreshToken(String refreshToken) {
        return this.jwtDecoder.decode(refreshToken);
    }

    public String createAccessToken(String username, User user) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuedAt(now)
                .expiresAt(now.plusMillis(accessTokenExpirationMs))
                .subject(username)
                .claim("type", "access")
                .claim("tv", tokenVersionOf(user))
                .claim("user", buildUserClaim(user))
                .build();

        return encodeJwt(claims);
    }

    public String createRefreshToken(String username, User user) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuedAt(now)
                .expiresAt(now.plusMillis(refreshTokenExpirationMs))
                .subject(username)
                .claim("type", "refresh")
                .claim("tv", tokenVersionOf(user))
                .build();

        return encodeJwt(claims);
    }

    private static int tokenVersionOf(User user) {
        return user.getTokenVersion() != null ? user.getTokenVersion() : 0;
    }

    /** Token cũ (trước khi có claim "tv") trả -1 để luôn lệch với DB và bị buộc đăng nhập lại. */
    public static int tokenVersionClaim(Jwt jwt) {
        Object tv = jwt.getClaim("tv");
        return tv instanceof Number n ? n.intValue() : -1;
    }

    private Map<String, Object> buildUserClaim(User user) {
        return Map.of(
            "id", user.getId(),
            "username", user.getUsername(),
            "role", user.getRole().name(),
            "active", user.getIsActive()
        );
    }

    private String encodeJwt(JwtClaimsSet claims) {
        JwsHeader jwsHeader = JwsHeader.with(JWT_ALGORITHM).build();
        return this.jwtEncoder.encode(JwtEncoderParameters.from(jwsHeader, claims)).getTokenValue();
    }

    public static Long getCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            Map<String, Object> userClaim = jwt.getClaim("user");
            if (userClaim != null && userClaim.containsKey("id")) {
                return Long.valueOf(userClaim.get("id").toString());
            }
        }
        return null;
    }

    public static Boolean isCurrentUserActive() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            Map<String, Object> userClaim = jwt.getClaim("user");
            if (userClaim != null && userClaim.containsKey("active")) {
                return Boolean.valueOf(userClaim.get("active").toString());
            }
        }
        return null;
    }
}
