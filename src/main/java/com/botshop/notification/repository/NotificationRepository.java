package com.botshop.notification.repository;

import com.botshop.notification.entity.AppNotification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface NotificationRepository extends JpaRepository<AppNotification, Long> {

    Page<AppNotification> findByIsReadFalseOrderByCreatedAtDesc(Pageable pageable);
    
    Page<AppNotification> findAllByOrderByCreatedAtDesc(Pageable pageable);

    @Query("SELECT n FROM AppNotification n WHERE n.id NOT IN (SELECT r.notification.id FROM UserNotificationRead r WHERE r.user.id = :userId) ORDER BY n.createdAt DESC")
    Page<AppNotification> findUnreadByUserId(@org.springframework.data.repository.query.Param("userId") Long userId, Pageable pageable);
}
