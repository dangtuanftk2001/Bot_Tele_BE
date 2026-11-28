package com.botshop.order.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.product.entity.Product;
import com.botshop.supplier.client.QuangTrucApiClient;
import com.botshop.supplier.client.SupplierApiClient;
import com.botshop.supplier.dto.QuangTrucApiDtos;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.entity.SupplierSeat;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.supplier.repository.SupplierSeatRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Group 4 — Quét và nhắc gia hạn / sắp hết hạn cho:
 * 1) Ghế ChatGPT Business (bảng {@code supplier_seat}, nguồn QuangTruc) — tự làm mới hạn từ API nguồn định kỳ.
 * 2) Các đơn hàng đã hoàn tất của sản phẩm có thời hạn cụ thể ({@code product.durationDays} hoặc nhận diện từ tên SP như 1M, W30, 3 tháng, 1 năm...).
 *
 * Nhắc theo 3 mốc không lặp lại: 3D (≤ 3 ngày), 1D (≤ 24 giờ), EXPIRED (vừa hết hạn trong 3 ngày gần đây).
 */
@Slf4j
@Service
public class RenewalReminderService {

    public static final String STAGE_3D = "3D";
    public static final String STAGE_1D = "1D";
    public static final String STAGE_EXPIRED = "EXPIRED";

    private static final int MAX_ITEMS_PER_MESSAGE = 10;
    private static final long QUANGTRUC_REFRESH_INTERVAL_MS = 2L * 60 * 60 * 1000;
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DISPLAY_DT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter SQL_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter VN_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String MD_UNSAFE = "*_`[]";

    private static final Pattern PATTERN_WARRANTY_DAYS =
            Pattern.compile("(?i)(?<![A-Za-z0-9])W(\\d{1,4})(?![A-Za-z0-9])");
    private static final Pattern PATTERN_YEARS =
            Pattern.compile("(?iu)(?<![A-Za-z0-9])(\\d{1,2})\\s*(?:năm|nam|years?|yrs?|y)(?![A-Za-z0-9])");
    private static final Pattern PATTERN_MONTHS_WORD =
            Pattern.compile("(?iu)(?<![A-Za-z0-9])(\\d{1,2})\\s*(?:tháng|thang|months?|mos?)(?![A-Za-z0-9])");
    private static final Pattern PATTERN_MONTHS_SHORT =
            Pattern.compile("(?i)(?<![A-Za-z0-9])(1|2|3|6|12|24)\\s*m(?![A-Za-z0-9])(?!\\s*(?:token|tokens|credit|credits|point|points|view|views|xu|sub|follow))");
    private static final Pattern PATTERN_WEEKS =
            Pattern.compile("(?iu)(?<![A-Za-z0-9])(\\d{1,2})\\s*(?:tuần|tuan|weeks?|wks?)(?![A-Za-z0-9])");
    private static final Pattern PATTERN_DAYS_WORD =
            Pattern.compile("(?iu)(?<![A-Za-z0-9])(\\d{1,4})\\s*(?:ngày|ngay|days?)(?![A-Za-z0-9])");
    private static final Pattern PATTERN_DAYS_SHORT =
            Pattern.compile("(?i)(?<![.,0-9A-Za-z])(7|14|15|30|60|90|180|365)\\s*d(?![A-Za-z0-9])");

    private final BotConfig botConfig;
    private final BotMessageSender messageSender;
    private final SupplierSeatRepository supplierSeatRepository;
    private final OrderRepository orderRepository;
    private final TelegramCustomerRepository telegramCustomerRepository;
    private final SupplierConfigRepository supplierConfigRepository;
    private final QuangTrucApiClient quangTrucApiClient;

    private volatile long lastQuangTrucRefreshMs = 0L;

    public record ScanSummary(int checkedSeats, int checkedOrders, int alertsSent, String message) {}

    private record AlertEntry(
            String stage,
            LocalDateTime expiresAt,
            String title,
            String refCode,
            String email,
            String customerDisplay,
            String extraNote,
            SupplierSeat seatToMark,
            OrderTable orderToMark
    ) {}

