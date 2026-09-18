package com.botshop.user;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "user")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String username;

    @Column(nullable = false)
    private String password;

    private String fullName;

    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "VARCHAR(50)")
    private Role role; // ADMIN, STAFF

    @Column(nullable = false)
    @Builder.Default
    private Boolean isActive = true;

    @Column(nullable = false)
    @Builder.Default
    private Boolean isDeleted = false;

    private LocalDateTime deletedAt;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    private String telegramChatId;

    private String phoneNumber;

    private String zalo;

    private String telegramUsername;

    @Column(nullable = false)
    @Builder.Default
    private Boolean isSupportContact = true;

    @UpdateTimestamp
    private LocalDateTime updatedAt;

    // Nhúng vào JWT (claim "tv"); lệch với DB = token đã bị thu hồi
    @Column(name = "token_version", nullable = false)
    @Builder.Default
    private Integer tokenVersion = 0;

    public void bumpTokenVersion() {
        this.tokenVersion = (this.tokenVersion != null ? this.tokenVersion : 0) + 1;
    }

    public boolean matchesTokenVersion(int tokenVersionClaim) {
        return (this.tokenVersion != null ? this.tokenVersion : 0) == tokenVersionClaim;
    }
}

