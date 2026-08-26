package com.botshop.common;

import com.botshop.account.repository.AccountRepository;
import com.botshop.common.dto.DashboardAnalyticsResponse;
import com.botshop.common.dto.ProductAnalyticsResponse;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.repository.projection.PaymentMethodProjection;
import com.botshop.order.repository.projection.TimelineBucketProjection;
import com.botshop.order.repository.projection.TopProductProjection;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class DashboardService {

    public static final Set<String> REVENUE_STATUSES = Set.of("COMPLETED", "DELIVERY_PENDING", "PAID_MANUAL_PENDING", "DELIVERY_FAILED");
    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Bangkok");

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final TelegramCustomerRepository customerRepository;
    private final AccountRepository accountRepository;
    private final ProductRepository productRepository;

    public DashboardService(OrderRepository orderRepository,
                            OrderItemRepository orderItemRepository,
                            TelegramCustomerRepository customerRepository,
                            AccountRepository accountRepository,
                            ProductRepository productRepository) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.customerRepository = customerRepository;
        this.accountRepository = accountRepository;
        this.productRepository = productRepository;
    }

    public Map<String, Object> getDashboardStats() {
        Map<String, Object> stats = new HashMap<>();
        
        stats.put("totalRevenue", orderRepository.sumRevenueByStatuses(REVENUE_STATUSES));
        stats.put("totalOrders", orderRepository.count());
        stats.put("pendingOrders", orderRepository.countByStatus("PENDING"));
        stats.put("completedOrders", orderRepository.countByStatus("COMPLETED"));
        stats.put("totalCustomers", customerRepository.count());
        
        ZonedDateTime nowVN = ZonedDateTime.now(VIETNAM_ZONE);
        ZonedDateTime startOfDayVN = nowVN.toLocalDate().atStartOfDay(VIETNAM_ZONE);
        LocalDateTime startOfDayUTC = LocalDateTime.ofInstant(startOfDayVN.toInstant(), ZoneOffset.UTC);
        LocalDateTime endOfDayUTC = LocalDateTime.ofInstant(startOfDayVN.plusDays(1).toInstant(), ZoneOffset.UTC);

        stats.put("revenueToday", orderRepository.sumRevenueBetween(startOfDayUTC, endOfDayUTC, REVENUE_STATUSES));
        stats.put("ordersToday", orderRepository.countCreatedOrdersBetween(startOfDayUTC, endOfDayUTC));
        
        return stats;
    }

    @Transactional(readOnly = true, timeout = 5)
    public DashboardAnalyticsResponse getDashboardAnalytics(Instant startInstant, Instant endInstant) {
        if ((startInstant == null) != (endInstant == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Phải truyền đồng thời start và end hoặc không truyền cả hai");
        }

        if (startInstant == null) {
            ZonedDateTime nowVN = ZonedDateTime.now(VIETNAM_ZONE);
            ZonedDateTime startVN = nowVN.toLocalDate().minusDays(6).atStartOfDay(VIETNAM_ZONE);
            ZonedDateTime endVN = nowVN.toLocalDate().plusDays(1).atStartOfDay(VIETNAM_ZONE);
            startInstant = startVN.toInstant();
            endInstant = endVN.toInstant();
        }

        if (!startInstant.isBefore(endInstant)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thời gian bắt đầu phải trước thời gian kết thúc");
        }

        ZonedDateTime startVN = startInstant.atZone(VIETNAM_ZONE);
        ZonedDateTime endVN = endInstant.atZone(VIETNAM_ZONE);

        if (endVN.isAfter(startVN.plusYears(1))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Khoảng thời gian tối đa để phân tích là 1 năm");
        }

        Duration duration = Duration.between(startInstant, endInstant);
        LocalDateTime dbStart = LocalDateTime.ofInstant(startInstant, ZoneOffset.UTC);
        LocalDateTime dbEnd = LocalDateTime.ofInstant(endInstant, ZoneOffset.UTC);

        Instant prevStartInstant = startInstant.minus(duration);
        Instant prevEndInstant = startInstant;
        LocalDateTime prevDbStart = LocalDateTime.ofInstant(prevStartInstant, ZoneOffset.UTC);
        LocalDateTime prevDbEnd = LocalDateTime.ofInstant(prevEndInstant, ZoneOffset.UTC);

        // 1. Chỉ số kỳ hiện tại
        BigDecimal periodRevenue = orderRepository.sumRevenueBetween(dbStart, dbEnd, REVENUE_STATUSES);
        Long periodOrders = orderRepository.countCreatedOrdersBetween(dbStart, dbEnd);
        Long periodPaidOrders = orderRepository.countPaidOrdersBetween(dbStart, dbEnd, REVENUE_STATUSES);

        // 2. Chỉ số kỳ trước & Tăng trưởng
        BigDecimal prevPeriodRevenue = orderRepository.sumRevenueBetween(prevDbStart, prevDbEnd, REVENUE_STATUSES);
        Long prevPeriodOrders = orderRepository.countCreatedOrdersBetween(prevDbStart, prevDbEnd);

        BigDecimal growthRevenueRate = calculateGrowth(periodRevenue, prevPeriodRevenue);
        BigDecimal growthOrdersRate = calculateGrowth(BigDecimal.valueOf(periodOrders), BigDecimal.valueOf(prevPeriodOrders));

        // 3. Chỉ số toàn sàn
        BigDecimal totalRevenueAllTime = orderRepository.sumRevenueByStatuses(REVENUE_STATUSES);
        long totalOrdersAllTime = orderRepository.count();
        long totalCustomersAllTime = customerRepository.count();
        long availableAccounts = accountRepository.countByStatus("AVAILABLE");

        // 4. Timeline Aggregate tại Database
        List<DashboardAnalyticsResponse.TimelinePointDto> timeline = buildTimeline(startVN, endVN, dbStart, dbEnd);

        // 5. Top 5 sản phẩm
        List<TopProductProjection> topProductProjections = orderItemRepository.findTopSellingProducts(dbStart, dbEnd, REVENUE_STATUSES, PageRequest.of(0, 5));
        List<DashboardAnalyticsResponse.TopProductDto> topProducts = topProductProjections.stream().map(p -> 
            DashboardAnalyticsResponse.TopProductDto.builder()
                .productId(p.getProductId())
                .productName(p.getProductName())
                .quantity(p.getQuantity())
                .revenue(p.getRevenue())
                .build()
        ).toList();

        // 6. Cơ cấu thanh toán
        List<PaymentMethodProjection> paymentProjections = orderRepository.findPaymentMethodStatsBetween(dbStart, dbEnd, REVENUE_STATUSES);
        List<DashboardAnalyticsResponse.PaymentMethodStatDto> paymentStats = paymentProjections.stream().map(p ->
            DashboardAnalyticsResponse.PaymentMethodStatDto.builder()
                .method(p.getPaymentMethod() != null ? p.getPaymentMethod() : "UNKNOWN")
                .orderCount(p.getOrderCount())
                .revenue(p.getRevenue())
                .build()
        ).toList();

        return DashboardAnalyticsResponse.builder()
                .periodRevenue(periodRevenue)
                .periodOrders(periodOrders)
                .periodPaidOrders(periodPaidOrders)
                .growthRevenueRate(growthRevenueRate)
                .growthOrdersRate(growthOrdersRate)
                .totalRevenueAllTime(totalRevenueAllTime)
                .totalOrdersAllTime(totalOrdersAllTime)
                .totalCustomersAllTime(totalCustomersAllTime)
                .availableAccounts(availableAccounts)
                .timeline(timeline)
                .topProducts(topProducts)
                .paymentStats(paymentStats)
                .build();
    }

    private List<DashboardAnalyticsResponse.TimelinePointDto> buildTimeline(
            ZonedDateTime startVN, ZonedDateTime endVN, LocalDateTime dbStart, LocalDateTime dbEnd) {
        LocalDate startDate = startVN.toLocalDate();
        LocalDate lastIncludedDate = endVN.minusNanos(1).toLocalDate();

        boolean isHourly = startDate.equals(lastIncludedDate);
        long totalDays = ChronoUnit.DAYS.between(startDate, lastIncludedDate) + 1;
        boolean isMonthly = totalDays > 90;

        Map<String, BigDecimal> revenueMap = new LinkedHashMap<>();
        Map<String, Long> countMap = new LinkedHashMap<>();
        Map<String, String> displayLabelMap = new LinkedHashMap<>();

        List<TimelineBucketProjection> dbBuckets;

        if (isHourly) {
            for (int h = 0; h < 24; h++) {
                String key = String.format("%02d:00", h);
                revenueMap.put(key, BigDecimal.ZERO);
                countMap.put(key, 0L);
                displayLabelMap.put(key, key);
            }
            dbBuckets = orderRepository.aggregateHourlyTimeline(dbStart, dbEnd, REVENUE_STATUSES);
        } else if (isMonthly) {
            YearMonth cursorMonth = YearMonth.from(startVN);
            YearMonth endMonth = YearMonth.from(endVN.minusNanos(1));
            DateTimeFormatter keyFmt = DateTimeFormatter.ofPattern("yyyy-MM");
            DateTimeFormatter labelFmt = DateTimeFormatter.ofPattern("MM/yyyy");

            while (!cursorMonth.isAfter(endMonth)) {
                String key = cursorMonth.format(keyFmt);
                revenueMap.put(key, BigDecimal.ZERO);
                countMap.put(key, 0L);
                displayLabelMap.put(key, cursorMonth.format(labelFmt));
                cursorMonth = cursorMonth.plusMonths(1);
            }
            dbBuckets = orderRepository.aggregateMonthlyTimeline(dbStart, dbEnd, REVENUE_STATUSES);
        } else {
            LocalDate cursorDate = startDate;
            DateTimeFormatter keyFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");
            DateTimeFormatter labelFmt = DateTimeFormatter.ofPattern("dd/MM");

            while (!cursorDate.isAfter(lastIncludedDate)) {
                String key = cursorDate.format(keyFmt);
                revenueMap.put(key, BigDecimal.ZERO);
                countMap.put(key, 0L);
                displayLabelMap.put(key, cursorDate.format(labelFmt));
                cursorDate = cursorDate.plusDays(1);
            }
            dbBuckets = orderRepository.aggregateDailyTimeline(dbStart, dbEnd, REVENUE_STATUSES);
        }

        for (TimelineBucketProjection bucket : dbBuckets) {
            String key = bucket.getBucketKey();
            if (key != null && revenueMap.containsKey(key)) {
                revenueMap.put(key, bucket.getRevenue() != null ? bucket.getRevenue() : BigDecimal.ZERO);
                countMap.put(key, bucket.getOrderCount() != null ? bucket.getOrderCount() : 0L);
            }
        }

        List<DashboardAnalyticsResponse.TimelinePointDto> list = new ArrayList<>();
        for (String key : revenueMap.keySet()) {
            list.add(DashboardAnalyticsResponse.TimelinePointDto.builder()
                    .time(displayLabelMap.get(key))
                    .revenue(revenueMap.get(key))
                    .orderCount(countMap.get(key))
                    .build());
        }
        return list;
    }

    @Transactional(readOnly = true, timeout = 5)
    public ProductAnalyticsResponse getProductAnalytics(Long productId, Instant startInstant, Instant endInstant) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy sản phẩm"));

        if ((startInstant == null) != (endInstant == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Phải truyền đồng thời start và end hoặc không truyền cả hai");
        }

        if (startInstant == null) {
            ZonedDateTime nowVN = ZonedDateTime.now(VIETNAM_ZONE);
            ZonedDateTime startVN = nowVN.toLocalDate().minusDays(6).atStartOfDay(VIETNAM_ZONE);
            ZonedDateTime endVN = nowVN.toLocalDate().plusDays(1).atStartOfDay(VIETNAM_ZONE);
            startInstant = startVN.toInstant();
            endInstant = endVN.toInstant();
        }

        if (!startInstant.isBefore(endInstant)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thời gian bắt đầu phải trước thời gian kết thúc");
        }

        ZonedDateTime startVN = startInstant.atZone(VIETNAM_ZONE);
        ZonedDateTime endVN = endInstant.atZone(VIETNAM_ZONE);

        if (endVN.isAfter(startVN.plusYears(1))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Khoảng thời gian tối đa để phân tích là 1 năm");
        }

        LocalDateTime dbStart = LocalDateTime.ofInstant(startInstant, ZoneOffset.UTC);
        LocalDateTime dbEnd = LocalDateTime.ofInstant(endInstant, ZoneOffset.UTC);

        Long totalQty = orderItemRepository.sumQuantitySoldByProductBetween(productId, dbStart, dbEnd, REVENUE_STATUSES);
        BigDecimal totalRev = orderItemRepository.sumRevenueByProductBetween(productId, dbStart, dbEnd, REVENUE_STATUSES);
        Long totalOrders = orderItemRepository.countOrdersByProductBetween(productId, dbStart, dbEnd, REVENUE_STATUSES);

        List<DashboardAnalyticsResponse.TimelinePointDto> timeline = buildProductTimeline(productId, startVN, endVN, dbStart, dbEnd);

        return ProductAnalyticsResponse.builder()
                .productId(product.getId())
                .productName(product.getName())
                .productSlug(product.getSlug())
                .imageUrl(product.getImageUrl())
                .price(product.getPrice())
                .currentStock(product.getStockCount())
                .totalQuantitySold(totalQty != null ? totalQty : 0L)
                .totalRevenue(totalRev != null ? totalRev : BigDecimal.ZERO)
                .totalOrders(totalOrders != null ? totalOrders : 0L)
                .timeline(timeline)
                .build();
    }

    private List<DashboardAnalyticsResponse.TimelinePointDto> buildProductTimeline(
            Long productId, ZonedDateTime startVN, ZonedDateTime endVN, LocalDateTime dbStart, LocalDateTime dbEnd) {
        LocalDate startDate = startVN.toLocalDate();
        LocalDate lastIncludedDate = endVN.minusNanos(1).toLocalDate();

        boolean isHourly = startDate.equals(lastIncludedDate);
        long totalDays = ChronoUnit.DAYS.between(startDate, lastIncludedDate) + 1;
        boolean isMonthly = totalDays > 90;

        Map<String, BigDecimal> revenueMap = new LinkedHashMap<>();
        Map<String, Long> countMap = new LinkedHashMap<>();
        Map<String, String> displayLabelMap = new LinkedHashMap<>();

        List<TimelineBucketProjection> dbBuckets;

        if (isHourly) {
            for (int h = 0; h < 24; h++) {
                String key = String.format("%02d:00", h);
                revenueMap.put(key, BigDecimal.ZERO);
                countMap.put(key, 0L);
                displayLabelMap.put(key, key);
            }
            dbBuckets = orderItemRepository.aggregateHourlyTimelineByProduct(productId, dbStart, dbEnd, REVENUE_STATUSES);
        } else if (isMonthly) {
            YearMonth cursorMonth = YearMonth.from(startVN);
            YearMonth endMonth = YearMonth.from(endVN.minusNanos(1));
            DateTimeFormatter keyFmt = DateTimeFormatter.ofPattern("yyyy-MM");
            DateTimeFormatter labelFmt = DateTimeFormatter.ofPattern("MM/yyyy");

            while (!cursorMonth.isAfter(endMonth)) {
                String key = cursorMonth.format(keyFmt);
                revenueMap.put(key, BigDecimal.ZERO);
                countMap.put(key, 0L);
                displayLabelMap.put(key, cursorMonth.format(labelFmt));
                cursorMonth = cursorMonth.plusMonths(1);
            }
            dbBuckets = orderItemRepository.aggregateMonthlyTimelineByProduct(productId, dbStart, dbEnd, REVENUE_STATUSES);
        } else {
            LocalDate cursorDate = startDate;
            DateTimeFormatter keyFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");
            DateTimeFormatter labelFmt = DateTimeFormatter.ofPattern("dd/MM");

            while (!cursorDate.isAfter(lastIncludedDate)) {
                String key = cursorDate.format(keyFmt);
                revenueMap.put(key, BigDecimal.ZERO);
                countMap.put(key, 0L);
                displayLabelMap.put(key, cursorDate.format(labelFmt));
                cursorDate = cursorDate.plusDays(1);
            }
            dbBuckets = orderItemRepository.aggregateDailyTimelineByProduct(productId, dbStart, dbEnd, REVENUE_STATUSES);
        }

        for (TimelineBucketProjection bucket : dbBuckets) {
            String key = bucket.getBucketKey();
            if (key != null && revenueMap.containsKey(key)) {
                revenueMap.put(key, bucket.getRevenue() != null ? bucket.getRevenue() : BigDecimal.ZERO);
                countMap.put(key, bucket.getOrderCount() != null ? bucket.getOrderCount() : 0L);
            }
        }

        List<DashboardAnalyticsResponse.TimelinePointDto> list = new ArrayList<>();
        for (String key : revenueMap.keySet()) {
            list.add(DashboardAnalyticsResponse.TimelinePointDto.builder()
                    .time(displayLabelMap.get(key))
                    .revenue(revenueMap.get(key))
                    .orderCount(countMap.get(key))
                    .build());
        }
        return list;
    }

    private BigDecimal calculateGrowth(BigDecimal current, BigDecimal previous) {
        if (previous == null || previous.signum() == 0) {
            return (current == null || current.signum() == 0) ? BigDecimal.ZERO : null;
        }
        return current.subtract(previous)
                .multiply(BigDecimal.valueOf(100))
                .divide(previous, 2, RoundingMode.HALF_UP);
    }
}