    @Autowired
    public RenewalReminderService(
            BotConfig botConfig,
            BotMessageSender messageSender,
            SupplierSeatRepository supplierSeatRepository,
            OrderRepository orderRepository,
            @Autowired(required = false) TelegramCustomerRepository telegramCustomerRepository,
            @Autowired(required = false) SupplierConfigRepository supplierConfigRepository,
            @Autowired(required = false) QuangTrucApiClient quangTrucApiClient) {
        this.botConfig = botConfig;
        this.messageSender = messageSender;
        this.supplierSeatRepository = supplierSeatRepository;
        this.orderRepository = orderRepository;
        this.telegramCustomerRepository = telegramCustomerRepository;
        this.supplierConfigRepository = supplierConfigRepository;
        this.quangTrucApiClient = quangTrucApiClient;
    }

    public ScanSummary scanAndNotify(boolean forceRemoteRefresh) {
        return scanAndNotifyAt(LocalDateTime.now(), forceRemoteRefresh);
    }

    ScanSummary scanAndNotifyAt(LocalDateTime now, boolean forceRemoteRefresh) {
        Long targetGroupId = botConfig != null ? botConfig.getRenewalGroupChatId() : null;
        if (targetGroupId == null) {
            return new ScanSummary(0, 0, 0, "Chưa cấu hình Group 4 (Đơn hàng cần gia hạn).");
        }
        if (messageSender == null) {
            return new ScanSummary(0, 0, 0, "Bot Telegram chưa sẵn sàng để gửi thông báo.");
        }

        long nowMs = System.currentTimeMillis();
        if (forceRemoteRefresh || (nowMs - lastQuangTrucRefreshMs >= QUANGTRUC_REFRESH_INTERVAL_MS)) {
            refreshQuangTrucSeatsQuietly();
            lastQuangTrucRefreshMs = nowMs;
        }

        Map<Long, TelegramCustomer> customerCache = new HashMap<>();
        List<AlertEntry> alerts = new ArrayList<>();
        Set<Long> trackedLocalOrderIds = new HashSet<>();

        // 1. Quét ghế ChatGPT Business (supplier_seat)
        List<SupplierSeat> seats = supplierSeatRepository != null ? supplierSeatRepository.findAll() : List.of();
        for (SupplierSeat seat : seats) {
            if (seat == null) continue;
            if (seat.getLocalOrderId() != null) {
                trackedLocalOrderIds.add(seat.getLocalOrderId());
            }
            if ("cancelled".equalsIgnoreCase(seat.getStatus()) || "refunded".equalsIgnoreCase(seat.getStatus())) {
                continue;
            }
            LocalDateTime expiresAt = parseFlexibleDateTime(seat.getExpiresAt());
            if (expiresAt == null) continue;

            String stage = resolveExpiryStage(now, expiresAt);
            if (stage == null || !shouldNotifyStage(seat.getLastExpiryNotifiedStage(), stage)) {
                continue;
            }

            TelegramCustomer cust = resolveCustomer(seat.getCustomerTelegramId(), customerCache);
            String customerDisplay = formatCustomer(cust, null, null, seat.getCustomerTelegramId());
            alerts.add(new AlertEntry(
                    stage,
                    expiresAt,
                    "ChatGPT Business (Ghế gia hạn)",
                    seat.getRemoteOrderId(),
                    seat.getEmail(),
                    customerDisplay,
                    null,
                    seat,
                    null
            ));
        }

        // 2. Quét đơn hàng đã hoàn tất có thời hạn gói (durationDays hoặc nhận diện từ tên SP)
        List<OrderTable> orders = orderRepository != null
                ? orderRepository.findCompletedOrdersCreatedSince(now.minusDays(400))
                : List.of();
        int checkedTimedOrders = 0;
        for (OrderTable order : orders) {
            if (order == null || order.getCreatedAt() == null) continue;
            if (order.getId() != null && trackedLocalOrderIds.contains(order.getId())) continue;
            String orderType = order.getOrderType();
            if ("BUFF_TOKEN".equalsIgnoreCase(orderType) || "QUANGTRUC_RENEW".equalsIgnoreCase(orderType)) {
                continue;
            }

            List<OrderItem> items = order.getItems();
            if (items == null || items.isEmpty()) continue;

            Integer durationDays = null;
            StringBuilder productNames = new StringBuilder();
            for (OrderItem item : items) {
                if (item == null || item.getProduct() == null) continue;
                Product p = item.getProduct();
                Integer d = resolveDurationDays(p);
                if (d != null && d > 0 && (durationDays == null || d < durationDays)) {
                    durationDays = d;
                }
                if (p.getName() != null && !p.getName().isBlank()) {
                    if (!productNames.isEmpty()) productNames.append(", ");
                    productNames.append(p.getName().trim());
                }
            }
            if (durationDays == null || durationDays <= 0) continue;
            checkedTimedOrders++;

            LocalDateTime expiresAt = order.getCreatedAt().plusDays(durationDays);
            String stage = resolveExpiryStage(now, expiresAt);
            if (stage == null || !shouldNotifyStage(order.getRenewalNotifiedStage(), stage)) {
                continue;
            }

            String customerDisplay = formatCustomer(
                    order.getCustomer(),
                    order.getCustomerUsername(),
                    order.getCustomerFullName(),
                    order.getCustomerTelegramId()
            );
            String email = (order.getInviteEmails() != null && !order.getInviteEmails().isBlank())
                    ? order.getInviteEmails().replace("\n", ", ").trim()
                    : null;
            alerts.add(new AlertEntry(
                    stage,
                    expiresAt,
                    productNames.isEmpty() ? "Đơn hàng có thời hạn" : productNames.toString(),
                    order.getOrderCode(),
                    email,
                    customerDisplay,
                    "Thời hạn gói: " + durationDays + " ngày",
                    null,
                    order
            ));
        }

        if (alerts.isEmpty()) {
            return new ScanSummary(
                    seats.size(),
                    checkedTimedOrders,
                    0,
                    String.format("Đã quét %d ghế gia hạn và %d đơn có thời hạn — hiện chưa có đơn nào đến mốc nhắc mới.",
                            seats.size(), checkedTimedOrders)
            );
        }

        alerts.sort(Comparator
                .comparingInt((AlertEntry a) -> -stageRank(a.stage()))
                .thenComparing(AlertEntry::expiresAt));

        int totalPages = (alerts.size() + MAX_ITEMS_PER_MESSAGE - 1) / MAX_ITEMS_PER_MESSAGE;
        int sentCount = 0;

        for (int page = 0; page < totalPages; page++) {
            int from = page * MAX_ITEMS_PER_MESSAGE;
            int to = Math.min(from + MAX_ITEMS_PER_MESSAGE, alerts.size());
            List<AlertEntry> chunk = alerts.subList(from, to);
            String message = formatAlertChunk(chunk, now, page + 1, totalPages);
            try {
                messageSender.sendMessageToUser(targetGroupId, message);
                persistNotifiedStages(chunk);
                sentCount += chunk.size();
            } catch (Exception ex) {
                log.warn("Không thể gửi cảnh báo gia hạn tới group {}: {}", targetGroupId, ex.getMessage());
            }
        }

        return new ScanSummary(
                seats.size(),
                checkedTimedOrders,
                sentCount,
                String.format("Đã quét %d ghế và %d đơn có thời hạn — đã gửi %d cảnh báo cần gia hạn tới Group 4.",
                        seats.size(), checkedTimedOrders, sentCount)
        );
    }

