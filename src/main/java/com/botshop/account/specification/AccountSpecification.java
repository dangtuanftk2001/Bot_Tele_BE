package com.botshop.account.specification;

import com.botshop.account.entity.Account;
import org.springframework.data.jpa.domain.Specification;

public class AccountSpecification {

    public static Specification<Account> searchByKeyword(String keyword) {
        return (root, query, cb) -> {
            if (keyword == null || keyword.trim().isEmpty()) {
                return cb.conjunction();
            }
            String pattern = "%" + keyword.trim().toLowerCase() + "%";
            return cb.like(cb.lower(root.get("accountData").as(String.class)), pattern);
        };
    }

    public static Specification<Account> filterByStatus(String status) {
        return (root, query, cb) -> {
            if (status == null || status.trim().isEmpty()) {
                return cb.conjunction();
            }
            return cb.equal(root.get("status"), status);
        };
    }

    public static Specification<Account> filterByProduct(Long productId) {
        return (root, query, cb) -> {
            if (productId == null) {
                return cb.conjunction();
            }
            return cb.equal(root.get("product").get("id"), productId);
        };
    }

    // Aliases
    public static Specification<Account> hasProductId(Long productId) {
        return filterByProduct(productId);
    }

    public static Specification<Account> hasStatus(String status) {
        return filterByStatus(status);
    }

    public static Specification<Account> searchKeyword(String keyword) {
        return searchByKeyword(keyword);
    }
}
