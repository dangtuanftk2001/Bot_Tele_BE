package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderCancellationService {

    public enum CancelResult {
        CANCELLED,
        ALREADY_CANCELLED,
        NOT_CANCELLABLE,
        ORDER_NOT_FOUND
    }

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final AccountRepository accountRepository;
    private final ProductRepository productRepository;

    @Transactional
    public CancelResult cancelPendingOrder(String orderCode, String newStatus) {
        OrderTable order = orderRepository.findByOrderCodeForUpdate(orderCode).orElse(null);
        if (order == null) {
            return CancelResult.ORDER_NOT_FOUND;
        }

        if (!"PENDING".equals(order.getStatus())) {
            if ("CANCELLED".equals(order.getStatus()) || "EXPIRED".equals(order.getStatus()) || "CANCELLED_UNDERPAID".equals(order.getStatus())) {
                return CancelResult.ALREADY_CANCELLED;
            }
            return CancelResult.NOT_CANCELLABLE;
        }

        releaseOnlyReservedAccounts(order);
        order.setStatus(newStatus != null ? newStatus : "CANCELLED");
        orderRepository.save(order);

        log.info("Order {} cancelled successfully with status {}", orderCode, order.getStatus());
        return CancelResult.CANCELLED;
    }

    @Transactional
    public void releaseOnlyReservedAccounts(OrderTable order) {
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        if (items == null) return;

        String deliveryMode = order.getDeliveryMode();

        for (OrderItem item : items) {
            if ("AUTO".equalsIgnoreCase(deliveryMode)) {
                List<Account> reservedAccounts = accountRepository.findByOrderItemIdAndStatusForUpdate(item.getId(), "RESERVED");
                for (Account acc : reservedAccounts) {
                    acc.setStatus("AVAILABLE");
                    acc.setOrderItem(null);
                    accountRepository.save(acc);
                }
            } else if ("MANUAL".equalsIgnoreCase(deliveryMode)) {
                Product p = item.getProduct();
                if (p != null) {
                    productRepository.releaseManualStock(p.getId(), item.getQuantity());
                }
            }
        }
    }
}
