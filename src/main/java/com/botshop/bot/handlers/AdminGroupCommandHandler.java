package com.botshop.bot.handlers;

import com.botshop.account.repository.AccountRepository;
import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotShopTelegramBot;
import com.botshop.common.DashboardService;
import com.botshop.common.dto.DashboardAnalyticsResponse;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.repository.projection.TopProductProjection;
import com.botshop.order.util.OrderStatusLabels;
import com.botshop.payment.entity.PaymentWebhookEvent;
import com.botshop.payment.repository.PaymentWebhookEventRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.entity.SupplierRemoteStockSnapshot;
import com.botshop.supplier.repository.SupplierConfigRepository;
import com.botshop.supplier.repository.SupplierRemoteStockSnapshotRepository;
import com.botshop.supplier.service.SupplierSyncService;
import com.botshop.wallet.repository.WalletRepository;
import com.botshop.wallet.repository.WalletTransactionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Xử lý câu lệnh quản trị & hỏi đáp tiếng Việt tự nhiên cho Admin trong các Group thông báo (Group 1, 2, 3)
 * và chat riêng với Admin:
 * - Doanh thu hằng ngày / theo kỳ / theo ngày cụ thể: /dt, /doanhthu, "doanh thu hôm nay"...
 * - Doanh thu từng sản phẩm: /sp, /sanpham, /sp chatgpt, "doanh thu chatgpt 7 ngày"...
 * - Dòng tiền ví: /vi, /dongtien, "dòng tiền hôm nay"...
 * - Hàng chờ xử lý (Group 1): /donloi, /canxuly, "đơn cần xử lý"...
 * - Nguồn API & kho nguồn (Group 2): /nguon, /hangmoi [từ khóa]...
 * - Bảng lệnh nhanh: /lenh, /admin
 */
@Slf4j
@Component
public class AdminGroupCommandHandler {

    public static final String CALLBACK_PREFIX = "ADM_RPT_";
    public static final String CB_MENU = CALLBACK_PREFIX + "MENU";
    public static final String CB_REV_PREFIX = CALLBACK_PREFIX + "REV_";
    public static final String CB_PROD_PREFIX = CALLBACK_PREFIX + "PROD_";
    public static final String CB_CASH_PREFIX = CALLBACK_PREFIX + "CASH_";
    public static final String CB_QUEUE = CALLBACK_PREFIX + "QUEUE";
    public static final String CB_SUPPLIERS = CALLBACK_PREFIX + "SUPPLIERS";
    public static final String CB_ORDER_PREFIX = CALLBACK_PREFIX + "ORD_";
    public static final String CB_SYNC_SUPPLIERS = CALLBACK_PREFIX + "SYNC_SUP";

    private static final long MANUAL_SYNC_COOLDOWN_MS = 30_000L;
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Bangkok");
    private static final DateTimeFormatter DATE_VN = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DATETIME_VN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter TIME_VN = DateTimeFormatter.ofPattern("HH:mm");
    private static final String MD_UNSAFE = "*_`[]";

    private static final Set<String> PAYMENT_REVIEW_STATUSES =
            Set.of("REVIEW_REQUIRED", "UNMATCHED", "SURPLUS_REVIEW_REQUIRED");
    private static final List<String> GROUP1_ACTION_ORDER_STATUSES = List.of(
            "PAID_MANUAL_PENDING",
            "DELIVERY_FAILED",
            "PAID_REVIEW_REQUIRED",
            "DELIVERY_REVIEW_REQUIRED",
            "SUPPLIER_REVIEW_REQUIRED"
    );

    private static final Pattern EXPLICIT_DATE_PATTERN =
            Pattern.compile("(?<!\\d)(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{2,4}))?(?!\\d)");
    private static final Pattern ORDER_CODE_PATTERN =
            Pattern.compile("(?i)(?<![A-Z0-9])(ORD[\\s_.\\-]?[A-Z0-9]{4,24})(?![A-Z0-9])");

    private final BotConfig botConfig;
    private final BotMessageSender messageSender;
    private final DashboardService dashboardService;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final ProductRepository productRepository;
    private final AccountRepository accountRepository;
    private final WalletRepository walletRepository;
    private final WalletTransactionRepository walletTransactionRepository;
    private final PaymentWebhookEventRepository paymentWebhookEventRepository;
    private final SupplierConfigRepository supplierConfigRepository;
    private final SupplierRemoteStockSnapshotRepository snapshotRepository;
    private final DeliveryOutboxRepository deliveryOutboxRepository;
    private final SupplierSyncService supplierSyncService;

    private final AtomicLong lastManualSyncMs = new AtomicLong(0L);

    public record DateRange(String key, String label, Instant startInstant, Instant endInstant,
                            LocalDateTime dbStartUtc, LocalDateTime dbEndUtc) {}

    public record RenderedReply(String text, InlineKeyboardMarkup keyboard) {}

    public AdminGroupCommandHandler(
            BotConfig botConfig,
            BotMessageSender messageSender,
            DashboardService dashboardService,
            OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            ProductRepository productRepository,
            AccountRepository accountRepository,
            WalletRepository walletRepository,
            WalletTransactionRepository walletTransactionRepository,
            PaymentWebhookEventRepository paymentWebhookEventRepository,
            SupplierConfigRepository supplierConfigRepository,
            SupplierRemoteStockSnapshotRepository snapshotRepository) {
        this(botConfig, messageSender, dashboardService, orderRepository, orderItemRepository,
                productRepository, accountRepository, walletRepository, walletTransactionRepository,
                paymentWebhookEventRepository, supplierConfigRepository, snapshotRepository, null, null);
    }

    @Autowired
    public AdminGroupCommandHandler(
            BotConfig botConfig,
            BotMessageSender messageSender,
            DashboardService dashboardService,
            OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            ProductRepository productRepository,
            @Autowired(required = false) AccountRepository accountRepository,
            @Autowired(required = false) WalletRepository walletRepository,
            @Autowired(required = false) WalletTransactionRepository walletTransactionRepository,
            @Autowired(required = false) PaymentWebhookEventRepository paymentWebhookEventRepository,
            @Autowired(required = false) SupplierConfigRepository supplierConfigRepository,
            @Autowired(required = false) SupplierRemoteStockSnapshotRepository snapshotRepository,
            @Autowired(required = false) DeliveryOutboxRepository deliveryOutboxRepository,
            @Autowired(required = false) SupplierSyncService supplierSyncService) {
        this.botConfig = botConfig;
        this.messageSender = messageSender;
        this.dashboardService = dashboardService;
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.productRepository = productRepository;
        this.accountRepository = accountRepository;
        this.walletRepository = walletRepository;
        this.walletTransactionRepository = walletTransactionRepository;
        this.paymentWebhookEventRepository = paymentWebhookEventRepository;
        this.supplierConfigRepository = supplierConfigRepository;
        this.snapshotRepository = snapshotRepository;
        this.deliveryOutboxRepository = deliveryOutboxRepository;
        this.supplierSyncService = supplierSyncService;
    }

    /**
     * Cố gắng xử lý tin nhắn câu lệnh hoặc hỏi đáp tiếng Việt của Admin.
     * Trả {@code true} nếu khớp lệnh và đã phản hồi; {@code false} nếu là tin nhắn trò chuyện bình thường (bot im lặng).
     */
    public boolean tryHandleMessage(BotShopTelegramBot bot, Long chatId, String rawText, boolean inGroup) {
        if (rawText == null || rawText.isBlank()) {
            return false;
        }
        String trimmed = stripLeadingMention(rawText.trim());
        if (isManualSyncTrigger(trimmed)) {
            triggerManualSupplierSync(bot, chatId, null);
            return true;
        }
        RenderedReply reply = resolveMessageReply(trimmed, LocalDate.now(VN_ZONE), inGroup, chatId);
        if (reply == null) {
            return false;
        }
        sendReply(bot, chatId, reply);
        return true;
    }

    /**
     * Xử lý nút bấm inline nhanh dưới các tin nhắn báo cáo Admin (chỉnh sửa tại chỗ cho gọn Group).
     */
    public void handleCallback(BotShopTelegramBot bot, CallbackQuery callbackQuery) {
        if (callbackQuery == null || callbackQuery.getData() == null || callbackQuery.getMessage() == null) {
            return;
        }
        String data = callbackQuery.getData();
        long chatId = callbackQuery.getMessage().getChatId();
        int messageId = callbackQuery.getMessage().getMessageId();

        if (CB_SYNC_SUPPLIERS.equals(data)) {
            triggerManualSupplierSync(bot, chatId, messageId);
            return;
        }

        RenderedReply reply = resolveCallbackReply(data, LocalDate.now(VN_ZONE), chatId);
        if (reply == null) {
            return;
        }
        editOrSendReply(bot, chatId, messageId, reply);
    }

    /**
     * Gửi tổng kết doanh thu cuối ngày tự động về Group 3 (23:55 giờ Việt Nam).
     */
    public void sendDailySummaryToWalletGroup() {
        if (botConfig == null || messageSender == null) return;
        Long walletGroupId = botConfig.getWalletGroupChatId();
        if (walletGroupId == null || walletGroupId == 0L) return;

        LocalDate todayVn = LocalDate.now(VN_ZONE);
        DateRange range = buildSingleDayRange("TODAY", "HÔM NAY (" + todayVn.format(DATE_VN) + ")", todayVn);
        RenderedReply report = buildRevenueReport(range, true);
        try {
            messageSender.sendMessageToUser(walletGroupId, report.text());
        } catch (Exception ex) {
            log.warn("Không thể gửi tổng kết doanh thu cuối ngày tới Group 3 ({}): {}", walletGroupId, ex.getMessage());
        }
    }

    RenderedReply resolveCallbackReply(String data, LocalDate todayVn) {
        return resolveCallbackReply(data, todayVn, null);
    }

