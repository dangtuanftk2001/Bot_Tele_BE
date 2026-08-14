package com.botshop.order.service;

import com.botshop.account.entity.Account;
import com.botshop.account.repository.AccountRepository;
import com.botshop.bot.BotShopTelegramBot;
import com.botshop.bot.BotMessageSender;
import com.botshop.order.specification.OrderSpecification;
import com.botshop.order.entity.OrderTable;
import com.botshop.order.entity.OrderItem;
import com.botshop.order.repository.OrderItemRepository;
import com.botshop.order.repository.OrderRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import com.botshop.common.dto.PageResponse;
import com.botshop.order.dto.OrderDetailDto;
import com.botshop.order.dto.OrderItemDto;
import com.botshop.order.dto.OrderListDto;
import com.botshop.customer.dto.TelegramCustomerDto;
import java.util.ArrayList;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final AccountRepository accountRepository;
    private final ProductRepository productRepository;
    private final BotShopTelegramBot bot;
    private final BotMessageSender messageSender;

    public OrderService(OrderRepository orderRepository, 
                        OrderItemRepository orderItemRepository,
                        AccountRepository accountRepository, 
                        ProductRepository productRepository,
                        @Lazy BotShopTelegramBot bot,
                        BotMessageSender messageSender) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.accountRepository = accountRepository;
        this.productRepository = productRepository;
        this.bot = bot;
        this.messageSender = messageSender;
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderListDto> getOrders(String keyword, String status, int page, int size) {
        Specification<OrderTable> spec = Specification.where(OrderSpecification.searchByKeyword(keyword))
                .and(OrderSpecification.filterByStatus(status));
                
        Pageable pageable = PageRequest.of(page, size);
        Page<OrderTable> orderPage = orderRepository.findAll(spec, pageable);
        
        Page<OrderListDto> dtoPage = orderPage.map(OrderListDto::fromEntity);
        return PageResponse.of(dtoPage);
    }

    @Transactional(readOnly = true)
    public OrderDetailDto getOrderById(Long id) {
        OrderTable order = orderRepository.findById(id).orElseThrow(() -> new RuntimeException("Order not found"));
        return convertToDetailDto(order);
    }

    private OrderDetailDto convertToDetailDto(OrderTable order) {
        List<OrderItemDto> itemDtos = new ArrayList<>();
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        for (OrderItem item : items) {
            List<Account> accounts = accountRepository.findByOrderItemId(item.getId());
            List<List<String>> deliveredData = new ArrayList<>();
            for (Account acc : accounts) {
                deliveredData.add(acc.getAccountData());
            }
            itemDtos.add(OrderItemDto.builder()
                    .id(item.getId())
                    .productId(item.getProduct().getId())
                    .productName(item.getProduct().getName())
                    .quantity(item.getQuantity())
                    .unitPrice(item.getUnitPrice())
                    .subtotal(item.getSubtotal())
                    .deliveredAccounts(deliveredData)
                    .build());
        }

        return OrderDetailDto.builder()
                .id(order.getId())
                .orderCode(order.getOrderCode())
                .customer(TelegramCustomerDto.fromEntity(order.getCustomer()))
                .totalAmount(order.getTotalAmount())
                .status(order.getStatus())
                .deliveryMode(order.getDeliveryMode())
                .paymentMethod(order.getPaymentMethod())
                .adminNote(order.getAdminNote())
                .createdAt(order.getCreatedAt())
                .items(itemDtos)
                .build();
    }

    @Transactional
    public void confirmPayment(String orderCode) {
        OrderTable order = orderRepository.findByOrderCode(orderCode).orElse(null);
        if (order == null || !"PENDING".equals(order.getStatus())) {
            return;
        }

        order.setStatus("PAID");
        orderRepository.save(order);

        // Xóa nút "Hủy đơn" trên tin nhắn QR cũ nếu có
        if (order.getTelegramMessageId() != null && order.getCustomer() != null) {
            messageSender.editMessageReplyMarkup(bot, order.getCustomer().getTelegramId(), order.getTelegramMessageId(), null);
        }

        deliverOrder(order);
    }

    private void deliverOrder(OrderTable order) {
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        
        // Trừ tồn kho thực tế của sản phẩm trong Database
        for (OrderItem item : items) {
            Product p = item.getProduct();
            if (p != null) {
                p.setStockCount(Math.max(0, p.getStockCount() - item.getQuantity()));
                productRepository.save(p);
            }
        }

        if ("AUTO".equals(order.getDeliveryMode())) {
            StringBuilder deliveryMsg = new StringBuilder();
            deliveryMsg.append("🎉 **ĐƠN HÀNG CỦA BẠN ĐÃ ĐƯỢC THANH TOÁN!**\n\n");
            deliveryMsg.append("Mã đơn: `").append(order.getOrderCode()).append("`\n");
            deliveryMsg.append("Dưới đây là thông tin tài khoản của bạn:\n\n");

            boolean hasMissingStock = false;

            for (OrderItem item : items) {
                int quantity = item.getQuantity();
                Long productId = item.getProduct().getId();

                List<Account> accounts = accountRepository.findByProductIdAndStatusOrderByIdAsc(productId, "AVAILABLE", quantity);
                
                if (accounts.size() < quantity) {
                    hasMissingStock = true;
                    deliveryMsg.append("⚠️ Sản phẩm ").append(item.getProduct().getName())
                               .append(" đang tạm thiếu tài khoản. Vui lòng liên hệ Admin để nhận đủ.\n\n");
                } else {
                    deliveryMsg.append("📦 **").append(item.getProduct().getName()).append("** (x").append(quantity).append("):\n");
                    for (int i = 0; i < quantity; i++) {
                        Account acc = accounts.get(i);
                        acc.setStatus("SOLD");
                        acc.setOrderItem(item);
                        acc.setSoldAt(LocalDateTime.now());
                        accountRepository.save(acc);
                        
                        List<String> dataList = acc.getAccountData();
                        String formatString = item.getProduct().getAccountFormat();
                        String displayType = item.getProduct().getDisplayType();
                        
                        if ("MULTI_LINE".equalsIgnoreCase(displayType) && formatString != null) {
                            String[] schema = formatString.split("\\|");
                            StringBuilder formattedAcc = new StringBuilder();
                            for (int j = 0; j < Math.max(schema.length, dataList.size()); j++) {
                                String label = j < schema.length ? schema[j] : ("Trường " + (j + 1));
                                String val = j < dataList.size() ? dataList.get(j) : "";
                                formattedAcc.append(label).append(": ").append(val).append("\n");
                            }
                            deliveryMsg.append(formattedAcc.toString()).append("\n");
                        } else {
                            // RAW
                            deliveryMsg.append("`").append(String.join("|", dataList)).append("`\n");
                        }
                    }
                    deliveryMsg.append("\n");
                }
            }

            if (!hasMissingStock) {
                order.setStatus("COMPLETED");
                orderRepository.save(order);
            }

            deliveryMsg.append("Cảm ơn bạn đã mua hàng tại BotShop!");
            messageSender.sendMessageToUser(bot, order.getCustomer().getTelegramId(), deliveryMsg.toString());

        } else {
            // MANUAL DELIVERY
            order.setStatus("COMPLETED");
            orderRepository.save(order);
            
            String msgToUser = "🎉 Đơn hàng `" + order.getOrderCode() + "` đã thanh toán thành công!\n" +
                               "Sản phẩm này cần giao thủ công. Admin sẽ liên hệ và gửi hàng cho bạn trong thời gian sớm nhất.";
            messageSender.sendMessageToUser(bot, order.getCustomer().getTelegramId(), msgToUser);
            
            // Send to Admin
            messageSender.notifyAdminNewOrder(bot, order);
        }
    }
}
