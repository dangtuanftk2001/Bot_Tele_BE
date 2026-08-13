package com.botshop.order.controller;

import com.botshop.order.repository.OrderRepository;
import com.botshop.order.service.OrderService;
import com.botshop.order.entity.OrderTable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.annotation.*;
import com.botshop.common.dto.PageResponse;
import com.botshop.order.dto.OrderDetailDto;
import com.botshop.order.dto.OrderListDto;

@RestController
@RequestMapping("/api/v1/admin/orders")
public class OrderController {

    private final OrderRepository orderRepository;
    private final OrderService orderService;

    public OrderController(OrderRepository orderRepository, OrderService orderService) {
        this.orderRepository = orderRepository;
        this.orderService = orderService;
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
    public ResponseEntity<java.util.Map<String, String>> confirmOrder(@PathVariable String orderCode) {
        orderService.confirmPayment(orderCode);
        return ResponseEntity.ok(java.util.Collections.singletonMap("message", "Order confirmed and delivered (if auto)"));
    }
}