    RenderedReply resolveCallbackReply(String data, LocalDate todayVn, Long chatId) {
        if (CB_MENU.equals(data)) {
            return buildCommandHelpReply(chatId);
        }
        if (CB_QUEUE.equals(data)) {
            return buildActionQueueReport();
        }
        if (CB_SUPPLIERS.equals(data)) {
            return buildSuppliersReport();
        }
        if (data.startsWith(CB_ORDER_PREFIX)) {
            String orderCode = data.substring(CB_ORDER_PREFIX.length());
            return buildOrderDetailReport(orderCode);
        }
        if (data.startsWith(CB_REV_PREFIX)) {
            String key = data.substring(CB_REV_PREFIX.length());
            return buildRevenueReport(rangeFromPeriodKey(key, todayVn), false);
        }
        if (data.startsWith(CB_PROD_PREFIX)) {
            String key = data.substring(CB_PROD_PREFIX.length());
            return buildProductRevenueReport(rangeFromPeriodKey(key, todayVn), null);
        }
        if (data.startsWith(CB_CASH_PREFIX)) {
            String key = data.substring(CB_CASH_PREFIX.length());
            return buildWalletCashflowReport(rangeFromPeriodKey(key, todayVn));
        }
        return null;
    }

    RenderedReply resolveMessageReply(String rawText, LocalDate todayVn, boolean inGroup) {
        return resolveMessageReply(rawText, todayVn, inGroup, null);
    }

    RenderedReply resolveMessageReply(String rawText, LocalDate todayVn, boolean inGroup, Long chatId) {
        String trimmed = stripLeadingMention(rawText.trim());

        // 1. Slash commands (luôn ưu tiên & chạy ở mọi Group kể cả khi chưa tắt Privacy Mode)
        if (trimmed.startsWith("/")) {
            int sp = trimmed.indexOf(' ');
            String cmdToken = sp > 0 ? trimmed.substring(0, sp) : trimmed;
            String args = sp > 0 ? trimmed.substring(sp + 1).trim() : "";
            int atIdx = cmdToken.indexOf('@');
            if (atIdx > 1) {
                cmdToken = cmdToken.substring(0, atIdx);
            }
            String cmd = cmdToken.toLowerCase(Locale.ROOT);

            return switch (cmd) {
                case "/lenh", "/admin" -> buildCommandHelpReply(chatId);
                case "/don", "/order" -> buildOrderDetailReport(args);
                case "/dt", "/doanhthu" -> {
                    ParsedPeriod parsed = extractPeriodAndRemainder(args, todayVn);
                    if (parsed.remainder() != null && !parsed.remainder().isBlank()) {
                        if (isAllProductsKeyword(parsed.remainder())) {
                            yield buildProductRevenueReport(parsed.range(), null);
                        }
                        yield buildProductRevenueReport(parsed.range(), parsed.remainder());
                    }
                    yield buildRevenueReport(parsed.range(), false);
                }
                case "/sp", "/sanpham" -> {
                    ParsedPeriod parsed = extractPeriodAndRemainder(args, todayVn);
                    String kw = (parsed.remainder() == null || parsed.remainder().isBlank() || isAllProductsKeyword(parsed.remainder()))
                            ? null
                            : parsed.remainder();
                    yield buildProductRevenueReport(parsed.range(), kw);
                }
                case "/vi", "/dongtien" -> {
                    ParsedPeriod parsed = extractPeriodAndRemainder(args, todayVn);
                    yield buildWalletCashflowReport(parsed.range());
                }
                case "/donloi", "/canxuly" -> buildActionQueueReport();
                case "/nguon", "/vinguon" -> buildSuppliersReport();
                case "/hangmoi", "/khonguon" -> buildSupplierCatalogSearchReport(args);
                default -> null;
            };
        }

        // 2. Hỏi đáp tiếng Việt tự nhiên (khi Bot là Admin group / reply / chat riêng)
        String folded = foldVietnamese(trimmed);
        if (folded.isEmpty() || folded.length() > 140) {
            return null;
        }

        // Tra cứu nhanh 1 đơn hàng khi Admin gõ trực tiếp mã ORD_... hoặc "xem đơn ORD_..."
        Matcher ordMatcher = ORDER_CODE_PATTERN.matcher(trimmed);
        if (ordMatcher.find()) {
            boolean isExplicitOrderQuery = trimmed.equalsIgnoreCase(ordMatcher.group(1).trim())
                    || folded.startsWith("don ") || folded.startsWith("xem don ")
                    || folded.startsWith("kiem tra don ") || folded.startsWith("check don ")
                    || folded.startsWith("tra don ") || folded.startsWith("chi tiet don ");
            if (isExplicitOrderQuery) {
                return buildOrderDetailReport(ordMatcher.group(1));
            }
        }

        if (folded.equals("lenh") || folded.equals("cac lenh") || folded.equals("menu admin")
                || folded.equals("huong dan admin") || folded.equals("lenh admin") || folded.equals("help admin")) {
            return buildCommandHelpReply(chatId);
        }

        if (folded.contains("don can xu ly") || folded.contains("don loi")
                || folded.contains("don thu cong") || folded.equals("can xu ly") || folded.equals("doi soat")) {
            return buildActionQueueReport();
        }

        if (folded.contains("nguon api") || folded.contains("so du nguon") || folded.contains("vi nguon")) {
            return buildSuppliersReport();
        }

        if (folded.startsWith("tim nguon ") || folded.startsWith("hang nguon ") || folded.startsWith("kho nguon ")) {
            int firstSpace = trimmed.indexOf(' ');
            int secondSpace = firstSpace > 0 ? trimmed.indexOf(' ', firstSpace + 1) : -1;
            String kw = secondSpace > 0 ? trimmed.substring(secondSpace + 1).trim() : "";
            return buildSupplierCatalogSearchReport(kw);
        }

        if (folded.contains("dong tien") || folded.contains("tien vi") || folded.contains("nap vi")
                || folded.startsWith("vi hom") || folded.startsWith("vi thang") || folded.startsWith("vi tuan")) {
            ParsedPeriod parsed = extractPeriodAndRemainder(trimmed, todayVn);
            return buildWalletCashflowReport(parsed.range());
        }

        if (folded.contains("top san pham") || folded.contains("san pham ban chay")
                || folded.contains("doanh thu tung san pham") || folded.contains("doanh thu san pham")
                || folded.contains("doanh thu sp")) {
            ParsedPeriod parsed = extractPeriodAndRemainder(trimmed, todayVn);
            return buildProductRevenueReport(parsed.range(), null);
        }

        if (folded.contains("doanh thu") || folded.contains("ban duoc bao nhieu")
                || folded.contains("bao cao hom nay") || folded.contains("tong ket hom nay")
                || folded.contains("bao cao doanh thu")) {
            String withoutTrigger = stripNaturalRevenuePrefix(trimmed);
            ParsedPeriod parsed = extractPeriodAndRemainder(withoutTrigger, todayVn);
            String remainder = cleanNaturalFiller(parsed.remainder());
            if (remainder != null && !remainder.isBlank()) {
                if (isAllProductsKeyword(remainder)) {
                    return buildProductRevenueReport(parsed.range(), null);
                }
                return buildProductRevenueReport(parsed.range(), remainder);
            }
            return buildRevenueReport(parsed.range(), false);
        }

        return null;
    }

    // ==================== REPORT BUILDERS ====================

    private enum GroupContext { GROUP_1, GROUP_2, GROUP_3, ALL }

    private GroupContext detectGroupContext(Long chatId) {
        if (chatId == null || botConfig == null) {
            return GroupContext.ALL;
        }
        Long g1 = botConfig.getOrderActionGroupChatId();
        if (g1 != null && g1.equals(chatId)) return GroupContext.GROUP_1;
        Long g2 = botConfig.getSupplierStockGroupChatId();
        if (g2 != null && g2.equals(chatId)) return GroupContext.GROUP_2;
        Long g3 = botConfig.getWalletGroupChatId();
        if (g3 != null && g3.equals(chatId)) return GroupContext.GROUP_3;
        return GroupContext.ALL;
    }

    RenderedReply buildCommandHelpReply() {
        return buildCommandHelpReply(null);
    }

