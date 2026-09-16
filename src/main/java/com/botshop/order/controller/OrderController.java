package com.botshop.order.controller;

import com.botshop.common.dto.PageResponse;
import com.botshop.common.security.StepUpAuthService;
import com.botshop.order.dto.ConfirmOrderRequest;
import com.botshop.order.dto.OrderDetailDto;
import com.botshop.order.dto.OrderListDto;
import com.botshop.order.dto.RefundOrderRequest;
import com.botshop.order.dto.manual.*;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.DeliveryOutboxTxService;
import com.botshop.order.service.OrderService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/orders")
@PreAuthorize("hasAnyAuthority('ADMIN', 'STAFF')")
public class OrderController {

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final DeliveryOutboxTxService outboxTxService;
    private final StepUpAuthService stepUpAuthService;

    public OrderController(OrderRepository orderRepository, OrderService orderService, DeliveryOutboxTxService outboxTxService,
                           StepUpAuthService stepUpAuthService) {
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.outboxTxService = outboxTxService;
        this.stepUpAuthService = stepUpAuthService;
    }

    private static boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> "ADMIN".equals(a.getAuthority()));
    }

    @GetMapping
    public ResponseEntity<PageResponse<OrderListDto>> getOrders(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(orderService.getOrders(keyword, status, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrderDetailDto> getOrderById(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(orderService.getOrderById(id, isAdmin(authentication)));
    }

    // Xác nhận đã nhận tiền mà không có giao dịch webhook = giao hàng không thu tiền nếu nhập sai:
    // chỉ ADMIN + nhập lại mật khẩu + lý do (lưu audit)
    @PreAuthorize("hasAuthority('ADMIN')")
    @PutMapping("/{orderCode}/confirm")
    public ResponseEntity<Map<String, String>> confirmOrder(@PathVariable String orderCode,
                                                            @Valid @RequestBody ConfirmOrderRequest request,
                                                            Authentication authentication) {
        String adminUsername = authentication.getName();
        stepUpAuthService.verifyAdmin(adminUsername, request.getAdminPassword(), "CONFIRM_ORDER_PAYMENT");
        OrderService.ConfirmPaymentResult result = orderService.confirmPaymentManually(orderCode, request.getReason(),
                request.getBankTransactionRef(), adminUsername);
        return ResponseEntity.ok(Map.of(
                "message", "Đã xác nhận thanh toán đơn " + orderCode,
                "result", result.name()));
    }

    @PostMapping("/{id}/retry-delivery")
    public ResponseEntity<Map<String, String>> retryDelivery(@PathVariable Long id) {
        outboxTxService.retryDelivery(id);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã lên lịch gửi lại đơn hàng #" + id));
    }

    // 1. Xem danh sách tài khoản khả dụng trong kho của 1 OrderItem (phân trang + che mờ pass)
    @GetMapping("/{orderId}/items/{orderItemId}/available-accounts")
    public ResponseEntity<AvailableAccountPageDto> getAvailableAccounts(
            @PathVariable Long orderId,
            @PathVariable Long orderItemId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(outboxTxService.getAvailableAccountsForItem(orderId, orderItemId, page, size));
    }

    // 2. Giữ chỗ tài khoản từ kho cho 1 OrderItem (AVAILABLE -> RESERVED)
    @PostMapping("/{orderId}/items/{orderItemId}/reservations")
    public ResponseEntity<ReservedAccountDto> reserveAccount(
            @PathVariable Long orderId,
            @PathVariable Long orderItemId,
            @Valid @RequestBody ReserveAccountRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(outboxTxService.reserveAccountForItem(orderId, orderItemId, request.accountId(), isAdmin(authentication)));
    }

    // 3. Bỏ chọn tài khoản (RESERVED -> AVAILABLE)
    @DeleteMapping("/{orderId}/items/{orderItemId}/reservations/{accountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> releaseReservedAccount(
            @PathVariable Long orderId,
            @PathVariable Long orderItemId,
            @PathVariable Long accountId) {
        outboxTxService.releaseReservedAccount(orderId, orderItemId, accountId);
        return ResponseEntity.noContent().build();
    }

    // 4. Hoàn tất đơn MANUAL (INVENTORY -> SOLD hoặc CUSTOM)
    @PostMapping("/{orderId}/manual-delivery/complete")
    public ResponseEntity<Map<String, String>> completeManualDelivery(
            @PathVariable Long orderId,
            @Valid @RequestBody CompleteManualDeliveryRequest request,
            Authentication authentication) {
        String adminUsername = (authentication != null) ? authentication.getName() : "ADMIN";
        outboxTxService.completeManualDelivery(orderId, request, adminUsername);
        return ResponseEntity.ok(Collections.singletonMap("message", "Hoàn tất giao hàng thành công"));
    }

    // 5. Đánh dấu đã xử lý giao tay cho đơn AUTO bị lỗi (Idempotent)
    @PostMapping("/{id}/mark-manually-delivered")
    public ResponseEntity<Map<String, String>> markManuallyDelivered(
            @PathVariable Long id,
            @RequestBody(required = false) MarkManuallyDeliveredRequest request,
            Authentication authentication) {
        String note = (request != null && request.note() != null) ? request.note() : null;
        String adminUsername = (authentication != null) ? authentication.getName() : "ADMIN";
        outboxTxService.markManuallyDelivered(id, note, adminUsername);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã đánh dấu giao thủ công cho đơn hàng #" + id));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping("/{id}/refund")
    public ResponseEntity<Map<String, Object>> refundOrder(@PathVariable Long id,
                                                           @Valid @RequestBody RefundOrderRequest request,
                                                           Authentication authentication) {
        String adminUsername = authentication.getName();
        stepUpAuthService.verifyAdmin(adminUsername, request.getAdminPassword(), "REFUND_ORDER");
        OrderTable order = orderService.refundPaidOrder(id, request.getReason(), adminUsername,
                request.isAcceptPotentialCredentialLoss());
        return ResponseEntity.ok(Map.of(
                "message", "Đã hoàn tiền " + String.format("%,d", order.getTotalAmount().longValue()) + "đ vào ví của khách hàng thành công.",
                "orderCode", order.getOrderCode(),
                "status", order.getStatus()
        ));
    }
}
