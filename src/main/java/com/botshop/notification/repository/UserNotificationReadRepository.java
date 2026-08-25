package com.botshop.notification.repository;

import com.botshop.notification.entity.UserNotificationRead;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Set;

@Repository
public interface UserNotificationReadRepository extends JpaRepository<UserNotificationRead, Long> {

    boolean existsByUserIdAndNotificationId(Long userId, Long notificationId);

    @Query("SELECT r.notification.id FROM UserNotificationRead r WHERE r.user.id = :userId")
    Set<Long> findReadNotificationIdsByUserId(@Param("userId") Long userId);

    @Query("SELECT COUNT(r.id) FROM UserNotificationRead r WHERE r.user.id = :userId")
    long countByUserId(@Param("userId") Long userId);

    @org.springframework.data.jpa.repository.Modifying
    @Query("DELETE FROM UserNotificationRead r WHERE r.user.id = :userId")
    void deleteByUserId(@Param("userId") Long userId);
}
