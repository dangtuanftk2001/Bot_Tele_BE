package com.botshop.common;

import com.botshop.customer.TelegramCustomerRepository;
import com.botshop.order.OrderRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@Service
public class DashboardService {

    private final OrderRepository orderRepository;
    private final TelegramCustomerRepository customerRepository;

    public DashboardService(OrderRepository orderRepository, TelegramCustomerRepository customerRepository) {
        this.orderRepository = orderRepository;
        this.customerRepository = customerRepository;
    }

    public Map<String, Object> getDashboardStats() {
        Map<String, Object> stats = new HashMap<>();
        
        stats.put("totalRevenue", orderRepository.sumTotalRevenue());
        stats.put("totalOrders", orderRepository.count());
        stats.put("pendingOrders", orderRepository.countByStatus("PENDING"));
        stats.put("completedOrders", orderRepository.countByStatus("COMPLETED"));
        stats.put("totalCustomers", customerRepository.count());
        
        LocalDateTime startOfDay = LocalDate.now().atStartOfDay();
        stats.put("revenueToday", orderRepository.sumRevenueAfter(startOfDay));
        stats.put("ordersToday", orderRepository.countByCreatedAtAfter(startOfDay));
        
        return stats;
    }
}
