package com.botshop.customer.specification;

import com.botshop.customer.entity.TelegramCustomer;
import org.springframework.data.jpa.domain.Specification;

public class CustomerSpecification {

    public static Specification<TelegramCustomer> searchByKeyword(String keyword) {
        return (root, query, cb) -> {
            if (keyword == null || keyword.trim().isEmpty()) {
                return cb.conjunction();
            }
            String trimmed = keyword.trim();
            String pattern = "%" + trimmed.toLowerCase() + "%";

            try {
                Long teleId = Long.parseLong(trimmed);
                return cb.or(
                        cb.equal(root.get("telegramId"), teleId),
                        cb.like(cb.lower(root.get("username")), pattern),
                        cb.like(cb.lower(root.get("firstName")), pattern),
                        cb.like(cb.lower(root.get("lastName")), pattern)
                );
            } catch (NumberFormatException e) {
                return cb.or(
                        cb.like(cb.lower(root.get("username")), pattern),
                        cb.like(cb.lower(root.get("firstName")), pattern),
                        cb.like(cb.lower(root.get("lastName")), pattern)
                );
            }
        };
    }

    public static Specification<TelegramCustomer> filterByDeleted(Boolean isDeleted) {
        return (root, query, cb) -> {
            if (isDeleted == null) {
                return cb.conjunction();
            }
            return cb.equal(root.get("isDeleted"), isDeleted);
        };
    }
}