    RenderedReply buildCommandHelpReply(Long chatId) {
        GroupContext ctx = detectGroupContext(chatId);
        return switch (ctx) {
            case GROUP_1 -> {
                String text = """
                        🚨 *TRỢ LÝ GROUP 1 — ĐƠN HÀNG CẦN XỬ LÝ*
                        ━━━━━━━━━━━━━━━━━━
                        *Lệnh chính của Group này:*
                        • `/donloi` hoặc `/canxuly` — Hàng chờ đơn thủ công, đơn lỗi & chuyển khoản đối soát
                        • `/don <mã đơn>` _(VD: `/don ORD_1A2B3C4D`)_ — Xem chi tiết 1 đơn hàng, lỗi giao & ghi chú
                        • Hoặc nhắn thẳng: _"đơn cần xử lý"_, _"xem đơn ORD_..."_

                        *Lệnh tra cứu nhanh khác:*
                        • `/dt` (doanh thu) • `/sp` (theo SP) • `/nguon` (số dư nguồn API) • `/chatid`""";
                InlineKeyboardMarkup kb = new InlineKeyboardMarkup(List.of(
                        List.of(btn("🚨 Xem hàng chờ ngay", CB_QUEUE)),
                        List.of(btn("📊 Doanh thu hôm nay", CB_REV_PREFIX + "TODAY"), btn("🌐 Nguồn API", CB_SUPPLIERS))
                ));
                yield new RenderedReply(text.trim(), kb);
            }
            case GROUP_2 -> {
                String text = """
                        📦 *TRỢ LÝ GROUP 2 — NGUỒN API & KHO HÀNG*
                        ━━━━━━━━━━━━━━━━━━
                        *Lệnh chính của Group này:*
                        • `/nguon` — Số dư ví & trạng thái TunVnMMO, Roboticvn, QuangTruc, CanBoSo, LeHaiPremium
                        • `/quetkho` — Ép đồng bộ tồn kho, giá & số dư tất cả nguồn API ngay lập tức
                        • `/hangmoi [từ khóa]` _(VD: `/hangmoi chatgpt`)_ — Tra tồn kho & giá vốn trên mọi nguồn _(gồm cả SP chưa bán)_
                        • Hoặc nhắn thẳng: _"số dư nguồn"_, _"quét kho"_, _"tìm nguồn chatgpt"_

                        *Lệnh tra cứu nhanh khác:*
                        • `/dt` (doanh thu) • `/sp` (theo SP) • `/donloi` (đơn cần xử lý) • `/chatid`""";
                InlineKeyboardMarkup kb = new InlineKeyboardMarkup(List.of(
                        List.of(btn("🌐 Số dư nguồn API", CB_SUPPLIERS), btn("⚡ Quét kho ngay", CB_SYNC_SUPPLIERS)),
                        List.of(btn("📊 Doanh thu hôm nay", CB_REV_PREFIX + "TODAY"), btn("🚨 Đơn cần xử lý", CB_QUEUE))
                ));
                yield new RenderedReply(text.trim(), kb);
            }
            case GROUP_3 -> {
                String text = """
                        💰 *TRỢ LÝ GROUP 3 — TIỀN, VÍ & DOANH THU*
                        ━━━━━━━━━━━━━━━━━━
                        *Lệnh chính của Group này:*
                        • `/dt` — Doanh thu, giá vốn, lãi ròng & dòng tiền *hôm nay*
                        • `/dt homqua` | `/dt 7ngay` | `/dt thang` | `/dt 25/11` — Doanh thu theo kỳ/ngày
                        • `/sp` | `/sp 7ngay` | `/sp thang` — Bảng *doanh thu từng sản phẩm*
                        • `/sp <tên SP> [kỳ]` _(VD: `/sp chatgpt 7ngay`)_ — Tra riêng 1 sản phẩm
                        • `/vi` | `/vi 7ngay` | `/vi thang` — Chi tiết nạp / chi / hoàn ví
                        • Hoặc nhắn thẳng: _"doanh thu hôm nay"_, _"doanh thu chatgpt tháng này"_, _"dòng tiền hôm nay"_

                        *Lệnh tra cứu nhanh khác:*
                        • `/donloi` • `/don <mã đơn>` • `/nguon` • `/chatid`""";
                InlineKeyboardMarkup kb = new InlineKeyboardMarkup(List.of(
                        List.of(btn("📊 Doanh thu hôm nay", CB_REV_PREFIX + "TODAY"), btn("📦 Theo sản phẩm", CB_PROD_PREFIX + "TODAY")),
                        List.of(btn("💰 Dòng tiền ví", CB_CASH_PREFIX + "TODAY"), btn("🚨 Đơn cần xử lý", CB_QUEUE)),
                        List.of(btn("🌐 Số dư nguồn API", CB_SUPPLIERS))
                ));
                yield new RenderedReply(text.trim(), kb);
            }
            case ALL -> {
                String text = """
                        🤖 *TRỢ LÝ QUẢN TRỊ BOTSHOP — BẢNG CÂU LỆNH*

                        💰 *Group 3 — Doanh thu & Dòng tiền:*
                        • `/dt` | `/dt homqua` | `/dt 7ngay` | `/dt thang` | `/dt 25/11`
                        • `/sp` | `/sp thang` | `/sp chatgpt 7ngay` — Doanh thu từng sản phẩm
                        • `/vi` | `/vi 7ngay` | `/vi thang` — Chi tiết nạp / chi ví

                        🚨 *Group 1 — Đơn cần xử lý:*
                        • `/donloi` hoặc `/canxuly` — Hàng chờ đơn thủ công, lỗi & đối soát CK
                        • `/don <mã đơn>` _(VD: `/don ORD_1A2B3C4D`)_ — Xem chi tiết 1 đơn hàng

                        📦 *Group 2 — Nguồn API:*
                        • `/nguon` — Số dư ví & tình trạng các nguồn API
                        • `/quetkho` — Đồng bộ tồn kho & số dư tất cả nguồn ngay lập tức
                        • `/hangmoi [từ khóa]` — Tìm hàng đang còn trên mọi nguồn API _(gồm cả SP chưa bán)_

                        💬 _Mẹo: Cấp quyền Admin cho Bot trong Group để nói tiếng Việt tự nhiên không cần dấu `/`._""";

                InlineKeyboardMarkup kb = new InlineKeyboardMarkup(List.of(
                        List.of(
                                btn("📊 Doanh thu hôm nay", CB_REV_PREFIX + "TODAY"),
                                btn("📦 Theo sản phẩm", CB_PROD_PREFIX + "TODAY")
                        ),
                        List.of(
                                btn("💰 Dòng tiền ví", CB_CASH_PREFIX + "TODAY"),
                                btn("🚨 Đơn cần xử lý", CB_QUEUE)
                        ),
                        List.of(
                                btn("🌐 Số dư nguồn API", CB_SUPPLIERS),
                                btn("⚡ Quét kho ngay", CB_SYNC_SUPPLIERS)
                        )
                ));
                yield new RenderedReply(text.trim(), kb);
            }
        };
    }

    /**
     * Group 1 — Tra nhanh chi tiết 1 đơn hàng theo mã đơn (tuyệt đối KHÔNG hiển thị credential/mật khẩu).
     */
    RenderedReply buildOrderDetailReport(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return new RenderedReply(
                    "🔍 *Tra chi tiết đơn hàng:*\nVui lòng nhập kèm mã đơn, ví dụ:\n`/don ORD_1A2B3C4D`",
                    new InlineKeyboardMarkup(List.of(List.of(btn("🚨 Xem danh sách đơn cần xử lý", CB_QUEUE))))
            );
        }
        String normalized = normalizeOrderCode(rawCode);
        Optional<OrderTable> found = orderRepository.findByOrderCode(normalized);
        if (found.isEmpty() && !normalized.startsWith("ORD_")) {
            found = orderRepository.findByOrderCode("ORD_" + normalized);
        }
        if (found.isEmpty()) {
            return new RenderedReply(
                    "❌ Không tìm thấy đơn hàng có mã `" + normalized.replace("`", "") + "`.",
                    new InlineKeyboardMarkup(List.of(List.of(btn("🚨 Xem hàng chờ xử lý", CB_QUEUE))))
            );
        }

        OrderTable order = found.get();
        List<OrderItem> items = (order.getId() != null && orderItemRepository != null)
                ? orderItemRepository.findByOrderIdOrderByIdAsc(order.getId())
                : List.of();
        DeliveryOutbox outbox = (order.getId() != null && deliveryOutboxRepository != null)
                ? deliveryOutboxRepository.findByOrderId(order.getId()).orElse(null)
                : null;

        StringBuilder sb = new StringBuilder();
        sb.append("🔍 *CHI TIẾT ĐƠN HÀNG `").append(order.getOrderCode().replace("`", "")).append("`*\n");
        sb.append("━━━━━━━━━━━━━━━━━━\n");
        sb.append("• *Trạng thái:* *").append(sanitize(OrderStatusLabels.label(order.getStatus())))
                .append("* (`").append(order.getStatus()).append("`)\n");
        sb.append("• *Giao hàng:* ").append(formatDeliveryModeLabel(order.getDeliveryMode()));
        if (order.getOrderType() != null && !"STANDARD".equalsIgnoreCase(order.getOrderType())) {
            sb.append(" (`").append(order.getOrderType()).append("`)");
        }
        sb.append("\n");
        if (order.getCreatedAt() != null) {
            String createdVn = order.getCreatedAt()
                    .atZone(ZoneId.systemDefault())
                    .withZoneSameInstant(VN_ZONE)
                    .format(DATETIME_VN);
            sb.append("• *Thời gian tạo:* ").append(createdVn).append(" (VN)\n");
        }
        sb.append("• *Khách hàng:* ").append(formatOrderCustomer(order)).append("\n");

        // Nội dung sản phẩm (không lộ credential)
        if ("BUFF_TOKEN".equalsIgnoreCase(order.getOrderType())) {
            sb.append("• *Buff Token:* *").append(order.getBuffTotalBillions() != null ? order.getBuffTotalBillions() : 0).append("B*\n");
        } else if ("QUANGTRUC_RENEW".equalsIgnoreCase(order.getOrderType())) {
            sb.append("• *Gia hạn:* +*").append(order.getRenewMonths() != null ? order.getRenewMonths() : 1).append(" tháng*");
            if (order.getInviteEmails() != null && !order.getInviteEmails().isBlank()) {
                sb.append(" (`").append(truncate(order.getInviteEmails().trim().replace("`", ""), 120)).append("`)");
            }
            sb.append("\n");
        } else if (!items.isEmpty()) {
            sb.append("• *Sản phẩm:*\n");
            for (OrderItem item : items) {
                String name = (item.getProduct() != null && item.getProduct().getName() != null)
                        ? sanitize(item.getProduct().getName()) : "Sản phẩm";
                sb.append("  - ").append(name).append(" × *").append(item.getQuantity())
                        .append("* (").append(formatVnd(item.getSubtotal())).append(")\n");
            }
            if (order.getInviteEmails() != null && !order.getInviteEmails().isBlank()) {
                sb.append("• *Email mời:* `").append(truncate(order.getInviteEmails().replace("\n", ", ").replace("`", ""), 180)).append("`\n");
            }
        }

        // Thanh toán & giá vốn
        sb.append("• *Thanh toán:* ").append(formatPaymentMethodLabel(order.getPaymentMethod()));
        if (Boolean.TRUE.equals(order.getPaymentConfirmedManually())) {
            sb.append(" _(Duyệt tay");
            if (order.getManualPaymentRef() != null && !order.getManualPaymentRef().isBlank()) {
                sb.append(": ").append(sanitize(order.getManualPaymentRef()));
            }
            sb.append(")_");
        }
        sb.append("\n");
        if (order.getVoucherCode() != null && !order.getVoucherCode().isBlank()
                && order.getDiscountAmount() != null && order.getDiscountAmount().signum() > 0) {
            sb.append("• *Voucher:* `").append(order.getVoucherCode().replace("`", ""))
                    .append("` (-").append(formatVnd(order.getDiscountAmount())).append(")\n");
        }
        BigDecimal total = zeroIfNull(order.getTotalAmount());
        sb.append("• *Tổng tiền:* *").append(formatVnd(total)).append("*");
        BigDecimal cost = order.getCostTotal() != null ? order.getCostTotal() : order.getSupplierCostTotal();
        if (total.signum() <= 0) {
            sb.append(" _(Đơn miễn phí — tách riêng khỏi lãi KD");
            if (cost != null && cost.signum() > 0) {
                sb.append(" • Vốn xuất: ").append(formatVnd(cost));
            }
            sb.append(")_");
        } else if (cost != null && cost.signum() > 0) {
            BigDecimal profit = total.subtract(cost);
            sb.append(" _(Vốn: ").append(formatVnd(cost)).append(" • Lãi: ")
                    .append(profit.signum() >= 0 ? "+" : "").append(formatVnd(profit)).append(")_");
        }
        sb.append("\n");

