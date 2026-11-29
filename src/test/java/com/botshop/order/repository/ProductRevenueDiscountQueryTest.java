package com.botshop.order.repository;

import com.botshop.order.dto.OrderDetailDto;
import com.botshop.order.entity.OrderTable;
import org.hibernate.grammars.hql.HqlParser;
import org.hibernate.query.hql.internal.HqlParseTreeBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProductRevenueDiscountQueryTest {

    @Test
    void allJpqlQueriesInOrderAndOrderItemRepositories_parseCleanlyInHibernate6AndApplyDiscount() {
        int jpqlChecked = 0;
        int nativeChecked = 0;

        for (Class<?> repo : List.of(OrderRepository.class, OrderItemRepository.class)) {
            for (Method method : repo.getDeclaredMethods()) {
                Query query = method.getAnnotation(Query.class);
                if (query == null) continue;
                String sql = query.value();
                assertNotNull(sql);
                assertFalse(sql.isBlank());
                assertBalancedParentheses(repo.getSimpleName() + "." + method.getName(), sql);

                if (!query.nativeQuery()) {
                    HqlParser parser = HqlParseTreeBuilder.INSTANCE.buildHqlParser(sql);
                    HqlParser.StatementContext stmt = parser.statement();
                    assertNotNull(stmt, "Failed to build parse tree on " + method.getName());
                    assertEquals(0, parser.getNumberOfSyntaxErrors(),
                            "JPQL syntax error in " + repo.getSimpleName() + "." + method.getName() + ": " + sql);
                    jpqlChecked++;
                } else {
                    nativeChecked++;
                }
            }
        }

        assertTrue(jpqlChecked >= 15, "Expected at least 15 JPQL queries verified");
        assertTrue(nativeChecked >= 6, "Expected at least 6 native timeline queries verified");

        // Đảm bảo toàn bộ 6 hàm doanh thu sản phẩm trong OrderItemRepository đều tính theo giá sau giảm giá
        // và tách riêng các đơn miễn phí 0đ (o.totalAmount > 0 / o.total_amount > 0)
        List<String> productRevenueMethods = List.of(
                "findTopSellingProducts",
                "findProductRevenueBreakdown",
                "sumRevenueByProductBetween",
                "aggregateHourlyTimelineByProduct",
                "aggregateDailyTimelineByProduct",
                "aggregateMonthlyTimelineByProduct"
        );
        for (String name : productRevenueMethods) {
            Method m = findMethodByName(OrderItemRepository.class, name);
            Query q = m.getAnnotation(Query.class);
            assertNotNull(q, "Missing @Query on " + name);
            String body = q.value();
            assertFalse(body.contains("SUM(oi.subtotal)"), name + " must not sum raw pre-discount oi.subtotal");
            if (q.nativeQuery()) {
                assertTrue(body.contains("o.total_amount") && body.contains("o.discount_amount"),
                        name + " native SQL must compute net discounted revenue");
                assertTrue(body.contains("o.cost_total") && body.contains("o.supplier_cost_total"),
                        name + " native SQL must fallback item cost to order cost");
                assertTrue(body.contains("o.total_amount > 0"),
                        name + " native SQL must exclude 0đ free orders from business sales");
            } else {
                assertTrue(body.contains("o.totalAmount") && body.contains("o.discountAmount"),
                        name + " JPQL must compute net discounted revenue");
                assertTrue(body.contains("o.totalAmount > 0"),
                        name + " JPQL must exclude 0đ free orders from business sales");
            }
        }

        // Đảm bảo toàn bộ query chi phí/đơn bán của OrderRepository loại trừ đơn 0đ
        List<String> orderSalesMethods = List.of(
                "sumCostBetween",
                "sumDiscountBetween",
                "countPaidOrdersBetween",
                "countCreatedOrdersBetween",
                "countPaidOrdersMissingCostBetween",
                "findPaymentMethodStatsBetween",
                "aggregateHourlyTimeline",
                "aggregateDailyTimeline",
                "aggregateMonthlyTimeline"
        );
        for (String name : orderSalesMethods) {
            Method m = findMethodByName(OrderRepository.class, name);
            Query q = m.getAnnotation(Query.class);
            assertNotNull(q, "Missing @Query on " + name);
            String body = q.value();
            if (q.nativeQuery()) {
                assertTrue(body.contains("o.total_amount > 0"), name + " must exclude 0đ free orders");
            } else {
                assertTrue(body.contains("o.totalAmount > 0"), name + " must exclude 0đ free orders");
            }
        }

        // Đảm bảo các query tách riêng đơn miễn phí 0đ chỉ lọc COALESCE(o.totalAmount, 0) <= 0
        for (String name : List.of("countFreeOrdersBetween", "sumFreeOrderCostBetween", "sumFreeOrderOriginalValueBetween")) {
            Query q = findMethodByName(OrderRepository.class, name).getAnnotation(Query.class);
            assertNotNull(q);
            assertTrue(q.value().contains("COALESCE(o.totalAmount, 0) <= 0"), name + " must match 0đ orders only");
        }
        for (String name : List.of("sumFreeQuantityBetween", "sumFreeQuantityByProductBetween", "countFreeOrdersByProductBetween", "sumFreeCostByProductBetween")) {
            Query q = findMethodByName(OrderItemRepository.class, name).getAnnotation(Query.class);
            assertNotNull(q);
            assertTrue(q.value().contains("COALESCE(o.totalAmount, 0) <= 0"), name + " must match 0đ orders only");
        }
    }

    @Test
    void orderDetailDto_includesCostTotalForAutoManualAndApiOrders() {
        OrderTable order = OrderTable.builder()
                .id(1L)
                .orderCode("ORD_VOUCHER1")
                .subtotalAmount(new BigDecimal("100000"))
                .discountAmount(new BigDecimal("40000"))
                .totalAmount(new BigDecimal("60000"))
                .costTotal(new BigDecimal("70000"))
                .voucherCode("SALE40")
                .status("COMPLETED")
                .deliveryMode("AUTO")
                .paymentMethod("WALLET")
                .build();

        OrderDetailDto dto = OrderDetailDto.fromEntity(order);
        assertEquals(0, new BigDecimal("60000").compareTo(dto.getTotalAmount()));
        assertEquals(0, new BigDecimal("70000").compareTo(dto.getCostTotal()));
        assertEquals(0, new BigDecimal("40000").compareTo(dto.getDiscountAmount()));
        // Lãi thực tế = 60k - 70k = -10k (lỗ 10k do mã giảm sâu)
        assertEquals(0, new BigDecimal("-10000").compareTo(dto.getTotalAmount().subtract(dto.getCostTotal())));
    }

    private static Method findMethodByName(Class<?> clazz, String name) {
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.getName().equals(name)) return m;
        }
        fail("Method not found: " + name);
        return null;
    }

    private static void assertBalancedParentheses(String label, String expr) {
        int depth = 0;
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                assertTrue(depth >= 0, "Unbalanced ')' in " + label);
            }
        }
        assertEquals(0, depth, "Unbalanced '(' in " + label);
    }
}
