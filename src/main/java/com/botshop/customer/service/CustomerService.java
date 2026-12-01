package com.botshop.customer.service;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.common.dto.PageResponse;
import com.botshop.customer.dto.AdjustWalletRequest;
import com.botshop.customer.dto.TelegramCustomerDto;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import com.botshop.customer.specification.CustomerSpecification;
import com.botshop.order.dto.OrderListDto;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.wallet.dto.WalletTransactionDto;
import com.botshop.wallet.entity.Wallet;
import com.botshop.wallet.repository.WalletRepository;
import com.botshop.wallet.repository.WalletTransactionRepository;
import com.botshop.wallet.service.WalletService;
import com.botshop.user.AdminAuditLog;
import com.botshop.user.AdminAuditLogRepository;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import com.botshop.security.SecurityUtil;
import com.botshop.common.security.SensitiveActionRateLimiter;
import org.springframework.security.crypto.password.PasswordEncoder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
public class CustomerService {

    private final TelegramCustomerRepository customerRepository;
    private final WalletRepository walletRepository;
    private final WalletTransactionRepository walletTransactionRepository;
    private final WalletService walletService;
    private final OrderRepository orderRepository;
    private final BotMessageSender messageSender;
    private final BotConfig botConfig;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SensitiveActionRateLimiter rateLimiter;
    private final AdminAuditLogRepository adminAuditLogRepository;

    private static class OtpEntry {
        String code;
        LocalDateTime expiresAt;
        LocalDateTime createdAt;
        int attempts;
        String requestedByUsername;

        OtpEntry(String code, LocalDateTime expiresAt, String requestedByUsername) {
            this.code = code;
            this.expiresAt = expiresAt;
            this.createdAt = LocalDateTime.now();
            this.attempts = 0;
            this.requestedByUsername = requestedByUsername;
        }
    }

    private static final java.security.SecureRandom SECURE_RANDOM = new java.security.SecureRandom();
    private static final long CUSTOMER_SEEN_CACHE_TTL_MS = 5 * 60 * 1000L; // 5 phút
    private static final int CUSTOMER_SEEN_CACHE_MAX_SIZE = 5_000;

    private record CustomerSeenSnapshot(long syncedAtMs, String username, String firstName, String lastName) {
        boolean matchesProfile(String u, String f, String l) {
            return Objects.equals(username, u) && Objects.equals(firstName, f) && Objects.equals(lastName, l);
        }
    }

    private final java.util.concurrent.ConcurrentMap<Long, CustomerSeenSnapshot> recentCustomerCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentMap<String, OtpEntry> hardDeleteOtpCache = new java.util.concurrent.ConcurrentHashMap<>();

    public CustomerService(TelegramCustomerRepository customerRepository,
                           WalletRepository walletRepository,
                           WalletTransactionRepository walletTransactionRepository,
                           WalletService walletService,
                           OrderRepository orderRepository,
                           BotMessageSender messageSender,
                           BotConfig botConfig,
                           UserRepository userRepository,
                           PasswordEncoder passwordEncoder,
                           SensitiveActionRateLimiter rateLimiter,
                           AdminAuditLogRepository adminAuditLogRepository) {
        this.customerRepository = customerRepository;
        this.walletRepository = walletRepository;
        this.walletTransactionRepository = walletTransactionRepository;
        this.walletService = walletService;
        this.orderRepository = orderRepository;
        this.messageSender = messageSender;
        this.botConfig = botConfig;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.adminAuditLogRepository = adminAuditLogRepository;
    }

    @Transactional
    public TelegramCustomer saveOrUpdateCustomer(Long telegramId, String username, String firstName, String lastName) {
        return saveOrUpdateCustomer(telegramId, username, firstName, lastName, null);
    }

