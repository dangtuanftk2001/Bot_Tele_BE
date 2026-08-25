package com.botshop.voucher.specification;

import com.botshop.voucher.entity.Voucher;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;

public class VoucherSpecification {

    public static Specification<Voucher> filter(String keyword, String status) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if ("TRASH".equalsIgnoreCase(status)) {
                // Tab Thùng rác: Chỉ lấy voucher đã xóa mềm
                predicates.add(cb.equal(root.get("isDeleted"), true));
            } else {
                // Các tab thông thường: Luôn loại bỏ voucher trong thùng rác
                predicates.add(cb.equal(root.get("isDeleted"), false));

                if ("ACTIVE".equalsIgnoreCase(status)) {
                    predicates.add(cb.equal(root.get("isActive"), true));
                } else if ("INACTIVE".equalsIgnoreCase(status)) {
                    predicates.add(cb.equal(root.get("isActive"), false));
                }
            }

            if (keyword != null && !keyword.trim().isEmpty()) {
                String pattern = "%" + keyword.trim().toLowerCase() + "%";
                Predicate codeMatch = cb.like(cb.lower(root.get("code")), pattern);
                Predicate descMatch = cb.like(cb.lower(root.get("description")), pattern);
                predicates.add(cb.or(codeMatch, descMatch));
            }

            if (query != null) {
                query.orderBy(cb.desc(root.get("createdAt")));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
