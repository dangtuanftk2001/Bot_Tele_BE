package com.botshop.user;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsername(String username);
    Optional<User> findByUsernameAndIsDeletedFalse(String username);
    Optional<User> findByIdAndIsDeletedFalse(Long id);
    Page<User> findAllByIsDeletedFalse(Pageable pageable);
    Page<User> findAllByIsDeletedTrue(Pageable pageable);
    Page<User> findAllByIsDeletedFalseAndIsActiveTrue(Pageable pageable);
    Page<User> findAllByIsDeletedFalseAndIsActiveFalse(Pageable pageable);
    boolean existsByUsername(String username);
    boolean existsByUsernameAndIsDeletedFalse(String username);
    List<User> findByIsActiveTrueAndIsSupportContactTrueOrderByIdAsc();
    List<User> findByIsActiveTrueAndIsDeletedFalseAndIsSupportContactTrueOrderByIdAsc();
    boolean existsByRoleAndTelegramChatIdAndIsActiveTrue(Role role, String telegramChatId);
    boolean existsByRoleAndTelegramChatIdAndIsActiveTrueAndIsDeletedFalse(Role role, String telegramChatId);
}


