package com.botshop.notification.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Table(name = "app_notifications")
@Data
public class AppNotification {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    private String title;
    
    @Column(columnDefinition = "TEXT")
    private String message;
    
    private String type; // e.g. "ORDER", "DEPOSIT"
    
    private String referenceId; // e.g. "ORD_ABC123", "NAP_XYZ987"
    
    private boolean isRead = false;
    
    @Column(updatable = false)
    private LocalDateTime createdAt;
    
    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