        if (order.getExternalOrderRef() != null && !order.getExternalOrderRef().isBlank()) {
            sb.append("• *Mã đơn nguồn:* `").append(order.getExternalOrderRef().replace("`", "")).append("`\n");
        }

        if (outbox != null) {
            sb.append("\n📨 *Trạng thái gửi hàng (Outbox):* `").append(outbox.getStatus()).append("`");
            if (outbox.getRetryCount() != null && outbox.getRetryCount() > 0) {
                sb.append(" (đã thử ").append(outbox.getRetryCount()).append(" lần)");
            }
            sb.append("\n");
            if (Boolean.TRUE.equals(outbox.getDeliveryUncertain())) {
                sb.append("⚠️ *Cảnh báo:* Lần gửi trước timeout/không rõ kết quả — khách *CÓ THỂ đã nhận hàng*, cần kiểm tra chat trước khi hoàn tiền!\n");
            }
            if (outbox.getLastError() != null && !outbox.getLastError().isBlank()) {
                sb.append("• *Lỗi gần nhất:* _").append(sanitize(truncate(outbox.getLastError().trim(), 220))).append("_\n");
            }
        }

        if (order.getAdminNote() != null && !order.getAdminNote().isBlank()) {
            sb.append("\n📝 *Ghi chú xử lý:*\n_").append(sanitize(truncate(order.getAdminNote().trim(), 320))).append("_\n");
        }