    private void persistNotifiedStages(List<AlertEntry> chunk) {
        List<SupplierSeat> seatsToSave = new ArrayList<>();
        List<OrderTable> ordersToSave = new ArrayList<>();
        for (AlertEntry entry : chunk) {
            if (entry.seatToMark() != null) {
                entry.seatToMark().setLastExpiryNotifiedStage(entry.stage());
                seatsToSave.add(entry.seatToMark());
            }
            if (entry.orderToMark() != null) {
                entry.orderToMark().setRenewalNotifiedStage(entry.stage());
                ordersToSave.add(entry.orderToMark());
            }
        }
        if (!seatsToSave.isEmpty() && supplierSeatRepository != null) {
            supplierSeatRepository.saveAll(seatsToSave);
        }
        if (!ordersToSave.isEmpty() && orderRepository != null) {
            orderRepository.saveAll(ordersToSave);
        }
    }

    private void refreshQuangTrucSeatsQuietly() {
        if (supplierConfigRepository == null || quangTrucApiClient == null || supplierSeatRepository == null) {
            return;
        }
        try {
            List<SupplierConfig> suppliers = supplierConfigRepository.findByIsActiveTrue();
            for (SupplierConfig supplier : suppliers) {
                if (!QuangTrucApiClient.PROVIDER_TYPE.equalsIgnoreCase(supplier.getProviderType())) {
                    continue;
                }
                if (supplier.getApiKeyEncrypted() == null || supplier.getApiKeyEncrypted().isBlank()) {
                    continue;
                }
                refreshSingleQuangTrucSupplier(supplier);
            }
        } catch (Exception ex) {
            log.debug("Bỏ qua lỗi làm mới danh sách ghế QuangTruc trước khi quét gia hạn: {}", ex.getMessage());
        }
    }

