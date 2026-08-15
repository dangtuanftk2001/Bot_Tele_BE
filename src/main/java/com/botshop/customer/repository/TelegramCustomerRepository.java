package com.botshop.customer.repository;

import com.botshop.customer.entity.TelegramCustomer;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TelegramCustomerRepository extends JpaRepository<TelegramCustomer, Long>, JpaSpecificationExecutor<TelegramCustomer> {
    Optional<TelegramCustomer> findByTelegramId(Long telegramId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM TelegramCustomer t WHERE t.id = :id")
    Optional<TelegramCustomer> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM TelegramCustomer t WHERE t.telegramId = :telegramId")
    Optional<TelegramCustomer> findByTelegramIdForUpdate(@Param("telegramId") Long telegramId);

    @Query("SELECT t.telegramId FROM TelegramCustomer t WHERE t.isDeleted = false")
    List<Long> findAllTelegramIds();
}
