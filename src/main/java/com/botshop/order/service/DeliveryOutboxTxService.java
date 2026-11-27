package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.account.service.AccountReservationService;
import com.botshop.account.util.CredentialMasker;
import com.botshop.notification.service.NotificationService;
import com.botshop.order.dto.manual.AvailableAccountDto;
import com.botshop.order.dto.manual.AvailableAccountPageDto;
import com.botshop.order.dto.manual.CompleteManualDeliveryRequest;
import com.botshop.order.dto.manual.ReservedAccountDto;
import com.botshop.order.entity.DeliveryOutbox;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.enums.DeliverySource;
import com.botshop.order.enums.DeliveryUncertainReason;
import com.botshop.order.repository.DeliveryOutboxRepository;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class DeliveryOutboxTxService {

    public record ClaimedOutbox(Long id, Long orderId, Long customerTelegramId, String credentialContent, String lockToken) {}

    private final DeliveryOutboxRepository outboxRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final AccountRepository accountRepository;
    private final AccountReservationService accountReservationService;
    private final NotificationService notificationService;
    private final DeliveryContentBuilder deliveryContentBuilder;
    private final AdminOrderTelegramNotifier adminOrderTelegramNotifier;

    public DeliveryOutboxTxService(DeliveryOutboxRepository outboxRepository,
                                   OrderRepository orderRepository,
                                   OrderItemRepository orderItemRepository,
                                   AccountRepository accountRepository,
                                   AccountReservationService accountReservationService,
                                   NotificationService notificationService,
                                   DeliveryContentBuilder deliveryContentBuilder) {
        this(outboxRepository, orderRepository, orderItemRepository, accountRepository,
                accountReservationService, notificationService, deliveryContentBuilder, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public DeliveryOutboxTxService(DeliveryOutboxRepository outboxRepository,
                                   OrderRepository orderRepository,
                                   OrderItemRepository orderItemRepository,
                                   AccountRepository accountRepository,
                                   AccountReservationService accountReservationService,
                                   NotificationService notificationService,
                                   DeliveryContentBuilder deliveryContentBuilder,
                                   @org.springframework.beans.factory.annotation.Autowired(required = false)
                                   AdminOrderTelegramNotifier adminOrderTelegramNotifier) {
        this.outboxRepository = outboxRepository;
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.accountRepository = accountRepository;
        this.accountReservationService = accountReservationService;
        this.notificationService = notificationService;
        this.deliveryContentBuilder = deliveryContentBuilder;
        this.adminOrderTelegramNotifier = adminOrderTelegramNotifier;
    }

    // Lease phải dài hơn nhiều lần khoảng cách tối đa giữa hai lần renewLease (= socket timeout của
    // một message, BotInstanceFactory.SOCKET_TIMEOUT_MS = 60s), nếu không worker khác sẽ cướp bản ghi
    // của một worker vẫn đang gửi và khách nhận credential hai lần.
    static final int LEASE_MINUTES = 5;

    @Transactional
    public List<ClaimedOutbox> claimBatch(String lockToken) {
        LocalDateTime now = LocalDateTime.now();
        List<DeliveryOutbox> list = outboxRepository.findClaimableForUpdate(now, PageRequest.of(0, 10));
        List<ClaimedOutbox> claims = new ArrayList<>();
        for (DeliveryOutbox item : list) {
            // Query chỉ trả PENDING (tới hạn) hoặc PROCESSING (lease hết hạn). Vì renewLease được gọi
            // trước từng chunk, PROCESSING ở đây chỉ còn một nghĩa: tiến trình trước đã chết giữa lúc gửi.
            // Telegram có thể đã giao credential mà không ai kịp ghi lại -> chặn hoàn 100%.
            if ("PROCESSING".equals(item.getStatus())) {
                item.setDeliveryUncertain(true);
                item.setDeliveryUncertainAt(now);
                item.setDeliveryUncertainReason(DeliveryUncertainReason.LOCK_EXPIRED_WHILE_PROCESSING);
                log.warn("Outbox #{} (đơn {}) bị nhặt lại do lease hết hạn khi đang PROCESSING: đánh dấu deliveryUncertain",
                        item.getId(), item.getOrderId());
            }
            item.setStatus("PROCESSING");
            item.setLockToken(lockToken);
            item.setLockedUntil(now.plusMinutes(LEASE_MINUTES));
            outboxRepository.save(item);
            claims.add(new ClaimedOutbox(item.getId(), item.getOrderId(), item.getCustomerTelegramId(), item.getCredentialContent(), lockToken));
        }
        return claims;
    }

    /**
     * Gia hạn lease cho một bản ghi đang gửi dở. Trả false khi bản ghi đã bị worker khác cướp hoặc
     * đã chuyển trạng thái — caller phải dừng gửi ngay, nếu không khách nhận credential hai lần.
     */
    @Transactional
    public boolean renewLease(Long outboxId, String lockToken) {
        DeliveryOutbox outbox = outboxRepository.findByIdForUpdate(outboxId).orElse(null);
        if (outbox == null || !"PROCESSING".equals(outbox.getStatus()) || !lockToken.equals(outbox.getLockToken())) {
            return false;
        }
        outbox.setLockedUntil(LocalDateTime.now().plusMinutes(LEASE_MINUTES));
        outboxRepository.save(outbox);
        return true;
    }

    @Transactional
    public void completeDelivery(Long outboxId, String lockToken, boolean success, Long telegramMessageId, String error) {
        completeDelivery(outboxId, lockToken, success, telegramMessageId, error, false);
    }

    @Transactional
    public void completeDelivery(Long outboxId, String lockToken, boolean success, Long telegramMessageId, String error,
                                 boolean uncertain) {
        DeliveryOutbox outbox = outboxRepository.findByIdForUpdate(outboxId).orElse(null);
        if (outbox == null || !"PROCESSING".equals(outbox.getStatus()) || !lockToken.equals(outbox.getLockToken())) {
            return;
        }
        if (!success && uncertain) {
            // Chỉ bật: một lần timeout từng xảy ra thì khách có thể đã cầm credential, retry thành công sau cũng vậy.
            // Không ghi đè lý do cũ: LOCK_EXPIRED_WHILE_PROCESSING nặng hơn và phải giữ nguyên cho Admin.
            outbox.setDeliveryUncertain(true);
            if (outbox.getDeliveryUncertainReason() == null) {
                outbox.setDeliveryUncertainAt(LocalDateTime.now());
                outbox.setDeliveryUncertainReason(DeliveryUncertainReason.SEND_TIMEOUT_OR_5XX);
            }
        }

        if (success) {
            outbox.setStatus("SENT");
            outbox.setLockToken(null);
            outbox.setLockedUntil(null);
            outbox.setTelegramMessageId(telegramMessageId);
            outboxRepository.save(outbox);

            OrderTable order = orderRepository.findByIdForUpdate(outbox.getOrderId()).orElse(null);
            if (order != null) {
                if ("DELIVERY_PENDING".equals(order.getStatus())) {
                    order.setStatus("COMPLETED");
                    orderRepository.save(order);
                    if (adminOrderTelegramNotifier != null) {
                        adminOrderTelegramNotifier.notifyOrderCompletedAfterCommit(order);
                    }
                } else if (!isManualCompleted(order)) {
                    outbox.setStatus("SENT_REVIEW_REQUIRED");
                    outboxRepository.save(outbox);
                    orderRepository.save(order);
                } else {
                    orderRepository.save(order);
                }
            }
        } else {
            if (telegramMessageId != null) {
                // Ít nhất 1 phần nội dung đã tới khách: không retry (tránh gửi lặp) và không đưa vào FAILED
                // (FAILED cho phép hoàn 100% trong khi khách đã cầm credential).
                outbox.setStatus("PARTIAL_SENT_REVIEW_REQUIRED");
                outbox.setTelegramMessageId(telegramMessageId);
                outbox.setLastError(error);
                outbox.setLockToken(null);
                outbox.setLockedUntil(null);
                outboxRepository.save(outbox);

                OrderTable order = orderRepository.findByIdForUpdate(outbox.getOrderId()).orElse(null);
                if (order != null) {
                    if ("DELIVERY_PENDING".equals(order.getStatus())) {
                        order.setStatus("DELIVERY_REVIEW_REQUIRED");
                        orderRepository.save(order);
                    }
                    String partialMsg = "Đơn hàng " + order.getOrderCode() + " mới gửi được một phần nội dung cho khách (" + error
                            + "). Kiểm tra chat và gửi bù thủ công, KHÔNG hoàn tiền nếu khách đã nhận tài khoản.";
                    notificationService.createNotification(
                        "Giao hàng một phần",
                        partialMsg,
                        "DELIVERY_FAILED",
                        order.getOrderCode()
                    );
                    if (adminOrderTelegramNotifier != null) {
                        adminOrderTelegramNotifier.notifyOrderIssueAfterCommit(order, "GIAO HÀNG MỘT PHẦN", partialMsg);
                    }
                }
                return;
            }

            outbox.setRetryCount(outbox.getRetryCount() + 1);
            outbox.setLastError(error);
            outbox.setLockToken(null);
            outbox.setLockedUntil(null);

            if (outbox.getRetryCount() >= 5) {
                outbox.setStatus("FAILED");
                OrderTable order = orderRepository.findByIdForUpdate(outbox.getOrderId()).orElse(null);
                if (order != null && isManualCompleted(order)) {
                    // Đơn MANUAL đã được Admin chốt: giữ COMPLETED, chỉ cảnh báo để Admin gửi lại
                    String manualFailMsg = "Đơn hàng " + order.getOrderCode() + " đã chốt nhưng bot gửi Telegram cho khách thất bại 5 lần. Bấm Gửi lại, hoặc nếu đã tự nhắn hàng cho khách thì bấm Đã giao ngoài bot (để khóa hoàn tiền).";
                    notificationService.createNotification(
                        "Bot gửi hàng đơn thủ công thất bại",
                        manualFailMsg,
                        "DELIVERY_FAILED",
                        order.getOrderCode()
                    );
                    if (adminOrderTelegramNotifier != null) {
                        adminOrderTelegramNotifier.notifyOrderIssueAfterCommit(order, "BOT GỬI HÀNG ĐƠN THỦ CÔNG THẤT BẠI", manualFailMsg);
                    }
                } else if (order != null) {
                    order.setStatus("DELIVERY_FAILED");
                    orderRepository.save(order);

                    String autoFailMsg = "Đơn hàng " + order.getOrderCode() + " đã gửi thất bại 5 lần liên tiếp. Vui lòng kiểm tra và xử lý thủ công!";
                    notificationService.createNotification(
                        "Cảnh báo giao hàng thất bại",
                        autoFailMsg,
                        "DELIVERY_FAILED",
                        order.getOrderCode()
                    );
                    if (adminOrderTelegramNotifier != null) {
                        adminOrderTelegramNotifier.notifyOrderIssueAfterCommit(order, "CẢNH BÁO GIAO HÀNG THẤT BẠI", autoFailMsg);
                    }
                }
            } else {
                outbox.setStatus("PENDING");
                outbox.setNextAttemptAt(LocalDateTime.now().plusSeconds(calculateRetryDelaySeconds(outbox.getRetryCount())));
            }
            outboxRepository.save(outbox);
        }
    }

    static final long INITIAL_RETRY_DELAY_SECONDS = 10L;
    static final long MAX_RETRY_DELAY_SECONDS = 300L;

    static long calculateRetryDelaySeconds(int retryCount) {
        int exponent = Math.max(0, Math.min(retryCount - 1, 10));
        long delay = INITIAL_RETRY_DELAY_SECONDS * (1L << exponent);
        return Math.min(delay, MAX_RETRY_DELAY_SECONDS);
    }

    @Transactional
    public void retryDelivery(Long orderId) {
        DeliveryOutbox outbox = outboxRepository.findByOrderIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy outbox của đơn hàng #" + orderId));
        if (!"FAILED".equals(outbox.getStatus())) {
            throw new IllegalStateException("Chỉ được retry outbox đang ở trạng thái FAILED");
        }

        OrderTable order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn hàng #" + orderId));
        boolean manualCompleted = isManualCompleted(order);
        boolean autoFailed = ("AUTO".equalsIgnoreCase(order.getDeliveryMode())
                || "EXTERNAL_API".equalsIgnoreCase(order.getDeliveryMode()))
                && "DELIVERY_FAILED".equals(order.getStatus());
        if (!autoFailed && !manualCompleted) {
            throw new IllegalStateException("Chỉ được gửi lại đơn tự động đang ở trạng thái DELIVERY_FAILED hoặc đơn thủ công đã hoàn tất");
        }

        outbox.setStatus("PENDING");
        outbox.setRetryCount(0);
        outbox.setLastError(null);
        outbox.setNextAttemptAt(LocalDateTime.now());
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        outboxRepository.save(outbox);

        if (autoFailed) {
            order.setStatus("DELIVERY_PENDING");
            orderRepository.save(order);
        }
    }

    private boolean isManualCompleted(OrderTable order) {
        return "MANUAL".equalsIgnoreCase(order.getDeliveryMode()) && "COMPLETED".equals(order.getStatus());
    }

    // 1. Lấy danh sách tài khoản khả dụng (có phân trang & che mờ password)
    @Transactional(readOnly = true)
    public AvailableAccountPageDto getAvailableAccountsForItem(Long orderId, Long orderItemId, int page, int size) {
        OrderTable order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng #" + orderId));

        OrderItem item = orderItemRepository.findById(orderItemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy OrderItem #" + orderItemId));

        if (!item.getOrder().getId().equals(orderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "OrderItem không thuộc đơn hàng này");
        }

        boolean valid = "MANUAL".equalsIgnoreCase(order.getDeliveryMode())
                && "PAID_MANUAL_PENDING".equals(order.getStatus());

        if (!valid) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn hàng không ở trạng thái được phép chọn tài khoản từ kho");
        }

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        Pageable pageable = PageRequest.of(safePage, safeSize);
        Page<Account> accountPage = accountRepository.findPageByProductIdAndStatus(item.getProduct().getId(), "AVAILABLE", pageable);

        List<String> schema = CredentialMasker.schemaOf(item.getProduct() != null ? item.getProduct().getAccountFormat() : null);

        List<AvailableAccountDto> dtos = accountPage.getContent().stream()
                .map(acc -> new AvailableAccountDto(acc.getId(), schema, CredentialMasker.maskSecretFields(acc.getAccountData(), schema)))
                .toList();

        return new AvailableAccountPageDto(dtos, accountPage.getTotalElements(), safePage, safeSize, accountPage.getTotalPages());
    }

    // 2. Giữ chỗ tài khoản (Lock Order -> OrderItem -> Account)
    @Transactional
    public ReservedAccountDto reserveAccountForItem(Long orderId, Long orderItemId, Long accountId, boolean revealSecrets) {
        OrderTable order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng #" + orderId));

        boolean valid = "MANUAL".equalsIgnoreCase(order.getDeliveryMode())
                && "PAID_MANUAL_PENDING".equals(order.getStatus());
        if (!valid) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Chỉ đơn giao thủ công đang chờ giao mới được chọn tài khoản từ kho");
        }

        OrderItem item = orderItemRepository.findByIdForUpdate(orderItemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy OrderItem #" + orderItemId));
        if (!item.getOrder().getId().equals(orderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "OrderItem không thuộc đơn hàng này");
        }

        List<Account> currentReserved = accountRepository.findByOrderItemIdAndStatusForUpdate(item.getId(), "RESERVED");
        if (currentReserved.size() >= item.getQuantity()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đã chọn đủ số lượng tài khoản cho mục này (" + item.getQuantity() + ")");
        }

        Account targetAccount = accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy tài khoản #" + accountId));

        if (!targetAccount.getProduct().getId().equals(item.getProduct().getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tài khoản không thuộc sản phẩm của đơn hàng");
        }

        if (!"AVAILABLE".equals(targetAccount.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tài khoản vừa được sử dụng bởi giao dịch khác");
        }

        targetAccount.setStatus("RESERVED");
        targetAccount.setOrderItem(item);
        accountRepository.save(targetAccount);

        // STAFF không được xem plaintext: nếu không, reserve/release lặp lại sẽ đọc được toàn bộ kho của sản phẩm
        List<String> schema = CredentialMasker.schemaOf(item.getProduct() != null ? item.getProduct().getAccountFormat() : null);
        List<String> data = revealSecrets
                ? targetAccount.getAccountData()
                : CredentialMasker.maskSecretFields(targetAccount.getAccountData(), schema);

        return new ReservedAccountDto(targetAccount.getId(), item.getId(), schema, data, "RESERVED");
    }

    // 3. Bỏ chọn tài khoản (Lock Order -> OrderItem -> Account)
    @Transactional
    public void releaseReservedAccount(Long orderId, Long orderItemId, Long accountId) {
        OrderTable order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng #" + orderId));

        boolean valid = "MANUAL".equalsIgnoreCase(order.getDeliveryMode())
                && "PAID_MANUAL_PENDING".equals(order.getStatus());
        if (!valid) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn hàng không còn được phép hoàn tài khoản");
        }

        OrderItem item = orderItemRepository.findByIdForUpdate(orderItemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy OrderItem #" + orderItemId));
        if (!item.getOrder().getId().equals(orderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "OrderItem không thuộc đơn hàng này");
        }

        Account account = accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy tài khoản #" + accountId));

        boolean belongsToItem = account.getOrderItem() != null && account.getOrderItem().getId().equals(orderItemId);
        if (!"RESERVED".equals(account.getStatus()) || !belongsToItem) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tài khoản không được giữ bởi mục đơn hàng này");
        }

        account.setStatus("AVAILABLE");
        account.setOrderItem(null);
        accountRepository.save(account);
    }

    // 4. Hoàn tất đơn MANUAL (Lock OrderTable -> OrderItem ORDER BY id ASC -> Account ORDER BY id ASC)
    @Transactional
    public void completeManualDelivery(Long orderId, CompleteManualDeliveryRequest request, String adminUsername) {
        OrderTable order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng #" + orderId));

        // Idempotent Check
        if ("COMPLETED".equals(order.getStatus())) {
            if (order.getDeliverySource() == request.source()) {
                return;
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn hàng đã hoàn tất với nguồn giao khác");
        }

        boolean valid = "MANUAL".equalsIgnoreCase(order.getDeliveryMode())
                && "PAID_MANUAL_PENDING".equals(order.getStatus());
        if (!valid) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Trạng thái đơn hàng không hợp lệ để xử lý giao thủ công");
        }

        List<OrderItem> items = orderItemRepository.findByOrderIdOrderByIdAscForUpdate(orderId);
        StringBuilder deliveryContent = new StringBuilder(deliveryContentBuilder.orderHeader(order));

        if (request.source() == DeliverySource.INVENTORY) {
            BigDecimal orderCostTotal = BigDecimal.ZERO;
            boolean orderHasKnownCost = false;
            for (OrderItem item : items) {
                List<Account> reserved = accountRepository.findByOrderItemIdAndStatusForUpdate(item.getId(), "RESERVED");
                if (reserved.size() != item.getQuantity()) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Sản phẩm " + item.getProduct().getName() + " chưa được chọn đủ tài khoản (" + reserved.size() + "/" + item.getQuantity() + ")");
                }
                BigDecimal itemCost = BigDecimal.ZERO;
                boolean itemHasKnownCost = false;
                BigDecimal productDefaultCost = item.getProduct() != null ? item.getProduct().getCostPrice() : null;
                for (Account acc : reserved) {
                    acc.setStatus("SOLD");
                    acc.setSoldAt(LocalDateTime.now());
                    accountRepository.save(acc);
                    BigDecimal unitCost = acc.getCostPrice() != null ? acc.getCostPrice() : productDefaultCost;
                    if (unitCost != null) {
                        itemCost = itemCost.add(unitCost);
                        itemHasKnownCost = true;
                    }
                }
                if (itemHasKnownCost) {
                    item.setCostTotal(itemCost);
                    orderItemRepository.save(item);
                    orderCostTotal = orderCostTotal.add(itemCost);
                    orderHasKnownCost = true;
                }
                deliveryContent.append(deliveryContentBuilder.buildItemBlock(item, reserved));
            }
            if (orderHasKnownCost) {
                order.setCostTotal(orderCostTotal);
            }
            order.setManualDeliveryContent(null);
        } else {
            if (request.content() == null || request.content().trim().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nội dung giao hàng tự nhập không được để trống");
            }
            if (request.content().length() > 10_000) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nội dung giao hàng quá dài (tối đa 10.000 ký tự)");
            }

            boolean hasReserved = items.stream().anyMatch(i -> !accountRepository.findByOrderItemIdAndStatus(i.getId(), "RESERVED").isEmpty());
            if (hasReserved) {
                if (!request.releaseExistingReservations()) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn hàng đang giữ tài khoản trong kho. Cần xác nhận hoàn kho trước khi chuyển sang tự nhập");
                }
                accountReservationService.releaseReservedAccounts(items);
            }
            order.setManualDeliveryContent(request.content().trim());
            deliveryContent.append(deliveryContentBuilder.buildCustomBlock(items, request.content().trim()));
        }

        order.setStatus("COMPLETED");
        order.setDeliverySource(request.source());
        order.setManuallyDeliveredBy(adminUsername);
        order.setManuallyDeliveredAt(LocalDateTime.now());
        orderRepository.save(order);

        if (request.shouldNotifyCustomer()) {
            enqueueManualDelivery(order, deliveryContent.toString());
        }
        if (adminOrderTelegramNotifier != null) {
            adminOrderTelegramNotifier.notifyOrderCompletedAfterCommit(order);
        }
    }

    // Đẩy nội dung bàn giao đơn MANUAL vào Outbox để Worker gửi Telegram cho khách.
    // Không lock outbox trước order (giữ thứ tự lock outbox -> order của các luồng khác):
    // nhánh idempotent phía trên đã return và unique uk_delivery_outbox_order là chốt chặn cuối.
    private void enqueueManualDelivery(OrderTable order, String content) {
        Long customerTelegramId = order.getCustomerTelegramId();
        if (customerTelegramId == null && order.getCustomer() != null) {
            customerTelegramId = order.getCustomer().getTelegramId();
        }

        if (customerTelegramId == null) {
            notificationService.createNotification(
                "Không thể gửi hàng qua bot",
                "Đơn hàng " + order.getOrderCode() + " đã chốt nhưng không có Telegram ID của khách. Vui lòng liên hệ khách thủ công!",
                "DELIVERY_FAILED",
                order.getOrderCode()
            );
            return;
        }

        outboxRepository.save(DeliveryOutbox.builder()
                .orderId(order.getId())
                .customerTelegramId(customerTelegramId)
                .credentialContent(content)
                .status("PENDING")
                .build());
    }

    // 5. Đánh dấu đã xử lý giao tay (Idempotent): đơn AUTO gửi lỗi/gửi một phần, hoặc đơn MANUAL đã chốt
    // mà bot gửi thất bại và Admin đã tự giao ngoài bot. Outbox rời FAILED nên hoàn tiền và gửi lại bị chặn.
    @Transactional
    public void markManuallyDelivered(Long orderId, String note, String adminUsername) {
        DeliveryOutbox outbox = outboxRepository.findByOrderIdForUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy DeliveryOutbox của đơn #" + orderId));

        OrderTable order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng #" + orderId));

        // Idempotent Check
        if ("COMPLETED".equals(order.getStatus()) && "MANUALLY_DELIVERED".equals(outbox.getStatus())) {
            return;
        }

        boolean isAuto = "AUTO".equalsIgnoreCase(order.getDeliveryMode())
                || "EXTERNAL_API".equalsIgnoreCase(order.getDeliveryMode());
        boolean autoFailed = isAuto && "DELIVERY_FAILED".equals(order.getStatus()) && "FAILED".equals(outbox.getStatus());
        boolean autoPartial = isAuto && "DELIVERY_REVIEW_REQUIRED".equals(order.getStatus())
                && "PARTIAL_SENT_REVIEW_REQUIRED".equals(outbox.getStatus());

        // Đơn MANUAL chốt COMPLETED trước khi bot gửi: bot thất bại hẳn thì hoàn tiền vẫn mở cho tới khi Admin đóng ở đây
        boolean manualFailed = isManualCompleted(order) && "FAILED".equals(outbox.getStatus());

        if (!autoFailed && !autoPartial && !manualFailed) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Chỉ có thể xử lý giao tay cho đơn AUTO gửi thất bại/gửi một phần, hoặc đơn thủ công bot gửi thất bại");
        }

        outbox.setStatus("MANUALLY_DELIVERED");
        outbox.setLockToken(null);
        outbox.setLockedUntil(null);
        outboxRepository.save(outbox);

        String trimmedNote = note != null && !note.trim().isEmpty() ? note.trim() : null;
        if (manualFailed) {
            // Giữ nguồn giao và người chốt đơn: chỉ ghi thêm ai đã giao ngoài bot, lúc nào
            String deliveredAt = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
            String outsideBotNote = "[GIAO NGOÀI BOT] " + adminUsername + " lúc " + deliveredAt
                    + (trimmedNote != null ? ": " + trimmedNote : "");
            order.setAdminNote((order.getAdminNote() == null ? "" : order.getAdminNote() + " | ") + outsideBotNote);
        } else {
            order.setStatus("COMPLETED");
            order.setDeliverySource(DeliverySource.INVENTORY);
            order.setManuallyDeliveredBy(adminUsername);
            order.setManuallyDeliveredAt(LocalDateTime.now());

            if (trimmedNote != null) {
                order.setAdminNote((order.getAdminNote() == null ? "" : order.getAdminNote() + " | ") + trimmedNote);
            }
        }
        orderRepository.save(order);
    }
}
