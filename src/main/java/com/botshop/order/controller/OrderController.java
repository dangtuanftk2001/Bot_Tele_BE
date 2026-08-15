package com.botshop.order.controller;

import com.botshop.common.dto.PageResponse;
import com.botshop.order.dto.OrderDetailDto;
import com.botshop.order.dto.OrderListDto;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.DeliveryOutboxTxService;
import com.botshop.order.service.OrderService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/orders")
@PreAuthorize("hasAuthority('ADMIN') or hasRole('ADMIN')")
public class OrderController {

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final DeliveryOutboxTxService outboxTxService;

    public OrderController(OrderRepository orderRepository, OrderService orderService, DeliveryOutboxTxService outboxTxService) {
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.outboxTxService = outboxTxService;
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
    public ResponseEntity<OrderDetailDto> getOrderById(@PathVariable Long id) {
        return ResponseEntity.ok(orderService.getOrderById(id));
    }

    @PutMapping("/{orderCode}/confirm")
    public ResponseEntity<Map<String, String>> confirmOrder(@PathVariable String orderCode) {
        orderService.confirmPayment(orderCode);
        return ResponseEntity.ok(Collections.singletonMap("message", "Order confirmed and delivered (if auto)"));
    }

    @PostMapping("/{id}/retry-delivery")
    public ResponseEntity<Map<String, String>> retryDelivery(@PathVariable Long id) {
        outboxTxService.retryDelivery(id);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã lên lịch gửi lại đơn hàng #" + id));
    }

    @PostMapping("/{id}/mark-manually-delivered")
    public ResponseEntity<Map<String, String>> markManuallyDelivered(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        String note = (body != null) ? body.getOrDefault("note", "Đã giao thủ công bởi Admin") : "Đã giao thủ công bởi Admin";
        outboxTxService.markManuallyDelivered(id, note);
        return ResponseEntity.ok(Collections.singletonMap("message", "Đã đánh dấu giao thủ công cho đơn hàng #" + id));
    }

    @PostMapping("/{id}/refund")
    public ResponseEntity<Map<String, Object>> refundOrder(@PathVariable Long id,
                                                           @RequestBody(required = false) Map<String, String> body,
                                                           org.springframework.security.core.Authentication authentication) {
        String reason = (body != null) ? body.get("reason") : null;
        String adminUsername = (authentication != null) ? authentication.getName() : "ADMIN";
        OrderTable order = orderService.refundPaidOrder(id, reason, adminUsername);
        return ResponseEntity.ok(Map.of(
                "message", "Đã hoàn tiền " + String.format("%,d", order.getTotalAmount().longValue()) + "đ vào ví của khách hàng thành công.",
                "orderCode", order.getOrderCode(),
                "status", order.getStatus()
        ));
    }
}
