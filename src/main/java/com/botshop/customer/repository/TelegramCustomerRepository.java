package com.botshop.customer.repository;

import com.botshop.customer.entity.TelegramCustomer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface TelegramCustomerRepository extends JpaRepository<TelegramCustomer, Long>, JpaSpecificationExecutor<TelegramCustomer> {
    Optional<TelegramCustomer> findByTelegramId(Long telegramId);
    
    @org.springframework.data.jpa.repository.Query("SELECT t.telegramId FROM TelegramCustomer t WHERE t.isDeleted = false")
    java.util.List<Long> findAllTelegramIds();
}


