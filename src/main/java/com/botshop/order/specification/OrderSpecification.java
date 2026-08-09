package com.botshop.order.specification;

import com.botshop.order.entity.OrderTable;
import org.springframework.data.jpa.domain.Specification;

public class OrderSpecification {

    public static Specification<OrderTable> searchByKeyword(String keyword) {
        return (root, query, cb) -> {
            if (keyword == null || keyword.trim().isEmpty()) {
                return cb.conjunction();
            }
            String pattern = "%" + keyword.trim().toLowerCase() + "%";
            return cb.or(
                    cb.like(cb.lower(root.get("orderCode")), pattern),
                    cb.like(cb.lower(root.get("customer").get("username")), pattern),
                    cb.like(cb.lower(root.get("customer").get("firstName")), pattern)
            );
        };
    }

    public static Specification<OrderTable> filterByStatus(String status) {
        return (root, query, cb) -> {
            if (status == null || status.trim().isEmpty()) {
                return cb.conjunction();
            }
            return cb.equal(root.get("status"), status);
        };
    }
}