    private void refreshSingleQuangTrucSupplier(SupplierConfig supplier) {
        List<SupplierSeat> updated = new ArrayList<>();
        for (int page = 1; page <= 5; page++) {
            SupplierApiClient.HttpCallResult<QuangTrucApiDtos.CustomersResponse> res =
                    quangTrucApiClient.getCustomers(supplier, null, page, 200);
            if (!res.is2xx() || res.body() == null || !res.body().isSuccess() || res.body().getCustomers() == null) {
                break;
            }
            for (QuangTrucApiDtos.CustomerSeat remote : res.body().getCustomers()) {
                if (remote == null) continue;
                Optional<SupplierSeat> found = Optional.empty();
                if (remote.getOrderId() != null && !remote.getOrderId().isBlank()) {
                    found = supplierSeatRepository.findBySupplierIdAndRemoteOrderId(
                            supplier.getId(), remote.getOrderId().trim());
                }
                if (found.isEmpty() && remote.getEmail() != null && !remote.getEmail().isBlank()) {
                    found = supplierSeatRepository.findFirstBySupplierIdAndEmailIgnoreCaseOrderByUpdatedAtDesc(
                            supplier.getId(), remote.getEmail().trim());
                }
                if (found.isEmpty()) continue;

                SupplierSeat local = found.get();
                boolean changed = false;
                if (remote.getExpiresAt() != null && !remote.getExpiresAt().isBlank()
                        && !remote.getExpiresAt().trim().equals(local.getExpiresAt())) {
                    local.setExpiresAt(remote.getExpiresAt().trim());
                    // Nếu hạn sử dụng đã thay đổi (vừa gia hạn ngoài hệ thống) -> reset mốc nhắc
                    local.setLastExpiryNotifiedStage(null);
                    changed = true;
                }
                if (remote.getStatus() != null && !remote.getStatus().isBlank()
                        && !remote.getStatus().trim().equalsIgnoreCase(local.getStatus())) {
                    local.setStatus(remote.getStatus().trim());
                    changed = true;
                }
                if (changed) {
                    updated.add(local);
                }
            }
            Integer totalPages = res.body().getTotalPages();
            if (totalPages == null || page >= totalPages) {
                break;
            }
        }
        if (!updated.isEmpty()) {
            supplierSeatRepository.saveAll(updated);
        }
    }

    /**
     * Xác định số ngày thời hạn của sản phẩm:
     * ưu tiên trường {@code product.durationDays}, nếu null sẽ tự nhận diện từ tên sản phẩm
     * (VD: {@code W30}, {@code 1M}, {@code 3 tháng}, {@code 1 năm}, {@code 14 ngày}, {@code 7d}).
     */
    public static Integer resolveDurationDays(Product product) {
        if (product == null) return null;
        if (product.getDurationDays() != null && product.getDurationDays() > 0) {
            return product.getDurationDays();
        }
        return parseDurationDaysFromName(product.getName());
    }