    @Transactional
    public TelegramCustomer saveOrUpdateCustomer(Long telegramId, String username, String firstName, String lastName,
            String telegramLanguageCode) {
        if (telegramId == null) {
            return null;
        }
        long nowMs = System.currentTimeMillis();
        CustomerSeenSnapshot cached = recentCustomerCache.get(telegramId);
        if (cached != null
                && (nowMs - cached.syncedAtMs()) < CUSTOMER_SEEN_CACHE_TTL_MS
                && cached.matchesProfile(username, firstName, lastName)) {
            return null;
        }

        TelegramCustomer saved = customerRepository.findByTelegramId(telegramId)
                .map(customer -> {
                    if (username != null && !username.isEmpty()) {
                        customer.setUsername(username);
                    }
                    if (firstName != null && !firstName.isEmpty()) {
                        customer.setFirstName(firstName);
                    }
                    if (lastName != null && !lastName.isEmpty()) {
                        customer.setLastName(lastName);
                    }
                    customer.setLastSeen(LocalDateTime.now());
                    if (Boolean.TRUE.equals(customer.getIsDeleted())) {
                        customer.setIsDeleted(false);
                        customer.setDeletedAt(null);
                    }
                    return customerRepository.save(customer);
                })
                .orElseGet(() -> {
                    String detectedLang = com.botshop.bot.i18n.BotLocaleService.detectFromTelegramLanguageCode(telegramLanguageCode);
                    TelegramCustomer newCustomer = TelegramCustomer.builder()
                            .telegramId(telegramId)
                            .username(username)
                            .firstName(firstName)
                            .lastName(lastName)
                            .language(detectedLang)
                            .totalOrders(0)
                            .totalSpent(BigDecimal.ZERO)
                            .isDeleted(false)
                            .build();
                    return customerRepository.save(newCustomer);
                });

        if (recentCustomerCache.size() >= CUSTOMER_SEEN_CACHE_MAX_SIZE) {
            recentCustomerCache.entrySet().removeIf(e -> (nowMs - e.getValue().syncedAtMs()) >= CUSTOMER_SEEN_CACHE_TTL_MS);
            if (recentCustomerCache.size() >= CUSTOMER_SEEN_CACHE_MAX_SIZE) {
                recentCustomerCache.clear();
            }
        }
        recentCustomerCache.put(telegramId, new CustomerSeenSnapshot(nowMs, username, firstName, lastName));
        return saved;
    }