        InlineKeyboardMarkup kb = new InlineKeyboardMarkup(List.of(
                List.of(
                        btn("🔄 Làm mới đơn", CB_ORDER_PREFIX + order.getOrderCode()),
                        btn("🚨 Hàng chờ xử lý", CB_QUEUE)
                )
        ));
        return new RenderedReply(sb.toString().trim(), kb);
    }

    /**
     * Group 2 — Ép đồng bộ tồn kho, giá & số dư tất cả nguồn API ngay lập tức (chạy nền + cooldown 30s).
     */
    private void triggerManualSupplierSync(BotShopTelegramBot bot, Long chatId, Integer messageIdToEdit) {
        if (supplierSyncService == null || supplierConfigRepository == null) {
            RenderedReply err = new RenderedReply("⚠️ Dịch vụ đồng bộ nguồn API chưa sẵn sàng.", null);
            if (messageIdToEdit != null) editOrSendReply(bot, chatId, messageIdToEdit, err);
            else sendReply(bot, chatId, err);
            return;
        }
        long nowMs = System.currentTimeMillis();
        long prevMs = lastManualSyncMs.get();
        long elapsed = nowMs - prevMs;
        if (prevMs > 0 && elapsed < MANUAL_SYNC_COOLDOWN_MS) {
            long waitSec = Math.max(1L, (MANUAL_SYNC_COOLDOWN_MS - elapsed + 999L) / 1000L);
            RenderedReply cooldownMsg = new RenderedReply(
                    "⏳ Hệ thống vừa đồng bộ nguồn API cách đây *" + (elapsed / 1000L) + " giây*.\n"
                            + "Vui lòng đợi thêm *" + waitSec + " giây* để tránh chạm giới hạn tốc độ API nguồn.",
                    new InlineKeyboardMarkup(List.of(List.of(btn("🌐 Xem số dư nguồn", CB_SUPPLIERS))))
            );
            if (messageIdToEdit != null) editOrSendReply(bot, chatId, messageIdToEdit, cooldownMsg);
            else sendReply(bot, chatId, cooldownMsg);
            return;
        }
        if (!lastManualSyncMs.compareAndSet(prevMs, nowMs)) {
            return;
        }

        RenderedReply pending = new RenderedReply(
                "⏳ *Đang đồng bộ tồn kho, giá & số dư tất cả nguồn API...*\n_Vui lòng chờ vài giây, kết quả sẽ hiển thị ngay tại đây._",
                null
        );
        Integer targetMessageId = messageIdToEdit;
        if (targetMessageId != null) {
            editOrSendReply(bot, chatId, targetMessageId, pending);
        } else {
            targetMessageId = sendReplyReturningMessageId(bot, chatId, pending);
        }

        final Integer finalMessageId = targetMessageId;
        CompletableFuture.runAsync(() -> {
            try {
                RenderedReply result = executeSyncNowReport();
                if (finalMessageId != null) {
                    editOrSendReply(bot, chatId, finalMessageId, result);
                } else {
                    sendReply(bot, chatId, result);
                }
            } catch (Exception ex) {
                log.warn("Lỗi đồng bộ thủ công từ lệnh /quetkho: {}", ex.getMessage());
                RenderedReply fail = new RenderedReply(
                        "❌ Đồng bộ nguồn API gặp lỗi: " + sanitize(truncate(ex.getMessage(), 200)),
                        new InlineKeyboardMarkup(List.of(List.of(btn("🌐 Xem số dư nguồn", CB_SUPPLIERS))))
                );
                if (finalMessageId != null) editOrSendReply(bot, chatId, finalMessageId, fail);
                else sendReply(bot, chatId, fail);
            }
        });
    }

    RenderedReply executeSyncNowReport() {
        List<SupplierConfig> activeSuppliers = supplierConfigRepository != null
                ? supplierConfigRepository.findByIsActiveTrue()
                : List.of();

        StringBuilder sb = new StringBuilder();
        sb.append("✅ *HOÀN TẤT ĐỒNG BỘ NGUỒN API*\n");
        sb.append("━━━━━━━━━━━━━━━━━━\n");

        int processed = 0;
        for (SupplierConfig s : activeSuppliers) {
            if (s.getApiKeyEncrypted() == null || s.getApiKeyEncrypted().isBlank()) {
                continue;
            }
            processed++;
            SupplierSyncService.SyncSummary sum = supplierSyncService.syncSupplier(s.getId());
            if (SupplierSyncService.isRoboticvn(s)) {
                try {
                    supplierSyncService.scanRoboticvnFullCatalogForStockAlerts(s.getId());
                } catch (Exception ex) {
                    log.debug("Bỏ qua lỗi quét full catalog Roboticvn #{}: {}", s.getId(), ex.getMessage());
                }
            }

            boolean hasError = sum != null && sum.error() != null && !sum.error().isBlank();
            sb.append(hasError ? "⚠️" : "🟢").append(" *").append(sanitize(s.getName()))
                    .append("* (`").append(s.getProviderType()).append("`)\n");
            if (sum != null) {
                sb.append("   • Đồng bộ: *").append(sum.syncedProducts()).append("* SP");
                if (sum.updatedPrices() > 0) {
                    sb.append(" • Cập nhật giá: *").append(sum.updatedPrices()).append("*");
                }
                if (sum.balanceVnd() != null) {
                    sb.append(" • Ví: *").append(formatVnd(sum.balanceVnd())).append("*");
                }
                sb.append("\n");
                if (hasError) {
                    sb.append("   • Lỗi: _").append(sanitize(truncate(sum.error(), 160))).append("_\n");
                }
            }
        }

        if (processed == 0) {
            sb.append("_Không có nguồn API nào đang bật và đã cấu hình API Key._\n");
        } else {
            sb.append("\n_Nếu phát hiện sản phẩm mới hoặc về thêm hàng, Bot sẽ gửi thông báo tự động vào Group 2._\n");
        }
        sb.append("🕒 _Hoàn tất lúc ").append(ZonedDateTime.now(VN_ZONE).format(TIME_VN)).append(" (VN)_");

        InlineKeyboardMarkup kb = new InlineKeyboardMarkup(List.of(
                List.of(
                        btn("🌐 Xem chi tiết nguồn", CB_SUPPLIERS),
                        btn("⚡ Quét lại", CB_SYNC_SUPPLIERS)
                )
        ));
        return new RenderedReply(sb.toString().trim(), kb);
    }

    RenderedReply buildRevenueReport(DateRange range, boolean dailyAutoSummary) {
        DashboardAnalyticsResponse analytics = dashboardService.getDashboardAnalytics(range.startInstant(), range.endInstant());
        WalletFlowSummary flow = summarizeWalletFlow(range.dbStartUtc(), range.dbEndUtc());

        BigDecimal rev = zeroIfNull(analytics.getPeriodRevenue());
        BigDecimal cost = zeroIfNull(analytics.getPeriodCost());
        BigDecimal profit = zeroIfNull(analytics.getPeriodProfit());
        BigDecimal totalDiscount = analytics.getPeriodDiscount() != null
                ? analytics.getPeriodDiscount()
                : (orderRepository != null
                        ? zeroIfNull(orderRepository.sumDiscountBetween(range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES))
                        : BigDecimal.ZERO);
        long paidOrders = analytics.getPeriodPaidOrders() != null ? analytics.getPeriodPaidOrders() : 0L;
        long totalOrders = analytics.getPeriodOrders() != null ? analytics.getPeriodOrders() : 0L;
        long freeOrderCount = analytics.getFreeOrderCount() != null
                ? analytics.getFreeOrderCount()
                : (orderRepository != null
                        ? zeroIfNullLong(orderRepository.countFreeOrdersBetween(range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES))
                        : 0L);
        long freeItemQty = analytics.getFreeItemQuantity() != null
                ? analytics.getFreeItemQuantity()
                : (freeOrderCount > 0 && orderItemRepository != null
                        ? zeroIfNullLong(orderItemRepository.sumFreeQuantityBetween(range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES))
                        : 0L);
        BigDecimal freeOrderCost = analytics.getFreeOrderCost() != null
                ? analytics.getFreeOrderCost()
                : (freeOrderCount > 0 && orderRepository != null
                        ? zeroIfNull(orderRepository.sumFreeOrderCostBetween(range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES))
                        : BigDecimal.ZERO);
        BigDecimal freeOriginalValue = analytics.getFreeOrderOriginalValue() != null
                ? analytics.getFreeOrderOriginalValue()
                : (freeOrderCount > 0 && orderRepository != null
                        ? zeroIfNull(orderRepository.sumFreeOrderOriginalValueBetween(range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES))
                        : BigDecimal.ZERO);
        BigDecimal aov = zeroIfNull(analytics.getAverageOrderValue());
        BigDecimal margin = zeroIfNull(analytics.getProfitMarginRate());

        StringBuilder sb = new StringBuilder();
        sb.append(dailyAutoSummary ? "🌙 *TỔNG KẾT DOANH THU CUỐI NGÀY — " : "📊 *BÁO CÁO DOANH THU — ")
                .append(range.label()).append("*\n");
        sb.append("━━━━━━━━━━━━━━━━━━\n");
        sb.append("💵 *Doanh thu thực thu:* *").append(formatVnd(rev)).append("*");
        if (analytics.getGrowthRevenueRate() != null) {
            sb.append(" (").append(formatGrowth(analytics.getGrowthRevenueRate())).append(")");
        }
        sb.append("\n");
        if (totalDiscount.signum() > 0) {
            sb.append("🎟️ *Giảm giá đơn bán (Voucher/Sale):* -").append(formatVnd(totalDiscount)).append("\n");
        }
        sb.append("📉 *Giá vốn:* ").append(formatVnd(cost)).append("\n");
        sb.append("💎 *Lãi ròng:* *").append(profit.signum() >= 0 ? "+" : "").append(formatVnd(profit))
                .append("* _(Biên lãi: ").append(margin.stripTrailingZeros().toPlainString()).append("%)_\n");
        sb.append("🧾 *Đơn bán:* *").append(paidOrders).append("* đơn thanh toán / ").append(totalOrders).append(" đơn tạo");
        if (paidOrders > 0) {
            sb.append(" _(TB: ").append(formatVnd(aov)).append("/đơn)_");
        }
        sb.append("\n");
        if (freeOrderCount > 0) {
            sb.append("🎁 *Đơn miễn phí 0đ (tách riêng):* *").append(freeOrderCount).append("* đơn");
            if (freeItemQty > 0) {
                sb.append(" (*").append(freeItemQty).append("* sp)");
            }
            if (freeOriginalValue.signum() > 0) {
                sb.append(" • Giá gốc: ").append(formatVnd(freeOriginalValue));
            }
            sb.append(" • Vốn xuất: ").append(formatVnd(freeOrderCost)).append("\n");
        }

        if (analytics.getOrdersMissingCostCount() != null && analytics.getOrdersMissingCostCount() > 0) {
            sb.append("⚠️ _Lưu ý: Có ").append(analytics.getOrdersMissingCostCount())
                    .append(" đơn chưa nhập giá vốn._\n");
        }

        // Cơ cấu thanh toán
        if (analytics.getPaymentStats() != null && !analytics.getPaymentStats().isEmpty()) {
            sb.append("\n💳 *Theo phương thức thanh toán:*\n");
            for (DashboardAnalyticsResponse.PaymentMethodStatDto pm : analytics.getPaymentStats()) {
                sb.append("• ").append(formatPaymentMethodLabel(pm.getMethod()))
                        .append(": *").append(pm.getOrderCount()).append("* đơn — *")
                        .append(formatVnd(pm.getRevenue())).append("*\n");
            }
        }

        // Dòng tiền ví
        sb.append("\n💰 *Dòng tiền Ví trong kỳ:*\n");
        sb.append("• Nạp ví: *+").append(formatVnd(flow.depositTotal())).append("* (").append(flow.depositCount()).append(" lượt)\n");
        sb.append("• Trừ ví mua đơn: -").append(formatVnd(flow.purchaseTotal())).append(" (").append(flow.purchaseCount()).append(" lượt)\n");
        if (flow.refundCount() > 0) {
            sb.append("• Hoàn tiền ví: +").append(formatVnd(flow.refundTotal())).append(" (").append(flow.refundCount()).append(" lượt)\n");
        }
        if (flow.adminAddCount() > 0 || flow.adminSubCount() > 0) {
            sb.append("• Điều chỉnh Admin: +").append(formatVnd(flow.adminAddTotal()))
                    .append(" / -").append(formatVnd(flow.adminSubTotal())).append("\n");
        }
        sb.append("• Tổng số dư ví khách hiện tại: *").append(formatVnd(analytics.getTotalWalletBalance())).append("*\n");

        // Top sản phẩm
        List<TopProductProjection> topByRev = orderItemRepository.findProductRevenueBreakdown(
                range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES, PageRequest.of(0, 5));
        if (topByRev != null && !topByRev.isEmpty()) {
            sb.append("\n🏆 *Top sản phẩm theo doanh thu:*\n");
            int idx = 1;
            for (TopProductProjection p : topByRev) {
                BigDecimal pRev = zeroIfNull(p.getRevenue());
                BigDecimal pCost = zeroIfNull(p.getCost());
                BigDecimal pProfit = pRev.subtract(pCost);
                sb.append(idx++).append(". *").append(sanitize(p.getProductName())).append("*\n")
                        .append("   SL: *").append(p.getQuantity()).append("* • DT: *")
                        .append(formatVnd(pRev)).append("* • Lãi: ")
                        .append(pProfit.signum() >= 0 ? "+" : "").append(formatVnd(pProfit)).append("\n");
            }
        } else {
            sb.append("\n_Chưa có đơn hàng phát sinh doanh thu trong kỳ này._\n");
        }

        sb.append("\n🕒 _Cập nhật lúc ").append(ZonedDateTime.now(VN_ZONE).format(TIME_VN)).append(" (VN)_");
        return new RenderedReply(sb.toString().trim(), buildPeriodKeyboard(CB_REV_PREFIX, range.key(), "REV"));
    }

    RenderedReply buildProductRevenueReport(DateRange range, String keyword) {
        String cleanKw = keyword != null ? keyword.trim() : "";
        boolean hasFilter = !cleanKw.isEmpty();

        if (!hasFilter) {
            List<TopProductProjection> rows = orderItemRepository.findProductRevenueBreakdown(
                    range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES, PageRequest.of(0, 20));
            StringBuilder sb = new StringBuilder();
            sb.append("📦 *DOANH THU TỪNG SẢN PHẨM — ").append(range.label()).append("*\n");
            sb.append("━━━━━━━━━━━━━━━━━━\n");

            if (rows == null || rows.isEmpty()) {
                sb.append("_Chưa có sản phẩm nào bán ra trong kỳ này._\n");
            } else {
                long totalQty = 0L;
                BigDecimal totalRev = BigDecimal.ZERO;
                BigDecimal totalCost = BigDecimal.ZERO;
                int idx = 1;
                for (TopProductProjection row : rows) {
                    long qty = row.getQuantity() != null ? row.getQuantity() : 0L;
                    BigDecimal rev = zeroIfNull(row.getRevenue());
                    BigDecimal cost = zeroIfNull(row.getCost());
                    BigDecimal profit = rev.subtract(cost);
                    totalQty += qty;
                    totalRev = totalRev.add(rev);
                    totalCost = totalCost.add(cost);

                    sb.append(idx++).append(". *").append(sanitize(row.getProductName())).append("*\n");
                    sb.append("   SL: *").append(qty).append("* • DT: *").append(formatVnd(rev))
                            .append("* • Lãi: *").append(profit.signum() >= 0 ? "+" : "")
                            .append(formatVnd(profit)).append("*\n");
                }
                BigDecimal totalProfit = totalRev.subtract(totalCost);
                sb.append("\n📌 *Tổng top ").append(rows.size()).append(" SP:* *").append(totalQty)
                        .append("* sp • DT: *").append(formatVnd(totalRev))
                        .append("* • Lãi: *").append(totalProfit.signum() >= 0 ? "+" : "")
                        .append(formatVnd(totalProfit)).append("*\n");
            }
            long freeOrders = orderRepository != null
                    ? zeroIfNullLong(orderRepository.countFreeOrdersBetween(range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES))
                    : 0L;
            if (freeOrders > 0) {
                long freeQty = zeroIfNullLong(orderItemRepository.sumFreeQuantityBetween(
                        range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES));
                BigDecimal freeCost = zeroIfNull(orderRepository.sumFreeOrderCostBetween(
                        range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES));
                sb.append("🎁 *Đơn miễn phí 0đ (tách riêng):* *").append(freeOrders).append("* đơn");
                if (freeQty > 0) {
                    sb.append(" (*").append(freeQty).append("* sp)");
                }
                sb.append(" • Vốn xuất: ").append(formatVnd(freeCost)).append("\n");
            }
            sb.append("\n💡 _Gõ `/sp <tên sản phẩm>` (VD: `/sp chatgpt 7ngay`) để tra riêng từng sản phẩm._");
            return new RenderedReply(sb.toString().trim(), buildPeriodKeyboard(CB_PROD_PREFIX, range.key(), "PROD"));
        }

        // Lọc theo từ khóa sản phẩm cụ thể
        String foldedKw = foldVietnamese(cleanKw);
        List<Product> allProducts = productRepository != null ? productRepository.findAll() : List.of();
        List<Product> matched = allProducts.stream()
                .filter(p -> p.getName() != null && (
                        foldVietnamese(p.getName()).contains(foldedKw)
                                || (p.getSlug() != null && foldVietnamese(p.getSlug()).contains(foldedKw))
                ))
                .limit(10)
                .toList();

        StringBuilder sb = new StringBuilder();
        sb.append("🔎 *DOANH THU SẢN PHẨM \"").append(sanitize(cleanKw)).append("\" — ").append(range.label()).append("*\n");
        sb.append("━━━━━━━━━━━━━━━━━━\n");

        if (matched.isEmpty()) {
            sb.append("_Không tìm thấy sản phẩm nào khớp với từ khóa `").append(cleanKw.replace("`", "")).append("`._");
            return new RenderedReply(sb.toString(), buildPeriodKeyboard(CB_PROD_PREFIX, range.key(), "PROD"));
        }

        long sumQty = 0L;
        BigDecimal sumRev = BigDecimal.ZERO;
        BigDecimal sumCost = BigDecimal.ZERO;

        for (Product p : matched) {
            long qty = zeroIfNullLong(orderItemRepository.sumQuantitySoldByProductBetween(
                    p.getId(), range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES));
            BigDecimal rev = zeroIfNull(orderItemRepository.sumRevenueByProductBetween(
                    p.getId(), range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES));
            BigDecimal cost = zeroIfNull(orderItemRepository.sumCostByProductBetween(
                    p.getId(), range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES));
            long orders = zeroIfNullLong(orderItemRepository.countOrdersByProductBetween(
                    p.getId(), range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES));
            long freeQty = zeroIfNullLong(orderItemRepository.sumFreeQuantityByProductBetween(
                    p.getId(), range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES));
            long freeOrders = zeroIfNullLong(orderItemRepository.countFreeOrdersByProductBetween(
                    p.getId(), range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES));
            BigDecimal freeCost = zeroIfNull(orderItemRepository.sumFreeCostByProductBetween(
                    p.getId(), range.dbStartUtc(), range.dbEndUtc(), DashboardService.REVENUE_STATUSES));
            BigDecimal profit = rev.subtract(cost);
            int stock = resolveLiveStock(p);

            sumQty += qty;
            sumRev = sumRev.add(rev);
            sumCost = sumCost.add(cost);

            sb.append("• *").append(sanitize(p.getName())).append("*\n");
            sb.append("  Đơn bán: *").append(orders).append("* • SL bán: *").append(qty)
                    .append("* • DT: *").append(formatVnd(rev)).append("*\n");
            sb.append("  Vốn: ").append(formatVnd(cost))
                    .append(" • Lãi: *").append(profit.signum() >= 0 ? "+" : "").append(formatVnd(profit))
                    .append("* • Kho: ").append(stock).append("\n");
            if (freeOrders > 0 || freeQty > 0) {
                sb.append("  🎁 Miễn phí 0đ (tách riêng): *").append(freeOrders).append("* đơn (*")
                        .append(freeQty).append("* sp) • Vốn xuất: ").append(formatVnd(freeCost)).append("\n");
            }
        }

        if (matched.size() > 1) {
            BigDecimal sumProfit = sumRev.subtract(sumCost);
            sb.append("\n📌 *Tổng ").append(matched.size()).append(" SP khớp:* SL *").append(sumQty)
                    .append("* • DT *").append(formatVnd(sumRev))
                    .append("* • Lãi *").append(sumProfit.signum() >= 0 ? "+" : "").append(formatVnd(sumProfit)).append("*");
        }

        return new RenderedReply(sb.toString().trim(), buildPeriodKeyboard(CB_PROD_PREFIX, range.key(), "PROD"));
    }

    RenderedReply buildWalletCashflowReport(DateRange range) {
        WalletFlowSummary flow = summarizeWalletFlow(range.dbStartUtc(), range.dbEndUtc());
        BigDecimal totalWalletBalance = walletRepository != null ? zeroIfNull(walletRepository.sumAllBalances()) : BigDecimal.ZERO;
        BigDecimal netInflow = flow.depositTotal().add(flow.refundTotal()).add(flow.adminAddTotal())
                .subtract(flow.purchaseTotal()).subtract(flow.adminSubTotal());

        StringBuilder sb = new StringBuilder();
        sb.append("💰 *THỐNG KÊ DÒNG TIỀN VÍ — ").append(range.label()).append("*\n");
        sb.append("━━━━━━━━━━━━━━━━━━\n");
        sb.append("🟢 *Nạp tiền vào ví:* *+").append(formatVnd(flow.depositTotal()))
                .append("* (").append(flow.depositCount()).append(" giao dịch)\n");
        sb.append("🔴 *Trừ tiền mua đơn:* *-").append(formatVnd(flow.purchaseTotal()))
                .append("* (").append(flow.purchaseCount()).append(" giao dịch)\n");
        sb.append("🟡 *Hoàn tiền vào ví:* *+").append(formatVnd(flow.refundTotal()))
                .append("* (").append(flow.refundCount()).append(" giao dịch)\n");
        if (flow.adminAddCount() > 0 || flow.adminSubCount() > 0) {
            sb.append("⚙️ *Admin cộng ví:* +").append(formatVnd(flow.adminAddTotal()))
                    .append(" (").append(flow.adminAddCount()).append(")\n");
            sb.append("⚙️ *Admin trừ ví:* -").append(formatVnd(flow.adminSubTotal()))
                    .append(" (").append(flow.adminSubCount()).append(")\n");
        }
        sb.append("\n📈 *Chênh lệch ròng ví:* *").append(netInflow.signum() >= 0 ? "+" : "")
                .append(formatVnd(netInflow)).append("*\n");
        sb.append("🏦 *Tổng số dư ví khách toàn shop:* *").append(formatVnd(totalWalletBalance)).append("*\n");
        sb.append("\n🕒 _Cập nhật lúc ").append(ZonedDateTime.now(VN_ZONE).format(TIME_VN)).append(" (VN)_");

        return new RenderedReply(sb.toString().trim(), buildPeriodKeyboard(CB_CASH_PREFIX, range.key(), "CASH"));
    }

    RenderedReply buildActionQueueReport() {
        long manualCount = orderRepository.countByStatus("PAID_MANUAL_PENDING");
        long issueCount = orderRepository.countByStatusIn(DashboardService.ATTENTION_STATUSES);
        long paymentReviewCount = paymentWebhookEventRepository != null
                ? paymentWebhookEventRepository.countByStatusIn(PAYMENT_REVIEW_STATUSES)
                : 0L;

        List<OrderTable> recentOrders = orderRepository.findTop15ByStatusInOrderByCreatedAtDesc(GROUP1_ACTION_ORDER_STATUSES);
        List<PaymentWebhookEvent> recentEvents = paymentWebhookEventRepository != null
                ? paymentWebhookEventRepository.findTop5ByStatusInOrderByCreatedAtDesc(PAYMENT_REVIEW_STATUSES)
                : List.of();

        StringBuilder sb = new StringBuilder();
        sb.append("🚨 *HÀNG CHỜ CẦN XỬ LÝ (GROUP 1)*\n");
        sb.append("━━━━━━━━━━━━━━━━━━\n");
        sb.append("• Đơn thủ công chờ giao: *").append(manualCount).append("*\n");
        sb.append("• Đơn lỗi / cần kiểm tra: *").append(issueCount).append("*\n");
        sb.append("• Chuyển khoản chờ đối soát: *").append(paymentReviewCount).append("*\n");

        if (manualCount == 0 && issueCount == 0 && paymentReviewCount == 0) {
            sb.append("\n✅ *Tuyệt vời! Hiện không có đơn hàng hay giao dịch nào tồn đọng cần xử lý.*");
        } else {
            if (recentOrders != null && !recentOrders.isEmpty()) {
                sb.append("\n📋 *Đơn hàng mới nhất cần xử lý:*\n");
                for (OrderTable o : recentOrders) {
                    String icon = "PAID_MANUAL_PENDING".equals(o.getStatus()) ? "🛎️" : "⚠️";
                    sb.append(icon).append(" `").append(o.getOrderCode()).append("` — *")
                            .append(formatVnd(o.getTotalAmount())).append("* • _")
                            .append(sanitize(OrderStatusLabels.label(o.getStatus()))).append("_\n");
                }
            }
            if (recentEvents != null && !recentEvents.isEmpty()) {
                sb.append("\n🏦 *Chuyển khoản chờ đối soát:*\n");
                for (PaymentWebhookEvent ev : recentEvents) {
                    sb.append("• `").append(ev.getProviderTransactionId()).append("` — *")
                            .append(formatVnd(ev.getAmount())).append("* • _")
                            .append(sanitize(ev.getErrorCode() != null ? ev.getErrorCode() : ev.getStatus())).append("_\n");
                }
            }
            sb.append("\n💡 _Gõ `/don <mã đơn>` (VD: `/don ORD_...`) để xem chi tiết & lý do lỗi của đơn._\n");
        }
        sb.append("\n🕒 _Cập nhật lúc ").append(ZonedDateTime.now(VN_ZONE).format(TIME_VN)).append(" (VN)_");

        InlineKeyboardMarkup kb = new InlineKeyboardMarkup(List.of(
                List.of(
                        btn("🔄 Làm mới danh sách", CB_QUEUE),
                        btn("📊 Doanh thu hôm nay", CB_REV_PREFIX + "TODAY")
                )
        ));
        return new RenderedReply(sb.toString().trim(), kb);
    }

    RenderedReply buildSuppliersReport() {
        List<SupplierConfig> suppliers = supplierConfigRepository != null
                ? supplierConfigRepository.findAllByOrderByIdAsc()
                : List.of();

        StringBuilder sb = new StringBuilder();
        sb.append("🌐 *TRẠNG THÁI & VÍ CÁC NGUỒN API (GROUP 2)*\n");
        sb.append("━━━━━━━━━━━━━━━━━━\n");

        if (suppliers.isEmpty()) {
            sb.append("_Chưa cấu hình nguồn hàng API nào._");
        } else {
            for (SupplierConfig s : suppliers) {
                boolean active = Boolean.TRUE.equals(s.getIsActive());
                String badge = active ? "🟢" : "⚪";
                sb.append(badge).append(" *").append(sanitize(s.getName())).append("* (`")
                        .append(s.getProviderType()).append("`)\n");

                if (s.getLastBalanceVnd() != null) {
                    boolean low = s.getLowBalanceThresholdVnd() != null
                            && s.getLastBalanceVnd().compareTo(s.getLowBalanceThresholdVnd()) <= 0;
                    sb.append("   • Số dư: *").append(formatVnd(s.getLastBalanceVnd())).append("*");
                    if (s.getLastBalanceUsdt() != null && s.getLastBalanceUsdt().signum() > 0) {
                        sb.append(" (").append(s.getLastBalanceUsdt().stripTrailingZeros().toPlainString()).append(" USDT)");
                    }
                    if (low) {
                        sb.append(" ⚠️ *SẮP HẾT TIỀN*");
                    }
                    sb.append("\n");
                } else {
                    sb.append("   • Số dư: _Chưa đồng bộ_\n");
                }

                if (snapshotRepository != null && s.getId() != null) {
                    List<SupplierRemoteStockSnapshot> snaps = snapshotRepository.findBySupplierId(s.getId());
                    long inStock = snaps.stream().filter(sn -> sn.getLastStock() != null && sn.getLastStock() > 0).count();
                    sb.append("   • Catalog nguồn: *").append(inStock).append("*/").append(snaps.size()).append(" SP đang có hàng\n");
                }
            }
        }
        sb.append("\n💡 _Gõ `/hangmoi <từ khóa>` để tra kho nguồn hoặc `/quetkho` để ép đồng bộ ngay._");

        InlineKeyboardMarkup kb = new InlineKeyboardMarkup(List.of(
                List.of(
                        btn("⚡ Quét kho ngay", CB_SYNC_SUPPLIERS),
                        btn("🔄 Làm mới", CB_SUPPLIERS)
                ),
                List.of(btn("📋 Bảng lệnh", CB_MENU))
        ));
        return new RenderedReply(sb.toString().trim(), kb);
    }

    RenderedReply buildSupplierCatalogSearchReport(String keyword) {
        if (snapshotRepository == null || supplierConfigRepository == null) {
            return new RenderedReply("⚠️ Dịch vụ tra cứu kho nguồn chưa sẵn sàng.", null);
        }
        String cleanKw = keyword != null ? keyword.trim() : "";
        String foldedKw = foldVietnamese(cleanKw);

        Map<Long, SupplierConfig> supplierById = new HashMap<>();
        for (SupplierConfig s : supplierConfigRepository.findAllByOrderByIdAsc()) {
            supplierById.put(s.getId(), s);
        }

        // Xác định tập sản phẩm đã bán trên Shop theo (supplierId + ":" + remoteKey)
        Set<String> soldKeys = new HashSet<>();
        if (productRepository != null) {
            for (Product local : productRepository.findByDeliveryModeIgnoreCase("EXTERNAL_API")) {
                if (local.getSupplierId() == null) continue;
                SupplierConfig sup = supplierById.get(local.getSupplierId());
                if (sup == null) continue;
                String key = SupplierSyncService.lookupKeyOf(local, sup);
                if (key != null && !key.isBlank()) {
                    soldKeys.add(local.getSupplierId() + ":" + key.trim());
                }
            }
        }

        List<SupplierRemoteStockSnapshot> matches = snapshotRepository.findAll().stream()
                .filter(s -> s.getLastStock() != null && s.getLastStock() > 0)
                .filter(s -> foldedKw.isEmpty() || (s.getProductName() != null && foldVietnamese(s.getProductName()).contains(foldedKw)))
                .sorted(Comparator.comparingInt((SupplierRemoteStockSnapshot s) -> -s.getLastStock()))
                .limit(15)
                .toList();

        StringBuilder sb = new StringBuilder();
        sb.append("📦 *KHO HÀNG ĐANG CÓ Ở CÁC NGUỒN API*");
        if (!cleanKw.isEmpty()) {
            sb.append(" — `").append(cleanKw.replace("`", "")).append("`");
        }
        sb.append("\n━━━━━━━━━━━━━━━━━━\n");

        if (matches.isEmpty()) {
            sb.append("_Không tìm thấy sản phẩm nào đang còn hàng khớp yêu cầu._");
        } else {
            for (SupplierRemoteStockSnapshot snap : matches) {
                SupplierConfig sup = supplierById.get(snap.getSupplierId());
                String supName = sup != null ? sanitize(sup.getName()) : ("Nguồn #" + snap.getSupplierId());
                boolean sold = soldKeys.contains(snap.getSupplierId() + ":" + snap.getRemoteKey());
                sb.append("• *").append(sanitize(snap.getProductName())).append("*\n");
                sb.append("  ").append(supName).append(" • Tồn: *").append(snap.getLastStock()).append("*");
                if (snap.getLastPriceVnd() != null && snap.getLastPriceVnd().signum() > 0) {
                    sb.append(" • Vốn: *").append(formatVnd(snap.getLastPriceVnd())).append("*");
                }
                sb.append(" • _").append(sold ? "✅ Đang bán" : "🏷️ Chưa bán").append("_\n");
            }
        }
        return new RenderedReply(sb.toString().trim(), new InlineKeyboardMarkup(List.of(
                List.of(btn("🌐 Xem số dư nguồn", CB_SUPPLIERS), btn("📋 Bảng lệnh", CB_MENU))
        )));
    }

    // ==================== PERIOD & NATURAL LANGUAGE PARSING ====================

    record ParsedPeriod(DateRange range, String remainder) {}

    static ParsedPeriod extractPeriodAndRemainder(String rawArgs, LocalDate todayVn) {
        if (rawArgs == null || rawArgs.isBlank()) {
            return new ParsedPeriod(rangeFromPeriodKey("TODAY", todayVn), "");
        }
        String text = rawArgs.trim();

        // 1. Ngày cụ thể dd/MM hoặc dd/MM/yyyy
        Matcher dm = EXPLICIT_DATE_PATTERN.matcher(text);
        if (dm.find()) {
            int day = Integer.parseInt(dm.group(1));
            int month = Integer.parseInt(dm.group(2));
            int year = todayVn.getYear();
            if (dm.group(3) != null) {
                int rawYear = Integer.parseInt(dm.group(3));
                year = rawYear < 100 ? (2000 + rawYear) : rawYear;
            }
            try {
                LocalDate specific = LocalDate.of(year, month, day);
                String rem = (text.substring(0, dm.start()) + " " + text.substring(dm.end()))
                        .replaceAll("(?iu)\\b(?:ngay|ngày)\\b", " ")
                        .replaceAll("\\s+", " ").trim();
                DateRange range = buildSingleDayRange("DAY_" + specific, "NGÀY " + specific.format(DATE_VN), specific);
                return new ParsedPeriod(range, rem);
            } catch (DateTimeException ignored) {
            }
        }

        String folded = foldVietnamese(text);
        if (containsToken(folded, "hom qua") || containsToken(folded, "homqua") || containsToken(folded, "hq")) {
            String rem = stripPeriodTokens(text, "(?iu)\\b(?:hôm\\s*qua|hom\\s*qua|homqua|hq)\\b");
            return new ParsedPeriod(rangeFromPeriodKey("YESTERDAY", todayVn), rem);
        }
        if (containsToken(folded, "thang truoc") || containsToken(folded, "thangtruoc")) {
            String rem = stripPeriodTokens(text, "(?iu)\\b(?:tháng\\s*trước|thang\\s*truoc|thangtruoc)\\b");
            return new ParsedPeriod(rangeFromPeriodKey("LAST_MONTH", todayVn), rem);
        }
        if (containsToken(folded, "thang nay") || containsToken(folded, "thangnay") || containsToken(folded, "thang")) {
            String rem = stripPeriodTokens(text, "(?iu)\\b(?:tháng\\s*này|thang\\s*nay|thangnay|tháng|thang)\\b");
            return new ParsedPeriod(rangeFromPeriodKey("MONTH", todayVn), rem);
        }
        if (containsToken(folded, "7 ngay") || containsToken(folded, "7ngay")
                || containsToken(folded, "tuan nay") || containsToken(folded, "tuannay") || containsToken(folded, "tuan")) {
            String rem = stripPeriodTokens(text, "(?iu)\\b(?:7\\s*ngày|7\\s*ngay|7ngay|tuần\\s*này|tuan\\s*nay|tuannay|tuần|tuan|7d)\\b");
            return new ParsedPeriod(rangeFromPeriodKey("7D", todayVn), rem);
        }
        if (containsToken(folded, "hom nay") || containsToken(folded, "homnay") || containsToken(folded, "hn")) {
            String rem = stripPeriodTokens(text, "(?iu)\\b(?:hôm\\s*nay|hom\\s*nay|homnay|hn)\\b");
            return new ParsedPeriod(rangeFromPeriodKey("TODAY", todayVn), rem);
        }

        return new ParsedPeriod(rangeFromPeriodKey("TODAY", todayVn), text);
    }

    static DateRange rangeFromPeriodKey(String key, LocalDate todayVn) {
        String upper = key != null ? key.trim().toUpperCase(Locale.ROOT) : "TODAY";
        return switch (upper) {
            case "YESTERDAY" -> {
                LocalDate y = todayVn.minusDays(1);
                yield buildSingleDayRange("YESTERDAY", "HÔM QUA (" + y.format(DATE_VN) + ")", y);
            }
            case "7D" -> {
                LocalDate start = todayVn.minusDays(6);
                yield buildRange("7D", "7 NGÀY (" + start.format(DateTimeFormatter.ofPattern("dd/MM"))
                        + " – " + todayVn.format(DATE_VN) + ")", start, todayVn.plusDays(1));
            }
            case "MONTH" -> {
                LocalDate start = todayVn.withDayOfMonth(1);
                yield buildRange("MONTH", "THÁNG " + todayVn.getMonthValue() + "/" + todayVn.getYear(), start, todayVn.plusDays(1));
            }
            case "LAST_MONTH" -> {
                YearMonth prev = YearMonth.from(todayVn).minusMonths(1);
                yield buildRange("LAST_MONTH", "THÁNG " + prev.getMonthValue() + "/" + prev.getYear(),
                        prev.atDay(1), prev.plusMonths(1).atDay(1));
            }
            default -> buildSingleDayRange("TODAY", "HÔM NAY (" + todayVn.format(DATE_VN) + ")", todayVn);
        };
    }

    private static DateRange buildSingleDayRange(String key, String label, LocalDate dateVn) {
        return buildRange(key, label, dateVn, dateVn.plusDays(1));
    }

    private static DateRange buildRange(String key, String label, LocalDate startDateVn, LocalDate endExclusiveVn) {
        Instant startInstant = startDateVn.atStartOfDay(VN_ZONE).toInstant();
        Instant endInstant = endExclusiveVn.atStartOfDay(VN_ZONE).toInstant();
        LocalDateTime dbStart = DashboardService.toDbLocalDateTime(startInstant);
        LocalDateTime dbEnd = DashboardService.toDbLocalDateTime(endInstant);
        return new DateRange(key, label, startInstant, endInstant, dbStart, dbEnd);
    }

    private record WalletFlowSummary(
            BigDecimal depositTotal, long depositCount,
            BigDecimal purchaseTotal, long purchaseCount,
            BigDecimal refundTotal, long refundCount,
            BigDecimal adminAddTotal, long adminAddCount,
            BigDecimal adminSubTotal, long adminSubCount
    ) {}

    private WalletFlowSummary summarizeWalletFlow(LocalDateTime startUtc, LocalDateTime endUtc) {
        if (walletTransactionRepository == null) {
            return new WalletFlowSummary(BigDecimal.ZERO, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO, 0,
                    BigDecimal.ZERO, 0, BigDecimal.ZERO, 0);
        }
        BigDecimal dep = BigDecimal.ZERO, pur = BigDecimal.ZERO, ref = BigDecimal.ZERO,
                add = BigDecimal.ZERO, sub = BigDecimal.ZERO;
        long depC = 0, purC = 0, refC = 0, addC = 0, subC = 0;

        List<Object[]> rows = walletTransactionRepository.summarizeByTypeBetween(startUtc, endUtc);
        if (rows != null) {
            for (Object[] r : rows) {
                if (r == null || r.length < 3 || r[0] == null) continue;
                String type = String.valueOf(r[0]).toUpperCase(Locale.ROOT);
                long cnt = r[1] instanceof Number n ? n.longValue() : 0L;
                BigDecimal sum = r[2] instanceof BigDecimal bd ? bd
                        : (r[2] instanceof Number n ? BigDecimal.valueOf(n.doubleValue()) : BigDecimal.ZERO);
                switch (type) {
                    case "DEPOSIT" -> { dep = sum; depC = cnt; }
                    case "PURCHASE" -> { pur = sum; purC = cnt; }
                    case "REFUND" -> { ref = sum; refC = cnt; }
                    case "ADMIN_ADJUST_ADD" -> { add = sum; addC = cnt; }
                    case "ADMIN_ADJUST_SUB" -> { sub = sum; subC = cnt; }
                }
            }
        }
        return new WalletFlowSummary(dep, depC, pur, purC, ref, refC, add, addC, sub, subC);
    }

    private InlineKeyboardMarkup buildPeriodKeyboard(String prefix, String activeKey, String viewType) {
        List<InlineKeyboardButton> row1 = List.of(
                btn(("TODAY".equals(activeKey) ? "• " : "") + "Hôm nay", prefix + "TODAY"),
                btn(("YESTERDAY".equals(activeKey) ? "• " : "") + "Hôm qua", prefix + "YESTERDAY"),
                btn(("7D".equals(activeKey) ? "• " : "") + "7 ngày", prefix + "7D"),
                btn(("MONTH".equals(activeKey) ? "• " : "") + "Tháng này", prefix + "MONTH")
        );
        String periodForSwitch = Set.of("TODAY", "YESTERDAY", "7D", "MONTH").contains(activeKey) ? activeKey : "TODAY";
        List<InlineKeyboardButton> row2 = switch (viewType) {
            case "PROD" -> List.of(
                    btn("📊 Tổng quan doanh thu", CB_REV_PREFIX + periodForSwitch),
                    btn("💰 Dòng tiền ví", CB_CASH_PREFIX + periodForSwitch)
            );
            case "CASH" -> List.of(
                    btn("📊 Tổng quan doanh thu", CB_REV_PREFIX + periodForSwitch),
                    btn("📦 Theo sản phẩm", CB_PROD_PREFIX + periodForSwitch)
            );
            default -> List.of(
                    btn("📦 Doanh thu từng SP", CB_PROD_PREFIX + periodForSwitch),
                    btn("💰 Dòng tiền ví", CB_CASH_PREFIX + periodForSwitch)
            );
        };
        return new InlineKeyboardMarkup(List.of(row1, row2));
    }

    private void sendReply(BotShopTelegramBot bot, Long chatId, RenderedReply reply) {
        sendReplyReturningMessageId(bot, chatId, reply);
    }

    private Integer sendReplyReturningMessageId(BotShopTelegramBot bot, Long chatId, RenderedReply reply) {
        SendMessage msg = new SendMessage();
        msg.setChatId(String.valueOf(chatId));
        msg.setText(reply.text());
        msg.setParseMode("Markdown");
        if (reply.keyboard() != null) {
            msg.setReplyMarkup(reply.keyboard());
        }
        try {
            Message sent = bot.execute(msg);
            return sent != null ? sent.getMessageId() : null;
        } catch (Exception ex) {
            log.warn("Không thể gửi phản hồi lệnh Admin tới chat {}: {}", chatId, ex.getMessage());
            return null;
        }
    }

    private static String stripLeadingMention(String text) {
        if (text.startsWith("@")) {
            int sp = text.indexOf(' ');
            if (sp > 0) {
                return text.substring(sp + 1).trim();
            }
        }
        return text;
    }

    static boolean isManualSyncTrigger(String trimmed) {
        if (trimmed == null || trimmed.isBlank()) return false;
        if (trimmed.startsWith("/")) {
            int sp = trimmed.indexOf(' ');
            String token = sp > 0 ? trimmed.substring(0, sp) : trimmed;
            int at = token.indexOf('@');
            if (at > 1) token = token.substring(0, at);
            String cmd = token.toLowerCase(Locale.ROOT);
            return "/quetkho".equals(cmd) || "/dongbo".equals(cmd) || "/sync".equals(cmd);
        }
        String folded = foldVietnamese(trimmed);
        return folded.equals("quet kho") || folded.equals("quet nguon")
                || folded.equals("dong bo nguon") || folded.equals("dong bo kho")
                || folded.equals("quet kho ngay") || folded.equals("check nguon");
    }

    private static String normalizeOrderCode(String raw) {
        String clean = raw.trim().toUpperCase(Locale.ROOT);
        if (clean.startsWith("#")) clean = clean.substring(1).trim();
        clean = clean.replaceAll("[\\s.\\-]+", "_");
        return clean;
    }

    private static String formatDeliveryModeLabel(String mode) {
        if (mode == null) return "Không rõ";
        return switch (mode.trim().toUpperCase(Locale.ROOT)) {
            case "AUTO" -> "⚡ Tự động (Kho)";
            case "MANUAL" -> "👤 Thủ công (Admin)";
            case "EXTERNAL_API" -> "🌐 Nguồn API";
            default -> sanitize(mode);
        };
    }

    private String formatOrderCustomer(OrderTable order) {
        String username = order.getCustomerUsername();
        if ((username == null || username.isBlank()) && order.getCustomer() != null) {
            username = order.getCustomer().getUsername();
        }
        String fullName = order.getCustomerFullName();
        if ((fullName == null || fullName.isBlank()) && order.getCustomer() != null) {
            fullName = order.getCustomer().getFirstName();
        }
        Long tgId = order.getCustomerTelegramId();
        if (tgId == null && order.getCustomer() != null) {
            tgId = order.getCustomer().getTelegramId();
        }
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

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) return s;
        return s.substring(0, max) + "...";
    }

    private void editOrSendReply(BotShopTelegramBot bot, long chatId, int messageId, RenderedReply reply) {
        EditMessageText edit = new EditMessageText();
        edit.setChatId(String.valueOf(chatId));
        edit.setMessageId(messageId);
        edit.setText(reply.text());
        edit.setParseMode("Markdown");
        if (reply.keyboard() != null) {
            edit.setReplyMarkup(reply.keyboard());
        }
        try {
            bot.execute(edit);
        } catch (Exception ex) {
            String msg = ex.getMessage() != null ? ex.getMessage().toLowerCase(Locale.ROOT) : "";
            if (msg.contains("message is not modified")) {
                return;
            }
            sendReply(bot, chatId, reply);
        }
    }

    private int resolveLiveStock(Product product) {
        if (product == null) return 0;
        if ("AUTO".equalsIgnoreCase(product.getDeliveryMode()) && accountRepository != null) {
            Long warehouseId = product.resolveWarehouseProductId();
            return warehouseId != null
                    ? Math.toIntExact(accountRepository.countByProductIdAndStatus(warehouseId, "AVAILABLE"))
                    : 0;
        }
        return product.getStockCount() != null ? Math.max(0, product.getStockCount()) : 0;
    }

    private static InlineKeyboardButton btn(String text, String callbackData) {
        InlineKeyboardButton b = new InlineKeyboardButton();
        b.setText(text);
        b.setCallbackData(callbackData);
        return b;
    }

    private static boolean containsToken(String folded, String phrase) {
        return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(phrase) + "(?![a-z0-9])").matcher(folded).find();
    }

    private static String stripPeriodTokens(String original, String regex) {
        return original.replaceAll(regex, " ").replaceAll("\\s+", " ").trim();
    }

    private static String stripNaturalRevenuePrefix(String original) {
        return original
                .replaceAll("(?iu)\\b(?:xem|cho\\s+tôi|cho\\s+toi|báo\\s+cáo|bao\\s+cao|tổng\\s+kết|tong\\s+ket|doanh\\s+thu|bán\\s+được\\s+bao\\s+nhiêu|ban\\s+duoc\\s+bao\\s+nhieu)\\b", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String cleanNaturalFiller(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("(?iu)\\b(?:của|cua|trong|từ|tu|về|ve|là|la|bao\\s*nhiêu|bao\\s*nhieu|được|duoc|bán|ban|tổng|tong|toàn\\s*shop|toan\\s*shop|shop|bot|ơi|oi|nhé|nhe|nhỉ|nhi|đi|di|với|voi)\\b", " ")
                .replaceAll("[?!.,:]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static boolean isAllProductsKeyword(String raw) {
        String f = foldVietnamese(raw);
        return f.equals("sp") || f.equals("san pham") || f.equals("tung san pham")
                || f.equals("cac san pham") || f.equals("tat ca san pham")
                || f.equals("top") || f.equals("top sp") || f.equals("top san pham");
    }

    static String foldVietnamese(String raw) {
        if (raw == null) return "";
        String norm = Normalizer.normalize(raw.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replace('đ', 'd');
        return norm.replaceAll("\\s+", " ").trim();
    }

    private static String formatPaymentMethodLabel(String method) {
        if (method == null) return "Khác";
        return switch (method.trim().toUpperCase(Locale.ROOT)) {
            case "BANK_TRANSFER" -> "Chuyển khoản NH";
            case "WALLET" -> "Ví Bot";
            case "FREE_VOUCHER" -> "Miễn phí (Voucher)";
            case "FREE" -> "Miễn phí";
            default -> sanitize(method);
        };
    }

    private static String formatGrowth(BigDecimal rate) {
        if (rate == null) return "";
        String arrow = rate.signum() > 0 ? "📈 +" : (rate.signum() < 0 ? "📉 " : "➖ ");
        return arrow + rate.stripTrailingZeros().toPlainString() + "% so với kỳ trước";
    }

    private static String formatVnd(BigDecimal amount) {
        return String.format(Locale.US, "%,dđ", amount != null ? amount.longValue() : 0L);
    }

    private static BigDecimal zeroIfNull(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    private static long zeroIfNullLong(Long value) {
        return value != null ? value : 0L;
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
}
