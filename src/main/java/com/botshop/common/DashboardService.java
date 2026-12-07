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
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.wallet.repository.WalletRepository;
import org.springframework.beans.factory.annotation.Autowired;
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

    public static final Set<String> REVENUE_STATUSES = Set.of(
            "COMPLETED", "PAID", "DELIVERY_PENDING", "PAID_MANUAL_PENDING", "SUPPLIER_PENDING",
            "DELIVERY_FAILED", "DELIVERY_REVIEW_REQUIRED", "SUPPLIER_REVIEW_REQUIRED"
    );
    public static final Set<String> ATTENTION_STATUSES = Set.of(
            "DELIVERY_FAILED", "PAID_REVIEW_REQUIRED", "DELIVERY_REVIEW_REQUIRED", "SUPPLIER_REVIEW_REQUIRED"
    );
    public static final long LOW_STOCK_THRESHOLD = 3L;
    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Bangkok");

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final TelegramCustomerRepository customerRepository;
    private final AccountRepository accountRepository;
    private final ProductRepository productRepository;
    private final WalletRepository walletRepository;
    private final SupplierConfigRepository supplierConfigRepository;

    public DashboardService(OrderRepository orderRepository,
                            OrderItemRepository orderItemRepository,
                            TelegramCustomerRepository customerRepository,
                            AccountRepository accountRepository,
                            ProductRepository productRepository) {
        this(orderRepository, orderItemRepository, customerRepository, accountRepository, productRepository, null, null);
    }

    @Autowired
    public DashboardService(OrderRepository orderRepository,
                            OrderItemRepository orderItemRepository,
                            TelegramCustomerRepository customerRepository,
                            AccountRepository accountRepository,
                            ProductRepository productRepository,
                            @Autowired(required = false) WalletRepository walletRepository,
                            @Autowired(required = false) SupplierConfigRepository supplierConfigRepository) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.customerRepository = customerRepository;
        this.accountRepository = accountRepository;
        this.productRepository = productRepository;
        this.walletRepository = walletRepository;
        this.supplierConfigRepository = supplierConfigRepository;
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
        // Hibernate bind tham số LocalDateTime theo JVM default timezone (Asia/Ho_Chi_Minh) rồi JDBC serverTimezone=UTC
        // tự quy đổi sang UTC khi gửi xuống MySQL/TiDB — dùng ZoneId.systemDefault() để tránh bị trừ 7 tiếng hai lần.
        LocalDateTime startOfDayDb = toDbLocalDateTime(startOfDayVN.toInstant());
        LocalDateTime endOfDayDb = toDbLocalDateTime(startOfDayVN.plusDays(1).toInstant());

        stats.put("revenueToday", orderRepository.sumRevenueBetween(startOfDayDb, endOfDayDb, REVENUE_STATUSES));
        stats.put("ordersToday", orderRepository.countCreatedOrdersBetween(startOfDayDb, endOfDayDb));
        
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
        LocalDateTime dbStart = toDbLocalDateTime(startInstant);
        LocalDateTime dbEnd = toDbLocalDateTime(endInstant);

        Instant prevStartInstant = startInstant.minus(duration);
        Instant prevEndInstant = startInstant;
        LocalDateTime prevDbStart = toDbLocalDateTime(prevStartInstant);
        LocalDateTime prevDbEnd = toDbLocalDateTime(prevEndInstant);

        // 1. Chỉ số kỳ hiện tại (chỉ tính đơn bán có doanh thu > 0; tách riêng đơn miễn phí 0đ)
        BigDecimal periodRevenue = zeroIfNull(orderRepository.sumRevenueBetween(dbStart, dbEnd, REVENUE_STATUSES));
        BigDecimal periodCost = zeroIfNull(orderRepository.sumCostBetween(dbStart, dbEnd, REVENUE_STATUSES));
        BigDecimal periodProfit = periodRevenue.subtract(periodCost);
        BigDecimal periodDiscount = zeroIfNull(orderRepository.sumDiscountBetween(dbStart, dbEnd, REVENUE_STATUSES));
        Long periodOrders = zeroIfNull(orderRepository.countCreatedOrdersBetween(dbStart, dbEnd));
        Long periodPaidOrders = zeroIfNull(orderRepository.countPaidOrdersBetween(dbStart, dbEnd, REVENUE_STATUSES));
        Long ordersMissingCostCount = zeroIfNull(orderRepository.countPaidOrdersMissingCostBetween(dbStart, dbEnd, REVENUE_STATUSES));

        Long freeOrderCount = zeroIfNull(orderRepository.countFreeOrdersBetween(dbStart, dbEnd, REVENUE_STATUSES));
        Long freeItemQuantity = zeroIfNull(orderItemRepository.sumFreeQuantityBetween(dbStart, dbEnd, REVENUE_STATUSES));
        BigDecimal freeOrderCost = zeroIfNull(orderRepository.sumFreeOrderCostBetween(dbStart, dbEnd, REVENUE_STATUSES));
        BigDecimal freeOrderOriginalValue = zeroIfNull(orderRepository.sumFreeOrderOriginalValueBetween(dbStart, dbEnd, REVENUE_STATUSES));

        // 2. Chỉ số kỳ trước & Tăng trưởng
        BigDecimal prevPeriodRevenue = zeroIfNull(orderRepository.sumRevenueBetween(prevDbStart, prevDbEnd, REVENUE_STATUSES));
        BigDecimal prevPeriodCost = zeroIfNull(orderRepository.sumCostBetween(prevDbStart, prevDbEnd, REVENUE_STATUSES));
        BigDecimal prevPeriodProfit = prevPeriodRevenue.subtract(prevPeriodCost);
        Long prevPeriodOrders = zeroIfNull(orderRepository.countCreatedOrdersBetween(prevDbStart, prevDbEnd));

        BigDecimal growthRevenueRate = calculateGrowth(periodRevenue, prevPeriodRevenue);
        BigDecimal growthProfitRate = calculateGrowth(periodProfit, prevPeriodProfit);
        BigDecimal growthOrdersRate = calculateGrowth(BigDecimal.valueOf(periodOrders), BigDecimal.valueOf(prevPeriodOrders));

        BigDecimal profitMarginRate = periodRevenue.signum() > 0
                ? periodProfit.multiply(BigDecimal.valueOf(100)).divide(periodRevenue, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal averageOrderValue = periodPaidOrders > 0
                ? periodRevenue.divide(BigDecimal.valueOf(periodPaidOrders), 0, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal conversionRate = periodOrders > 0
                ? BigDecimal.valueOf(periodPaidOrders).multiply(BigDecimal.valueOf(100))
                        .divide(BigDecimal.valueOf(periodOrders), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        // 3. Chỉ số toàn sàn & cảnh báo vận hành
        BigDecimal totalRevenueAllTime = zeroIfNull(orderRepository.sumRevenueByStatuses(REVENUE_STATUSES));
        long totalOrdersAllTime = orderRepository.count();
        long totalCustomersAllTime = customerRepository.count();
        long availableAccounts = accountRepository.countByStatus("AVAILABLE");
        BigDecimal totalWalletBalance = walletRepository != null ? zeroIfNull(walletRepository.sumAllBalances()) : BigDecimal.ZERO;

        long manualPendingOrders = orderRepository.countByStatus("PAID_MANUAL_PENDING");
        long attentionOrders = orderRepository.countByStatusIn(ATTENTION_STATUSES);
        long lowStockProducts = productRepository.countActiveLowStockProducts(LOW_STOCK_THRESHOLD);

        BigDecimal supplierBalanceVnd = null;
        BigDecimal supplierLowBalanceThresholdVnd = null;
        if (supplierConfigRepository != null) {
            List<SupplierConfig> activeSuppliers = supplierConfigRepository.findByIsActiveTrue();
            if (activeSuppliers != null && !activeSuppliers.isEmpty()) {
                BigDecimal totalSupBalance = BigDecimal.ZERO;
                boolean hasAnyBalance = false;
                BigDecimal lowestAlertBalance = null;
                BigDecimal lowestAlertThreshold = null;
                for (SupplierConfig s : activeSuppliers) {
                    if (s.getLastBalanceVnd() != null) {
                        totalSupBalance = totalSupBalance.add(s.getLastBalanceVnd());
                        hasAnyBalance = true;
                        BigDecimal th = s.getLowBalanceThresholdVnd();
                        if (th != null && s.getLastBalanceVnd().compareTo(th) <= 0) {
                            if (lowestAlertBalance == null || s.getLastBalanceVnd().compareTo(lowestAlertBalance) < 0) {
                                lowestAlertBalance = s.getLastBalanceVnd();
                                lowestAlertThreshold = th;
                            }
                        }
                    }
                }
                if (lowestAlertBalance != null) {
                    supplierBalanceVnd = lowestAlertBalance;
                    supplierLowBalanceThresholdVnd = lowestAlertThreshold;
                } else if (hasAnyBalance) {
                    supplierBalanceVnd = totalSupBalance;
                    supplierLowBalanceThresholdVnd = activeSuppliers.get(0).getLowBalanceThresholdVnd();
                }
            } else {
                SupplierConfig activeSupplier = supplierConfigRepository.findFirstByIsActiveTrueOrderByIdAsc().orElse(null);
                if (activeSupplier != null) {
                    supplierBalanceVnd = activeSupplier.getLastBalanceVnd();
                    supplierLowBalanceThresholdVnd = activeSupplier.getLowBalanceThresholdVnd();
                }
            }
        }

        // 4. Timeline Aggregate tại Database
        List<DashboardAnalyticsResponse.TimelinePointDto> timeline = buildTimeline(startVN, endVN, dbStart, dbEnd);

        // 5. Top 5 sản phẩm
        List<TopProductProjection> topProductProjections = orderItemRepository.findTopSellingProducts(dbStart, dbEnd, REVENUE_STATUSES, PageRequest.of(0, 5));
        List<DashboardAnalyticsResponse.TopProductDto> topProducts = topProductProjections.stream().map(p -> {
            BigDecimal rev = zeroIfNull(p.getRevenue());
            BigDecimal cost = zeroIfNull(p.getCost());
            return DashboardAnalyticsResponse.TopProductDto.builder()
                    .productId(p.getProductId())
                    .productName(p.getProductName())
                    .quantity(zeroIfNull(p.getQuantity()))
                    .revenue(rev)
                    .cost(cost)
                    .profit(rev.subtract(cost))
                    .build();
        }).toList();

        // 6. Cơ cấu thanh toán
        List<PaymentMethodProjection> paymentProjections = orderRepository.findPaymentMethodStatsBetween(dbStart, dbEnd, REVENUE_STATUSES);
        List<DashboardAnalyticsResponse.PaymentMethodStatDto> paymentStats = paymentProjections.stream().map(p ->
            DashboardAnalyticsResponse.PaymentMethodStatDto.builder()
                .method(p.getPaymentMethod() != null ? p.getPaymentMethod() : "UNKNOWN")
                .orderCount(zeroIfNull(p.getOrderCount()))
                .revenue(zeroIfNull(p.getRevenue()))
                .build()
        ).toList();

        return DashboardAnalyticsResponse.builder()
                .periodRevenue(periodRevenue)
                .periodCost(periodCost)
                .periodProfit(periodProfit)
                .periodDiscount(periodDiscount)
                .periodOrders(periodOrders)
                .periodPaidOrders(periodPaidOrders)
                .freeOrderCount(freeOrderCount)
                .freeItemQuantity(freeItemQuantity)
                .freeOrderCost(freeOrderCost)
                .freeOrderOriginalValue(freeOrderOriginalValue)
                .growthRevenueRate(growthRevenueRate)
                .growthProfitRate(growthProfitRate)
                .growthOrdersRate(growthOrdersRate)
                .profitMarginRate(profitMarginRate)
                .ordersMissingCostCount(ordersMissingCostCount)
                .averageOrderValue(averageOrderValue)
                .conversionRate(conversionRate)
                .totalRevenueAllTime(totalRevenueAllTime)
                .totalOrdersAllTime(totalOrdersAllTime)
                .totalCustomersAllTime(totalCustomersAllTime)
                .availableAccounts(availableAccounts)
                .totalWalletBalance(totalWalletBalance)
                .manualPendingOrders(manualPendingOrders)
                .attentionOrders(attentionOrders)
                .lowStockProducts(lowStockProducts)
                .supplierBalanceVnd(supplierBalanceVnd)
                .supplierLowBalanceThresholdVnd(supplierLowBalanceThresholdVnd)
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
        Map<String, BigDecimal> costMap = new LinkedHashMap<>();
        Map<String, Long> countMap = new LinkedHashMap<>();
        Map<String, String> displayLabelMap = new LinkedHashMap<>();

        List<TimelineBucketProjection> dbBuckets;

        if (isHourly) {
            for (int h = 0; h < 24; h++) {
                String key = String.format("%02d:00", h);
                revenueMap.put(key, BigDecimal.ZERO);
                costMap.put(key, BigDecimal.ZERO);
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
                costMap.put(key, BigDecimal.ZERO);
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
                costMap.put(key, BigDecimal.ZERO);
                countMap.put(key, 0L);
                displayLabelMap.put(key, cursorDate.format(labelFmt));
                cursorDate = cursorDate.plusDays(1);
            }
            dbBuckets = orderRepository.aggregateDailyTimeline(dbStart, dbEnd, REVENUE_STATUSES);
        }

        for (TimelineBucketProjection bucket : dbBuckets) {
            String key = bucket.getBucketKey();
            if (key != null && revenueMap.containsKey(key)) {
                revenueMap.put(key, zeroIfNull(bucket.getRevenue()));
                costMap.put(key, zeroIfNull(bucket.getCost()));
                countMap.put(key, zeroIfNull(bucket.getOrderCount()));
            }
        }

        List<DashboardAnalyticsResponse.TimelinePointDto> list = new ArrayList<>();
        for (String key : revenueMap.keySet()) {
            BigDecimal rev = revenueMap.get(key);
            BigDecimal cost = costMap.get(key);
            list.add(DashboardAnalyticsResponse.TimelinePointDto.builder()
                    .time(displayLabelMap.get(key))
                    .revenue(rev)
                    .cost(cost)
                    .profit(rev.subtract(cost))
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

        LocalDateTime dbStart = toDbLocalDateTime(startInstant);
        LocalDateTime dbEnd = toDbLocalDateTime(endInstant);

        Long totalQty = zeroIfNull(orderItemRepository.sumQuantitySoldByProductBetween(productId, dbStart, dbEnd, REVENUE_STATUSES));
        BigDecimal totalRev = zeroIfNull(orderItemRepository.sumRevenueByProductBetween(productId, dbStart, dbEnd, REVENUE_STATUSES));
        BigDecimal totalCost = zeroIfNull(orderItemRepository.sumCostByProductBetween(productId, dbStart, dbEnd, REVENUE_STATUSES));
        BigDecimal totalProfit = totalRev.subtract(totalCost);
        Long totalOrders = zeroIfNull(orderItemRepository.countOrdersByProductBetween(productId, dbStart, dbEnd, REVENUE_STATUSES));

        Long freeQty = zeroIfNull(orderItemRepository.sumFreeQuantityByProductBetween(productId, dbStart, dbEnd, REVENUE_STATUSES));
        Long freeOrders = zeroIfNull(orderItemRepository.countFreeOrdersByProductBetween(productId, dbStart, dbEnd, REVENUE_STATUSES));
        BigDecimal freeCost = zeroIfNull(orderItemRepository.sumFreeCostByProductBetween(productId, dbStart, dbEnd, REVENUE_STATUSES));

        BigDecimal effectiveCostPrice = "EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode())
                ? (product.getSupplierCostPrice() != null ? product.getSupplierCostPrice() : product.getCostPrice())
                : product.getCostPrice();
        Long warehouseId = product.resolveWarehouseProductId();
        int liveStock = "AUTO".equalsIgnoreCase(product.getDeliveryMode())
                ? (warehouseId != null
                        ? Math.toIntExact(accountRepository.countByProductIdAndStatus(warehouseId, "AVAILABLE"))
                        : 0)
                : (product.getStockCount() != null ? product.getStockCount() : 0);

        List<DashboardAnalyticsResponse.TimelinePointDto> timeline = buildProductTimeline(productId, startVN, endVN, dbStart, dbEnd);

        return ProductAnalyticsResponse.builder()
                .productId(product.getId())
                .productName(product.getName())
                .productSlug(product.getSlug())
                .imageUrl(product.getImageUrl())
                .price(product.getPrice())
                .costPrice(effectiveCostPrice)
                .currentStock(liveStock)
                .totalQuantitySold(totalQty)
                .totalRevenue(totalRev)
                .totalCost(totalCost)
                .totalProfit(totalProfit)
                .totalOrders(totalOrders)
                .freeQuantity(freeQty)
                .freeOrders(freeOrders)
                .freeCost(freeCost)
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
        Map<String, BigDecimal> costMap = new LinkedHashMap<>();
        Map<String, Long> countMap = new LinkedHashMap<>();
        Map<String, String> displayLabelMap = new LinkedHashMap<>();

        List<TimelineBucketProjection> dbBuckets;

        if (isHourly) {
            for (int h = 0; h < 24; h++) {
                String key = String.format("%02d:00", h);
                revenueMap.put(key, BigDecimal.ZERO);
                costMap.put(key, BigDecimal.ZERO);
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
                costMap.put(key, BigDecimal.ZERO);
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
                costMap.put(key, BigDecimal.ZERO);
                countMap.put(key, 0L);
                displayLabelMap.put(key, cursorDate.format(labelFmt));
                cursorDate = cursorDate.plusDays(1);
            }
            dbBuckets = orderItemRepository.aggregateDailyTimelineByProduct(productId, dbStart, dbEnd, REVENUE_STATUSES);
        }

        for (TimelineBucketProjection bucket : dbBuckets) {
            String key = bucket.getBucketKey();
            if (key != null && revenueMap.containsKey(key)) {
                revenueMap.put(key, zeroIfNull(bucket.getRevenue()));
                costMap.put(key, zeroIfNull(bucket.getCost()));
                countMap.put(key, zeroIfNull(bucket.getOrderCount()));
            }
        }

        List<DashboardAnalyticsResponse.TimelinePointDto> list = new ArrayList<>();
        for (String key : revenueMap.keySet()) {
            BigDecimal rev = revenueMap.get(key);
            BigDecimal cost = costMap.get(key);
            list.add(DashboardAnalyticsResponse.TimelinePointDto.builder()
                    .time(displayLabelMap.get(key))
                    .revenue(rev)
                    .cost(cost)
                    .profit(rev.subtract(cost))
                    .orderCount(countMap.get(key))
                    .build());
        }
        return list;
    }

    private BigDecimal calculateGrowth(BigDecimal current, BigDecimal previous) {
        BigDecimal curr = zeroIfNull(current);
        if (previous == null || previous.signum() == 0) {
            return curr.signum() == 0 ? BigDecimal.ZERO : null;
        }
        if (previous.signum() < 0) {
            return null;
        }
        return curr.subtract(previous)
                .multiply(BigDecimal.valueOf(100))
                .divide(previous, 2, RoundingMode.HALF_UP);
    }

    public static LocalDateTime toDbLocalDateTime(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }

    private static BigDecimal zeroIfNull(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    private static long zeroIfNull(Long value) {
        return value != null ? value : 0L;
    }
}