    @Transactional(readOnly = true)
    public PageResponse<TelegramCustomerDto> getCustomers(String keyword, Boolean isDeleted, int page, int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "lastSeen"));
        
        Specification<TelegramCustomer> spec = Specification.where(CustomerSpecification.searchByKeyword(keyword))
                .and(CustomerSpecification.filterByDeleted(isDeleted));

        Page<TelegramCustomer> customerPage = customerRepository.findAll(spec, pageable);
        Page<TelegramCustomerDto> dtoPage = customerPage.map(c -> {
            BigDecimal balance = walletRepository.findByCustomerId(c.getId()).map(Wallet::getBalance).orElse(BigDecimal.ZERO);
            return TelegramCustomerDto.fromEntity(c, balance);
        });
        return PageResponse.of(dtoPage);
    }

    @Transactional(readOnly = true)
    public TelegramCustomerDto getCustomerById(Long id) {
        TelegramCustomer customer = customerRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + id));
        BigDecimal balance = walletRepository.findByCustomerId(id).map(Wallet::getBalance).orElse(BigDecimal.ZERO);
        return TelegramCustomerDto.fromEntity(customer, balance);
    }

    @Transactional(readOnly = true)
    public List<WalletTransactionDto> getCustomerWalletTransactions(Long customerId) {
        return walletRepository.findByCustomerId(customerId)
                .map(wallet -> walletTransactionRepository.findByWalletIdOrderByCreatedAtDesc(wallet.getId())
                        .stream()
                        .map(WalletTransactionDto::fromEntity)
                        .collect(Collectors.toList()))
                .orElse(Collections.emptyList());
    }

    @Transactional(readOnly = true)
    public List<OrderListDto> getCustomerOrders(Long customerId) {
        TelegramCustomer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + customerId));
        return orderRepository.findByCustomerTelegramIdOrderByCreatedAtDesc(customer.getTelegramId())
                .stream()
                .map(OrderListDto::fromEntity)
                .collect(Collectors.toList());
    }

    @Transactional
    public void softDeleteCustomer(Long id) {
        TelegramCustomer customer = customerRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + id));
        customer.setIsDeleted(true);
        customer.setDeletedAt(LocalDateTime.now());
        customerRepository.save(customer);
        if (customer.getTelegramId() != null) recentCustomerCache.remove(customer.getTelegramId());
        log.info("Soft deleted telegram customer ID: {}, TelegramID: {}", id, customer.getTelegramId());
    }

    @Transactional
    public void softDeleteCustomersBatch(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        List<TelegramCustomer> customers = customerRepository.findAllById(ids);
        LocalDateTime now = LocalDateTime.now();
        customers.forEach(c -> {
            c.setIsDeleted(true);
            c.setDeletedAt(now);
            if (c.getTelegramId() != null) recentCustomerCache.remove(c.getTelegramId());
        });
        customerRepository.saveAll(customers);
        log.info("Batch soft deleted {} telegram customers", customers.size());
    }

    @Transactional
    public void restoreCustomer(Long id) {
        TelegramCustomer customer = customerRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + id));
        customer.setIsDeleted(false);
        customer.setDeletedAt(null);
        customerRepository.save(customer);
        log.info("Restored telegram customer ID: {}, TelegramID: {}", id, customer.getTelegramId());
    }

    @Transactional
    public void restoreCustomersBatch(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        List<TelegramCustomer> customers = customerRepository.findAllById(ids);
        customers.forEach(c -> {
            c.setIsDeleted(false);
            c.setDeletedAt(null);
        });
        customerRepository.saveAll(customers);
        log.info("Batch restored {} telegram customers", customers.size());
    }

    public void requestHardDeleteOtp(Long customerId, String adminUsername) {
        TelegramCustomer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + customerId));

        if ("Anonymous".equals(customer.getFirstName()) && Boolean.TRUE.equals(customer.getIsDeleted())) {
            throw new RuntimeException("Khách hàng này đã được ẩn danh/xóa trước đó rồi.");
        }

        User adminUser = userRepository.findByUsername(adminUsername)
                .filter(u -> Boolean.TRUE.equals(u.getIsActive()) && !Boolean.TRUE.equals(u.getIsDeleted()))
                .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản quản trị hợp lệ đang đăng nhập: " + adminUsername));

        String telegramChatIdStr = adminUser.getTelegramChatId();
        if (telegramChatIdStr == null || telegramChatIdStr.trim().isEmpty()) {
            throw new RuntimeException("Bạn chưa cấu hình Telegram ID. Vui lòng vào mục 'Hồ sơ cá nhân' để thiết lập Telegram Chat ID bảo mật!");
        }

        Long adminChatId;
        try {
            adminChatId = Long.parseLong(telegramChatIdStr.trim());
        } catch (NumberFormatException e) {
            throw new RuntimeException("Telegram Chat ID trong hồ sơ cá nhân không hợp lệ (phải là số). Vui lòng cập nhật lại!");
        }

        String cacheKey = customerId + ":" + adminUsername;
        OtpEntry existingEntry = hardDeleteOtpCache.get(cacheKey);
        if (existingEntry != null && existingEntry.createdAt != null) {
            long secondsPassed = Duration.between(existingEntry.createdAt, LocalDateTime.now()).getSeconds();
            if (secondsPassed < 60) {
                throw new RuntimeException("Vui lòng đợi " + (60 - secondsPassed) + " giây trước khi yêu cầu lại mã OTP mới.");
            }
        }

        String otp = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
        hardDeleteOtpCache.put(cacheKey, new OtpEntry(otp, LocalDateTime.now().plusMinutes(5), adminUsername));

        BigDecimal walletBalance = walletRepository.findByCustomerId(customerId).map(Wallet::getBalance).orElse(BigDecimal.ZERO);
        String customerName = Stream.of(customer.getFirstName(), customer.getLastName()).filter(Objects::nonNull).collect(Collectors.joining(" "));
        if (customerName.isEmpty()) customerName = "N/A";
        String usernameStr = customer.getUsername() != null ? "@" + customer.getUsername() : "Chưa có";

        String message = "🚨 **CẢNH BÁO BẢO MẬT: YÊU CẦU ẨN DANH / XÓA KHÁCH HÀNG**\n\n"
                + "👤 **Khách hàng:** " + customerName + " (" + usernameStr + " - ID: `" + customer.getTelegramId() + "`)\n"
                + "💰 **Số dư ví hiện tại:** " + String.format("%,d", walletBalance.longValue()) + "đ\n"
                + "📦 **Tổng đơn hàng:** " + customer.getTotalOrders() + " đơn\n\n"
                + "🔑 **MÃ XÁC NHẬN (OTP):** `" + otp + "`\n"
                + "⏱ **Hiệu lực:** 5 phút.\n\n"
                + "⚠️ *Lưu ý: Hành động này sẽ ẩn danh thông tin cá nhân của khách. Dữ liệu kế toán sổ cái được bảo toàn.*";

        try {
            Integer messageId = messageSender.sendMessageToUser(adminChatId, message);
            if (messageId == null) {
                throw new RuntimeException("Bot không phản hồi. Vui lòng kiểm tra lại xem Bot đã được Bật (Trạng thái RUNNING) trong trang Cấu hình chưa!");
            }
        } catch (Exception e) {
            log.error("Lỗi gửi mã OTP xóa vĩnh viễn đến Telegram Admin {}: {}", adminChatId, e.getMessage());
            throw new RuntimeException("Không thể gửi tin nhắn OTP qua Telegram Bot (Chi tiết: " + e.getMessage() + "). Vui lòng đảm bảo Bot Telegram đang chạy và bạn đã bấm /start với Bot!");
        }
    }

    @Transactional
    public void hardDeleteCustomer(Long id, String otp, String adminUsername) {
        if (otp == null || otp.trim().isEmpty()) {
            throw new RuntimeException("Vui lòng nhập mã OTP xác nhận được gửi về Telegram Admin");
        }

        String cacheKey = id + ":" + adminUsername;
        OtpEntry entry = hardDeleteOtpCache.get(cacheKey);
        if (entry == null || entry.expiresAt.isBefore(LocalDateTime.now())) {
            hardDeleteOtpCache.remove(cacheKey);
            throw new RuntimeException("Mã OTP đã hết hạn hoặc chưa được yêu cầu. Vui lòng bấm 'Nhận mã OTP' lại.");
        }

        if (!entry.requestedByUsername.equals(adminUsername)) {
            throw new RuntimeException("Mã OTP này không thuộc phiên yêu cầu của tài khoản bạn. Vui lòng lấy mã mới.");
        }

        if (!entry.code.equals(otp.trim())) {
            entry.attempts++;
            if (entry.attempts >= 5) {
                hardDeleteOtpCache.remove(cacheKey);
                throw new RuntimeException("Bạn đã nhập sai mã OTP quá 5 lần. Vui lòng yêu cầu mã mới.");
            }
            throw new RuntimeException("Mã OTP không chính xác. Vui lòng kiểm tra lại tin nhắn trên Telegram của bạn.");
        }

        hardDeleteOtpCache.remove(cacheKey);

        TelegramCustomer customer = customerRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy khách hàng với ID: " + id));

        if ("Anonymous".equals(customer.getFirstName()) && Boolean.TRUE.equals(customer.getIsDeleted())) {
            throw new RuntimeException("Khách hàng này đã được ẩn danh/xóa trước đó rồi.");
        }

        // 1. Kiểm tra số dư ví: Bắt buộc số dư = 0 mới cho phép ẩn danh
        Wallet wallet = walletRepository.findByCustomerId(id).orElse(null);
        if (wallet != null && wallet.getBalance() != null && wallet.getBalance().compareTo(BigDecimal.ZERO) > 0) {
            throw new RuntimeException("Không thể ẩn danh khách hàng này do ví vẫn còn số dư ("
                    + String.format("%,d", wallet.getBalance().longValue()) + "đ). Vui lòng hoàn tiền hoặc điều chỉnh ví về 0đ trước!");
        }

        // 2. Kiểm tra các đơn hàng đang xử lý
        List<OrderTable> orders = orderRepository.findByCustomerTelegramIdOrderByCreatedAtDesc(customer.getTelegramId());
        Set<String> activeStatuses = Set.of("PENDING", "DELIVERY_PENDING", "PAID_REVIEW_REQUIRED", "PAID_MANUAL_PENDING");
        boolean hasActiveOrders = orders.stream().anyMatch(o -> activeStatuses.contains(o.getStatus()));
        if (hasActiveOrders) {
            throw new RuntimeException("Không thể ẩn danh khách hàng do vẫn còn đơn hàng đang trong tiến trình xử lý/chờ giao!");
        }

        // 3. Thực hiện Anonymization (Ẩn danh hóa) - Bảo toàn 100% ledger kế toán và Order
        String originalName = Stream.of(customer.getFirstName(), customer.getLastName()).filter(Objects::nonNull).collect(Collectors.joining(" "));
        if (originalName.isEmpty()) originalName = "N/A";
        Long originalTelegramId = customer.getTelegramId();

        customer.setUsername("ANON_" + customer.getId());
        customer.setFirstName("Anonymous");
        customer.setLastName(null);
        customer.setIsDeleted(true);
        customer.setDeletedAt(LocalDateTime.now());
        customerRepository.save(customer);
        if (originalTelegramId != null) recentCustomerCache.remove(originalTelegramId);

        log.warn("Anonymized customer ID: {}, TelegramID: {} by admin: {}", id, originalTelegramId, adminUsername);

        // 4. Lưu vết hành động vào Admin Audit Log
        AdminAuditLog auditLog = AdminAuditLog.builder()
                .adminUsername(adminUsername)
                .actionType("HARD_DELETE_CUSTOMER")
                .targetId(String.valueOf(id))
                .details("Xóa vĩnh viễn (Ẩn danh) khách hàng. Tên gốc: " + originalName + " (Telegram ID cũ: " + originalTelegramId + ")")
                .build();
        adminAuditLogRepository.save(auditLog);

        // 5. Gửi thông báo thành công về Telegram của chính Admin thực hiện
        User adminUser = userRepository.findByUsername(adminUsername).orElse(null);
        if (adminUser != null && adminUser.getTelegramChatId() != null && !adminUser.getTelegramChatId().isBlank()) {
            try {
                Long adminChatId = Long.parseLong(adminUser.getTelegramChatId().trim());
                String notifyMsg = "✅ **ĐÃ ẨN DANH KHÁCH HÀNG THÀNH CÔNG**\n\n"
                        + "👤 **Người thực hiện:** `" + adminUsername + "`\n"
                        + "Khách hàng cũ: **" + originalName + "** (ID: `" + originalTelegramId + "`)\n"
                        + "Thông tin cá nhân đã được ẩn danh an toàn. Toàn bộ lịch sử tài chính & đơn hàng được bảo toàn phục vụ đối soát kế toán.";
                messageSender.sendMessageToUser(adminChatId, notifyMsg);
            } catch (Exception ignored) {
            }
        }
    }

    @Transactional
    public void adjustCustomerWallet(Long customerId, AdjustWalletRequest request) {
        Long currentUserId = SecurityUtil.getCurrentUserId();
        User currentUser = userRepository.findById(currentUserId)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy tài khoản quản trị thực hiện thao tác"));

        if (request.getAdminPassword() == null || request.getAdminPassword().isBlank()) {
            throw new RuntimeException("Vui lòng nhập mật khẩu xác nhận của bạn để thực hiện thao tác này");
        }

        rateLimiter.checkAllowed(currentUser.getUsername());
        if (!passwordEncoder.matches(request.getAdminPassword(), currentUser.getPassword())) {
            rateLimiter.recordFailedAttempt(currentUser.getUsername());
            throw new RuntimeException("Mật khẩu xác nhận không chính xác.");
        }
        rateLimiter.reset(currentUser.getUsername());

        BigDecimal amount = request.getAmount();
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new RuntimeException("Số tiền điều chỉnh phải lớn hơn 0");
        }

        BigDecimal signedAmount;
        String action = request.getAction();
        if ("REFUND".equalsIgnoreCase(action) || "SUBTRACT".equalsIgnoreCase(action)) {
            signedAmount = amount.negate();
        } else if ("DEPOSIT".equalsIgnoreCase(action) || "ADD".equalsIgnoreCase(action)) {
            signedAmount = amount;
        } else {
            throw new RuntimeException("Hành động không hợp lệ. Chỉ chấp nhận DEPOSIT (cộng) hoặc REFUND (trừ)");
        }

        var tx = walletService.adminAdjust(customerId, signedAmount, request.getReason(), request.getRequestId());

        // Gửi tin nhắn Telegram cho khách hàng
        TelegramCustomer customer = customerRepository.findById(customerId).orElse(null);
        if (customer != null && customer.getTelegramId() != null) {
            String botMessage;
            if (signedAmount.signum() < 0) {
                botMessage = "💸 **THÔNG BÁO ĐIỀU CHỈNH GIẢM VÍ**\n\n" +
                        "Admin đã thực hiện trừ số tiền: **-" + String.format("%,d", amount.longValue()) + "đ**\n" +
                        "📝 Lý do: *" + request.getReason() + "*\n" +
                        "💰 Số dư ví hiện tại: **" + String.format("%,d", tx.getBalanceAfter().longValue()) + "đ**";
            } else {
                botMessage = "🎁 **THÔNG BÁO CỘNG TIỀN VÍ**\n\n" +
                        "Admin đã cộng số tiền: **+" + String.format("%,d", amount.longValue()) + "đ** vào ví của bạn.\n" +
                        "📝 Lý do: *" + request.getReason() + "*\n" +
                        "💰 Số dư ví hiện tại: **" + String.format("%,d", tx.getBalanceAfter().longValue()) + "đ**";
            }
            try {
                messageSender.sendMessageToUser(customer.getTelegramId(), botMessage);
            } catch (Exception e) {
                log.error("Không thể gửi tin nhắn Telegram cho khách hàng {}: {}", customer.getTelegramId(), e.getMessage());
            }
        }
    }
}