    public static Integer parseDurationDaysFromName(String name) {
        if (name == null || name.isBlank()) return null;
        String text = name.trim();

        Matcher w = PATTERN_WARRANTY_DAYS.matcher(text);
        if (w.find()) {
            int days = safeParseInt(w.group(1));
            if (days >= 1 && days <= 1825) return days;
        }

        Matcher y = PATTERN_YEARS.matcher(text);
        if (y.find()) {
            int years = safeParseInt(y.group(1));
            if (years >= 1 && years <= 10) return years * 365;
        }

        Matcher mw = PATTERN_MONTHS_WORD.matcher(text);
        if (mw.find()) {
            int months = safeParseInt(mw.group(1));
            if (months >= 1 && months <= 60) return months * 30;
        }

        Matcher ms = PATTERN_MONTHS_SHORT.matcher(text);
        if (ms.find()) {
            int months = safeParseInt(ms.group(1));
            if (months >= 1 && months <= 24) return months * 30;
        }

        Matcher wk = PATTERN_WEEKS.matcher(text);
        if (wk.find()) {
            int weeks = safeParseInt(wk.group(1));
            if (weeks >= 1 && weeks <= 52) return weeks * 7;
        }

        Matcher dw = PATTERN_DAYS_WORD.matcher(text);
        if (dw.find()) {
            int days = safeParseInt(dw.group(1));
            if (days >= 1 && days <= 1825) return days;
        }

        Matcher ds = PATTERN_DAYS_SHORT.matcher(text);
        if (ds.find()) {
            int days = safeParseInt(ds.group(1));
            if (days >= 1 && days <= 365) return days;
        }

        return null;
    }

    public static String resolveExpiryStage(LocalDateTime now, LocalDateTime expiresAt) {
        if (now == null || expiresAt == null) return null;
        if (expiresAt.isAfter(now.plusDays(3))) {
            return null;
        }
        if (!expiresAt.isAfter(now)) {
            if (expiresAt.isBefore(now.minusDays(3))) {
                return null;
            }
            return STAGE_EXPIRED;
        }
        if (!expiresAt.isAfter(now.plusHours(24))) {
            return STAGE_1D;
        }
        return STAGE_3D;
    }

    public static boolean shouldNotifyStage(String lastStage, String targetStage) {
        return stageRank(targetStage) > stageRank(lastStage);
    }

    private static int stageRank(String stage) {
        if (stage == null || stage.isBlank()) return 0;
        return switch (stage.trim().toUpperCase(Locale.ROOT)) {
            case STAGE_3D -> 1;
            case STAGE_1D -> 2;
            case STAGE_EXPIRED -> 3;
            default -> 0;
        };
    }

    public static LocalDateTime parseFlexibleDateTime(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim();
        try {
            return OffsetDateTime.parse(s)
                    .atZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDateTime();
        } catch (Exception ignored) {
        }
        try {
            return Instant.parse(s).atZone(ZoneId.systemDefault()).toLocalDateTime();
        } catch (Exception ignored) {
        }
        try {
            return LocalDateTime.parse(s);
        } catch (Exception ignored) {
        }
        try {
            return LocalDateTime.parse(s, SQL_DT);
        } catch (Exception ignored) {
        }
        try {
            return LocalDate.parse(s).atTime(23, 59, 59);
        } catch (Exception ignored) {
        }
        try {
            return LocalDate.parse(s, VN_DATE).atTime(23, 59, 59);
        } catch (Exception ignored) {
        }
        return null;
    }

    private String formatAlertChunk(List<AlertEntry> chunk, LocalDateTime now, int page, int totalPages) {
        StringBuilder sb = new StringBuilder();
        sb.append("🔄 *ĐƠN HÀNG SẮP HẾT HẠN / CẦN GIA HẠN*");
        if (totalPages > 1) {
            sb.append(" _(").append(page).append("/").append(totalPages).append(")_");
        }
        sb.append("\n\n");

        for (AlertEntry entry : chunk) {
            String badge = switch (entry.stage()) {
                case STAGE_EXPIRED -> "🔴 *VỪA HẾT HẠN*";
                case STAGE_1D -> "🟠 *CÒN DƯỚI 24 GIỜ*";
                default -> "🟡 *SẮP HẾT HẠN (≤ 3 NGÀY)*";
            };
            String vnExpiry = entry.expiresAt()
                    .atZone(ZoneId.systemDefault())
                    .withZoneSameInstant(VN_ZONE)
                    .format(DISPLAY_DT);

            sb.append(badge).append(" • *").append(sanitize(entry.title())).append("*\n");
            if (entry.refCode() != null && !entry.refCode().isBlank()) {
                sb.append("   • Mã đơn: `").append(entry.refCode().replace("`", "'")).append("`\n");
            }
            if (entry.email() != null && !entry.email().isBlank()) {
                sb.append("   • Email: `").append(truncate(entry.email().replace("`", "'"), 160)).append("`\n");
            }
            sb.append("   • Khách: ").append(entry.customerDisplay()).append("\n");
            sb.append("   • Hạn dùng: *").append(vnExpiry).append("* (")
                    .append(formatRemaining(now, entry.expiresAt())).append(")\n");
            if (entry.extraNote() != null && !entry.extraNote().isBlank()) {
                sb.append("   • _").append(sanitize(entry.extraNote())).append("_\n");
            }
            sb.append("\n");
        }
        return sb.toString().trim();
    }

    private static String formatRemaining(LocalDateTime now, LocalDateTime expiresAt) {
        Duration d = Duration.between(now, expiresAt);
        if (d.isNegative() || d.isZero()) {
            long agoHours = Math.abs(d.toHours());
            if (agoHours < 1) return "vừa hết hạn";
            if (agoHours < 24) return "quá hạn " + agoHours + " giờ";
            return "quá hạn " + (agoHours / 24) + " ngày";
        }
        long hours = d.toHours();
        if (hours < 1) {
            return "còn " + Math.max(1, d.toMinutes()) + " phút";
        }
        if (hours < 24) {
            return "còn " + hours + " giờ";
        }
        long days = hours / 24;
        long remHours = hours % 24;
        return remHours > 0 ? ("còn " + days + " ngày " + remHours + " giờ") : ("còn " + days + " ngày");
    }

    private TelegramCustomer resolveCustomer(Long tgId, Map<Long, TelegramCustomer> cache) {
        if (tgId == null || telegramCustomerRepository == null) return null;
        return cache.computeIfAbsent(tgId, id -> telegramCustomerRepository.findByTelegramId(id).orElse(null));
    }

    private String formatCustomer(TelegramCustomer customer, String orderUsername, String orderFullName, Long fallbackTgId) {
        String username = (orderUsername != null && !orderUsername.isBlank())
                ? orderUsername
                : (customer != null ? customer.getUsername() : null);
        String fullName = (orderFullName != null && !orderFullName.isBlank())
                ? orderFullName
                : (customer != null ? customer.getFirstName() : null);
        Long tgId = fallbackTgId != null ? fallbackTgId : (customer != null ? customer.getTelegramId() : null);

        String safeUser = username != null ? username.trim().replace("`", "") : "";
        String safeName = sanitize(fullName);
        if (!safeUser.isEmpty() && !safeName.isEmpty()) {
            return "`@" + safeUser + "` (" + safeName + (tgId != null ? " — `" + tgId + "`" : "") + ")";
        }
        if (!safeUser.isEmpty()) {
            return "`@" + safeUser + "`" + (tgId != null ? " (`" + tgId + "`)" : "");
        }
        if (!safeName.isEmpty()) {
            return safeName + (tgId != null ? " (`" + tgId + "`)" : "");
        }
        return tgId != null ? "ID: `" + tgId + "`" : "Không rõ";
    }

    private static int safeParseInt(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (MD_UNSAFE.indexOf(c) < 0) sb.append(c);
        }
        return sb.toString().trim();
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) return s;
        return s.substring(0, max) + "...";
    }
}
