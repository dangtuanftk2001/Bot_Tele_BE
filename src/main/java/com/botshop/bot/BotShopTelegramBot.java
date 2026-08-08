package com.botshop.bot;

import org.springframework.stereotype.Component;
import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import com.botshop.category.CategoryRepository;
import com.botshop.product.ProductRepository;
import com.botshop.category.Category;
import com.botshop.product.Product;
import com.botshop.customer.TelegramCustomer;
import com.botshop.customer.TelegramCustomerRepository;
import com.botshop.order.OrderTable;
import com.botshop.order.OrderRepository;
import com.botshop.order.OrderItem;
import com.botshop.order.OrderItemRepository;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;

import java.util.List;
import java.util.ArrayList;
import java.math.BigDecimal;
import java.util.UUID;
@Component
public class BotShopTelegramBot extends TelegramLongPollingBot {

    private final BotConfig botConfig;
    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final BotSessionService sessionService;
    private final TelegramCustomerRepository customerRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final com.botshop.order.OrderService orderService;
    private final com.botshop.wallet.WalletService walletService;
    private final com.botshop.payment.PaymentConfigRepository paymentConfigRepository;
    private final org.springframework.context.ApplicationContext applicationContext;

    public BotShopTelegramBot(BotConfig botConfig, CategoryRepository categoryRepository, 
                              ProductRepository productRepository, BotSessionService sessionService,
                              TelegramCustomerRepository customerRepository, OrderRepository orderRepository,
                              OrderItemRepository orderItemRepository, 
                              @org.springframework.context.annotation.Lazy com.botshop.order.OrderService orderService,
                              com.botshop.wallet.WalletService walletService,
                              com.botshop.payment.PaymentConfigRepository paymentConfigRepository,
                              org.springframework.context.ApplicationContext applicationContext) {
        // Khởi tạo bot với token
        super(botConfig.getToken());
        this.botConfig = botConfig;
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.sessionService = sessionService;
        this.customerRepository = customerRepository;
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.orderService = orderService;
        this.walletService = walletService;
        this.paymentConfigRepository = paymentConfigRepository;
        this.applicationContext = applicationContext;
    }

    @Override
    public String getBotUsername() {
        return botConfig.getUsername();
    }

    @Override
    public void onUpdateReceived(Update update) {
        // Xử lý Text Message
        if (update.hasMessage() && update.getMessage().hasText()) {
            handleTextMessage(update);
        }
        // Xử lý nút bấm (Callback Query)
        else if (update.hasCallbackQuery()) {
            handleCallbackQuery(update);
        }
    }

    private void handleTextMessage(Update update) {
        String messageText = update.getMessage().getText();
        long chatId = update.getMessage().getChatId();
        String firstName = update.getMessage().getChat().getFirstName();

        UserSession session = sessionService.getSession(chatId);
        if (session.getState() == SessionState.AWAITING_QUANTITY) {
            handleQuantityInput(chatId, messageText, session, update);
            return;
        } else if (session.getState() == SessionState.AWAITING_DEPOSIT_AMOUNT) {
            handleDepositInput(chatId, messageText, session, update);
            return;
        }

        if (messageText.equals("/start")) {
            sessionService.clearSession(chatId);
            sendWelcomeWithKeyboard(chatId, firstName);
        } else if (messageText.equals("/menu") || messageText.equals("🛒 Xem sản phẩm")) {
            sessionService.clearSession(chatId);
            sendMenu(chatId);
        } else if (messageText.equals("/wallet") || messageText.equals("💳 Ví của tôi")) {
            sessionService.clearSession(chatId);
            sendWalletInfo(chatId);
        } else if (messageText.equals("ℹ️ Hướng dẫn") || messageText.equals("/help")) {
            sendHelp(chatId);
        } else if (messageText.equals("📞 Liên hệ Admin")) {
            String contactTele = botConfig.getContactTelegram() != null ? botConfig.getContactTelegram() : "@admin_username";
            String contactPhone = botConfig.getContactPhone() != null ? botConfig.getContactPhone() : "Chưa cập nhật";
            sendMessageToUser(chatId, "📞 Để được hỗ trợ, vui lòng liên hệ:\n\n• Telegram: " + contactTele + "\n• Zalo/SĐT: " + contactPhone);
        } else if (messageText.startsWith("/broadcast ")) {
            if (botConfig.getAdminChatId() != null && botConfig.getAdminChatId().equals(chatId)) {
                String text = messageText.substring("/broadcast ".length());
                BroadcastService broadcastService = applicationContext.getBean(BroadcastService.class);
                broadcastService.sendBroadcast(text, null);
                sendMessageToUser(chatId, "✅ Đã bắt đầu phát sóng thông báo tới toàn bộ khách hàng!");
            } else {
                sendMessageToUser(chatId, "❌ Bạn không có quyền sử dụng lệnh này.");
            }
        } else {
            sendMessageToUser(chatId, "Không hiểu lệnh. Vui lòng nhấn vào một trong các nút bên dưới ⇓");
        }
    }

    // Gửi tin chào mừng kèm bàn phím cố định
    private void sendWelcomeWithKeyboard(long chatId, String firstName) {
        String welcomeText = "🛒 *Xin chào " + firstName + "! Chào mừng đến với BotShop!*\n\n" +
                "Cửa hàng số tự động — mua hàng nhanh, nhận hàng ngay.\n\n" +
                "Hãy chọn một chức năng bên dưới ↓";

        SendMessage message = new SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(welcomeText);
        message.setParseMode("Markdown");
        message.setReplyMarkup(buildMainKeyboard());

        try {
            execute(message);
        } catch (TelegramApiException e) {
            System.err.println("Lỗi gửi tin nhắn chào: " + e.getMessage());
        }
    }

    // Xây dựng bàn phím cố định dưới màn hình
    private ReplyKeyboardMarkup buildMainKeyboard() {
        ReplyKeyboardMarkup keyboard = new ReplyKeyboardMarkup();
        keyboard.setResizeKeyboard(true);  // Thu gọn bàn phím vừa khích
        keyboard.setOneTimeKeyboard(false); // Không ẩn sau khi nhấn
        keyboard.setSelective(false);

        List<KeyboardRow> rows = new ArrayList<>();

        // Hàng 1: 2 nút chính
        KeyboardRow row1 = new KeyboardRow();
        row1.add(new KeyboardButton("🛒 Xem sản phẩm"));
        row1.add(new KeyboardButton("💳 Ví của tôi"));

        // Hàng 2: 2 nút phụ
        KeyboardRow row2 = new KeyboardRow();
        row2.add(new KeyboardButton("ℹ️ Hướng dẫn"));
        row2.add(new KeyboardButton("📞 Liên hệ Admin"));

        rows.add(row1);
        rows.add(row2);
        keyboard.setKeyboard(rows);

        return keyboard;
    }

    // Lệnh help
    private void sendHelp(long chatId) {
        String helpText = "ℹ️ *Hướng dẫn sử dụng BotShop*\n\n" +
                "🛒 *Xem sản phẩm* — Xem danh mục và mua hàng\n" +
                "💳 *Ví của tôi* — Xem số dư và nạp tiền\n" +
                "📞 *Liên hệ Admin* — Hỗ trợ khi cần\n\n" +
                "*Các lệnh:*\n" +
                "`/start` — Khởi động Bot\n" +
                "`/menu` — Xem sản phẩm\n" +
                "`/wallet` — Xem ví\n" +
                "`/help` — Xem hướng dẫn";
        sendMessageToUser(chatId, helpText);
    }

    private void handleQuantityInput(long chatId, String messageText, UserSession session, Update update) {
        try {
            int quantity = Integer.parseInt(messageText.trim());
            if (quantity <= 0) {
                sendMessageToUser(chatId, "Vui lòng nhập số lượng lớn hơn 0.");
                return;
            }

            Product product = productRepository.findById(session.getProductId()).orElse(null);
            if (product == null) {
                sendMessageToUser(chatId, "Sản phẩm không tồn tại.");
                sessionService.clearSession(chatId);
                return;
            }

            if (quantity > product.getStockCount()) {
                sendMessageToUser(chatId, "Xin lỗi, sản phẩm này chỉ còn " + product.getStockCount() + " sản phẩm. Vui lòng nhập số lượng ít hơn.");
                return;
            }

            // Valid quantity, show payment methods
            BigDecimal totalAmount = product.getPrice().multiply(BigDecimal.valueOf(quantity));
            session.setQuantity(quantity);
            session.setState(SessionState.IDLE); // Technically awaiting payment method via button
            sessionService.updateSession(chatId, session);

            String text = "🧾 **XÁC NHẬN ĐƠN HÀNG**\n\n" +
                    "Sản phẩm: " + product.getName() + "\n" +
                    "Số lượng: " + quantity + "\n" +
                    "Tổng tiền: **" + totalAmount + "đ**\n\n" +
                    "Số dư ví hiện tại: **" + walletService.getBalance(chatId) + "đ**\n\n" +
                    "Vui lòng chọn hình thức thanh toán bên dưới:";

            InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
            List<List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton>> rowsInline = new java.util.ArrayList<>();
            
            // Nút Bank
            List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton> row1 = new java.util.ArrayList<>();
            org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton bankButton = new org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton();
            bankButton.setText("🏦 Chuyển khoản Ngân hàng");
            bankButton.setCallbackData("PAY_BANK");
            row1.add(bankButton);
            
            // Nút Wallet
            List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton> row2 = new java.util.ArrayList<>();
            org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton walletButton = new org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton();
            walletButton.setText("💳 Thanh toán qua Ví Bot");
            walletButton.setCallbackData("PAY_WALLET");
            row2.add(walletButton);
            
            // Nút Hủy
            List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton> row3 = new java.util.ArrayList<>();
            org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton cancelButton = new org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton();
            cancelButton.setText("❌ Hủy đơn");
            cancelButton.setCallbackData("PAY_CANCEL");
            row3.add(cancelButton);

            rowsInline.add(row1);
            rowsInline.add(row2);
            rowsInline.add(row3);
            markupInline.setKeyboard(rowsInline);

            SendMessage message = new SendMessage();
            message.setChatId(String.valueOf(chatId));
            message.setText(text);
            message.setParseMode("Markdown");
            message.setReplyMarkup(markupInline);
            execute(message);

        } catch (NumberFormatException e) {
            sendMessageToUser(chatId, "Vui lòng chỉ nhập số (VD: 2).");
        } catch (TelegramApiException e) {
            System.err.println("Lỗi gửi tin nhắn: " + e.getMessage());
        }
    }

    private void handleDepositInput(long chatId, String messageText, UserSession session, Update update) {
        try {
            BigDecimal amount = new BigDecimal(messageText.trim());
            if (amount.compareTo(BigDecimal.valueOf(10000)) < 0) {
                sendMessageToUser(chatId, "Số tiền nạp tối thiểu là 10,000đ.");
                return;
            }
            
            sessionService.clearSession(chatId);
            
            String depositCode = "NAP_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            
            TelegramCustomer customer = customerRepository.findByTelegramId(chatId).orElseGet(() -> {
                TelegramCustomer newCustomer = new TelegramCustomer();
                newCustomer.setTelegramId(chatId);
                newCustomer.setFirstName(update.getMessage().getFrom().getFirstName());
                newCustomer.setLastName(update.getMessage().getFrom().getLastName());
                newCustomer.setUsername(update.getMessage().getFrom().getUserName());
                return customerRepository.save(newCustomer);
            });
            walletService.createDepositRequest(chatId, amount, depositCode);
            
            com.botshop.payment.PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
            String bankName = config != null ? config.getBankName() : "Chưa cấu hình";
            String accNum = config != null ? config.getAccountNumber() : "Chưa cấu hình";
            String accName = config != null ? config.getAccountHolder() : "Chưa cấu hình";
            
            String bankInfo = "💳 **YÊU CẦU NẠP TIỀN VÀO VÍ**\n\n" +
                    "Số tiền cần nạp: **" + amount + "đ**\n" +
                    "Mã nạp tiền: `" + depositCode + "`\n\n" +
                    "🏦 **THÔNG TIN CHUYỂN KHOẢN:**\n" +
                    "- Ngân hàng: " + bankName + "\n" +
                    "- Số TK: " + accNum + "\n" +
                    "- Chủ TK: " + accName + "\n" +
                    "- Nội dung CK: `" + depositCode + "`\n\n" +
                    "⚠️ **LƯU Ý:** Bạn BẮT BUỘC phải ghi đúng nội dung chuyển khoản là `" + depositCode + "` để hệ thống tự động cộng tiền vào ví trong 1-3 phút.";
            
            // Xóa tin nhắn "Vui lòng nhập số tiền..." cho gọn
            try {
                execute(new org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage(String.valueOf(chatId), update.getMessage().getMessageId() - 1));
            } catch (Exception ignored) {}
            
            sendVietQR(chatId, bankName, accNum, accName, amount, depositCode, bankInfo);

        } catch (NumberFormatException e) {
            sendMessageToUser(chatId, "Vui lòng chỉ nhập số hợp lệ (VD: 50000).");
        }
    }

    private void sendWalletInfo(long chatId) {
        BigDecimal balance = walletService.getBalance(chatId);
        
        String text = "💳 **VÍ CỦA BẠN**\n\n" +
                      "Số dư hiện tại: **" + balance + "đ**\n\n" +
                      "Bạn có thể nạp thêm tiền vào ví để mua hàng nhanh chóng hơn.";
                      
        InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
        List<List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton>> rowsInline = new java.util.ArrayList<>();
        List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton> row1 = new java.util.ArrayList<>();
        org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton depositButton = new org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton();
        depositButton.setText("💵 Nạp tiền vào ví");
        depositButton.setCallbackData("WALLET_DEPOSIT");
        row1.add(depositButton);
        rowsInline.add(row1);
        markupInline.setKeyboard(rowsInline);
        
        SendMessage message = new SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(text);
        message.setParseMode("Markdown");
        message.setReplyMarkup(markupInline);
        
        try {
            execute(message);
        } catch (TelegramApiException e) {
            System.err.println("Lỗi gửi thông tin ví: " + e.getMessage());
        }
    }

    private void sendMenu(long chatId) {
        List<Category> categories = categoryRepository.findByIsActiveTrueOrderBySortOrderAsc();
        if (categories.isEmpty()) {
            sendMessageToUser(chatId, "Hiện tại cửa hàng chưa có danh mục nào.");
            return;
        }

        InlineKeyboardMarkup markup = MenuBuilder.buildCategoryMenu(categories);
        SendMessage message = new SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText("Vui lòng chọn danh mục bạn quan tâm 👇");
        message.setReplyMarkup(markup);

        try {
            execute(message);
        } catch (TelegramApiException e) {
            System.err.println("Lỗi gửi menu: " + e.getMessage());
        }
    }

    private void handleCallbackQuery(Update update) {
        String callData = update.getCallbackQuery().getData();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        long chatId = update.getCallbackQuery().getMessage().getChatId();

        if (callData.equals("MENU")) {
            List<Category> categories = categoryRepository.findByIsActiveTrueOrderBySortOrderAsc();
            InlineKeyboardMarkup markup = MenuBuilder.buildCategoryMenu(categories);
            editMessage(chatId, messageId, "Vui lòng chọn danh mục bạn quan tâm 👇", markup);
        } else if (callData.startsWith("C_")) {
            Long categoryId = Long.parseLong(callData.substring(2));
            List<Product> products = productRepository.findByCategoryIdAndIsActiveTrue(categoryId);
            if (products.isEmpty()) {
                editMessage(chatId, messageId, "Danh mục này hiện chưa có sản phẩm nào.", MenuBuilder.buildProductMenu(products, categoryId));
            } else {
                InlineKeyboardMarkup markup = MenuBuilder.buildProductMenu(products, categoryId);
                editMessage(chatId, messageId, "Dưới đây là các sản phẩm thuộc danh mục này:", markup);
            }
        } else if (callData.startsWith("P_")) {
            Long productId = Long.parseLong(callData.substring(2));
            Product product = productRepository.findById(productId).orElse(null);
            if (product != null) {
                String text = "📦 **" + product.getName() + "**\n\n" +
                              "💰 Giá: " + product.getPrice() + "đ\n" +
                              "📦 Còn lại: " + product.getStockCount() + "\n\n" +
                              "Chi tiết: " + (product.getDescription() != null ? product.getDescription() : "Không có mô tả.");
                
                InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
                List<List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton>> rowsInline = new java.util.ArrayList<>();
                
                // Nút Mua ngay
                List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton> buyRow = new java.util.ArrayList<>();
                org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton buyButton = new org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton();
                buyButton.setText("🛒 Mua Ngay");
                buyButton.setCallbackData("BUY_" + product.getId());
                buyRow.add(buyButton);
                rowsInline.add(buyRow);

                // Nút Quay lại
                List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton> backRow = new java.util.ArrayList<>();
                org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton backButton = new org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton();
                backButton.setText("⬅️ Quay lại danh sách");
                backButton.setCallbackData("C_" + product.getCategory().getId());
                backRow.add(backButton);
                rowsInline.add(backRow);
                markupInline.setKeyboard(rowsInline);

                editMessage(chatId, messageId, text, markupInline);
            }
        } else if (callData.startsWith("BUY_")) {
            Long productId = Long.parseLong(callData.substring(4));
            UserSession session = sessionService.getSession(chatId);
            session.setState(SessionState.AWAITING_QUANTITY);
            session.setProductId(productId);
            sessionService.updateSession(chatId, session);
            
            sendMessageToUser(chatId, "Vui lòng nhắn tin cho Bot số lượng bạn muốn mua (Ví dụ: 1):");
        } else if (callData.equals("PAY_BANK")) {
            processBankPayment(update);
        } else if (callData.equals("PAY_WALLET")) {
            processWalletPayment(update);
        } else if (callData.equals("PAY_CANCEL")) {
            sessionService.clearSession(chatId);
            sendMessageToUser(chatId, "Đã hủy đơn hàng.");
        } else if (callData.equals("WALLET_DEPOSIT")) {
            UserSession session = sessionService.getSession(chatId);
            session.setState(SessionState.AWAITING_DEPOSIT_AMOUNT);
            sessionService.updateSession(chatId, session);
            sendMessageToUser(chatId, "Vui lòng nhập số tiền bạn muốn nạp (Ví dụ: 50000):");
        } else if (callData.startsWith("CONFIRM_ORD_")) {
            String orderCode = callData.substring("CONFIRM_ORD_".length());
            orderService.confirmPayment(orderCode);
            editMessage(chatId, messageId, "✅ Đã xác nhận thanh toán đơn " + orderCode + " và giao hàng.", null);
        }
    }

    private void processBankPayment(Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        
        UserSession session = sessionService.getSession(chatId);
        if (session.getProductId() == null || session.getQuantity() == null) {
            sendMessageToUser(chatId, "Phiên giao dịch đã hết hạn, vui lòng đặt lại đơn hàng.");
            return;
        }

        Product product = productRepository.findById(session.getProductId()).orElse(null);
        if (product == null || product.getStockCount() < session.getQuantity()) {
            sendMessageToUser(chatId, "Xin lỗi, sản phẩm đã hết hàng hoặc không đủ số lượng.");
            return;
        }

        // Lấy hoặc tạo Customer
        TelegramCustomer customer = customerRepository.findByTelegramId(chatId).orElseGet(() -> {
            TelegramCustomer newCustomer = new TelegramCustomer();
            newCustomer.setTelegramId(chatId);
            newCustomer.setFirstName(update.getCallbackQuery().getFrom().getFirstName());
            newCustomer.setLastName(update.getCallbackQuery().getFrom().getLastName());
            newCustomer.setUsername(update.getCallbackQuery().getFrom().getUserName());
            return customerRepository.save(newCustomer);
        });

        // Trừ tồn kho tạm (Trong thực tế nên dùng transaction, lock db)
        product.setStockCount(product.getStockCount() - session.getQuantity());
        productRepository.save(product);

        // Tạo Đơn hàng
        OrderTable order = new OrderTable();
        String orderCode = "ORD_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        order.setOrderCode(orderCode);
        order.setCustomer(customer);
        order.setTotalAmount(product.getPrice().multiply(BigDecimal.valueOf(session.getQuantity())));
        order.setStatus("PENDING");
        order.setDeliveryMode(product.getDeliveryMode());
        order.setPaymentMethod("BANK_TRANSFER");
        orderRepository.save(order);

        // Tạo OrderItem
        OrderItem orderItem = new OrderItem();
        orderItem.setOrder(order);
        orderItem.setProduct(product);
        orderItem.setQuantity(session.getQuantity());
        orderItem.setUnitPrice(product.getPrice());
        orderItem.setSubtotal(order.getTotalAmount());
        orderItemRepository.save(orderItem);

        // Cập nhật thống kê khách hàng
        customer.setTotalOrders(customer.getTotalOrders() + 1);
        customerRepository.save(customer);

        sessionService.clearSession(chatId);

        com.botshop.payment.PaymentConfig config = paymentConfigRepository.findByIsDefaultTrue().orElse(null);
        String bankName = config != null ? config.getBankName() : "Chưa cấu hình";
        String accNum = config != null ? config.getAccountNumber() : "Chưa cấu hình";
        String accName = config != null ? config.getAccountHolder() : "Chưa cấu hình";

        String bankInfo = "🎉 **ĐẶT HÀNG THÀNH CÔNG!**\n\n" +
                "Mã đơn hàng: `" + orderCode + "`\n" +
                "Tổng số tiền cần thanh toán: **" + order.getTotalAmount() + "đ**\n\n" +
                "🏦 **THÔNG TIN CHUYỂN KHOẢN:**\n" +
                "- Ngân hàng: " + bankName + "\n" +
                "- Số TK: " + accNum + "\n" +
                "- Chủ TK: " + accName + "\n" +
                "- Nội dung CK: `" + orderCode + "`\n\n" +
                "_(Sau khi chuyển khoản thành công, hệ thống sẽ tự động xác nhận đơn hàng sau 1-3 phút)_";

        // Thay vì editMessage cũ, ta edit chữ thành "Đang tạo QR..." rồi gửi QR mới
        editMessage(chatId, messageId, "🔄 Đang tạo mã QR thanh toán...", null);
        
        sendVietQR(chatId, bankName, accNum, accName, order.getTotalAmount(), orderCode, bankInfo);
        
        // Notify admin
        notifyAdminNewOrder(order);
    }

    private void processWalletPayment(Update update) {
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        long messageId = update.getCallbackQuery().getMessage().getMessageId();
        
        UserSession session = sessionService.getSession(chatId);
        if (session.getProductId() == null || session.getQuantity() == null) {
            sendMessageToUser(chatId, "Phiên giao dịch đã hết hạn, vui lòng đặt lại đơn hàng.");
            return;
        }

        Product product = productRepository.findById(session.getProductId()).orElse(null);
        if (product == null || product.getStockCount() < session.getQuantity()) {
            sendMessageToUser(chatId, "Xin lỗi, sản phẩm đã hết hàng hoặc không đủ số lượng.");
            return;
        }

        BigDecimal totalAmount = product.getPrice().multiply(BigDecimal.valueOf(session.getQuantity()));
        BigDecimal currentBalance = walletService.getBalance(chatId);
        
        // Kiểm tra số dư trước để báo lỗi sớm, thân thiện hơn cho UX
        if (currentBalance.compareTo(totalAmount) < 0) {
            sendMessageToUser(chatId, "❌ Số dư ví của bạn (" + currentBalance + "đ) không đủ để thanh toán đơn hàng (" + totalAmount + "đ).\nVui lòng nạp thêm tiền hoặc chọn thanh toán Ngân hàng.");
            return;
        }

        // Lấy hoặc tạo Customer
        TelegramCustomer customer = customerRepository.findByTelegramId(chatId).orElseGet(() -> {
            TelegramCustomer newCustomer = new TelegramCustomer();
            newCustomer.setTelegramId(chatId);
            newCustomer.setFirstName(update.getCallbackQuery().getFrom().getFirstName());
            newCustomer.setLastName(update.getCallbackQuery().getFrom().getLastName());
            newCustomer.setUsername(update.getCallbackQuery().getFrom().getUserName());
            return customerRepository.save(newCustomer);
        });

        // Trừ tồn kho
        product.setStockCount(product.getStockCount() - session.getQuantity());
        productRepository.save(product);

        // Tạo Đơn hàng trạng thái PENDING
        OrderTable order = new OrderTable();
        String orderCode = "ORD_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        order.setOrderCode(orderCode);
        order.setCustomer(customer);
        order.setTotalAmount(totalAmount);
        order.setStatus("PENDING");
        order.setDeliveryMode(product.getDeliveryMode());
        order.setPaymentMethod("WALLET");
        orderRepository.save(order);

        // Tạo OrderItem
        OrderItem orderItem = new OrderItem();
        orderItem.setOrder(order);
        orderItem.setProduct(product);
        orderItem.setQuantity(session.getQuantity());
        orderItem.setUnitPrice(product.getPrice());
        orderItem.setSubtotal(totalAmount);
        orderItemRepository.save(orderItem);

        // Cập nhật thống kê khách hàng
        customer.setTotalOrders(customer.getTotalOrders() + 1);
        customerRepository.save(customer);

        sessionService.clearSession(chatId);
        
        // Trừ tiền Ví + kích hoạt deliver nội bộ trong WalletService.purchase()
        // WalletService.purchase() sẽ tự gọi orderService.confirmPayment() ⇒ auto delivery
        boolean success = walletService.purchase(chatId, totalAmount, order);
        
        if (success) {
            editMessage(chatId, messageId, "✅ Đã thanh toán " + totalAmount + "đ từ Ví cho đơn hàng `" + orderCode + "` thành công!\nHệ thống đang xử lý gửi hàng cho bạn...", null);
        } else {
            // Rollback stock nếu ví không trừ được (hy hữu xảy ra nếu race condition)
            product.setStockCount(product.getStockCount() + session.getQuantity());
            productRepository.save(product);
            editMessage(chatId, messageId, "❌ Lỗi thanh toán ví. Vui lòng liên hệ Admin.", null);
        }
    }

    private void editMessage(long chatId, long messageId, String text, InlineKeyboardMarkup markup) {
        EditMessageText message = new EditMessageText();
        message.setChatId(String.valueOf(chatId));
        message.setMessageId((int) messageId);
        message.setText(text);
        message.setParseMode("Markdown");
        if (markup != null) {
            message.setReplyMarkup(markup);
        }

        try {
            execute(message);
        } catch (TelegramApiException e) {
            System.err.println("Lỗi sửa tin nhắn: " + e.getMessage());
        }
    }

    public void sendMessageToUser(long chatId, String textToSend) {
        SendMessage message = new SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(textToSend);
        message.setParseMode("Markdown");

        try {
            execute(message);
        } catch (TelegramApiException e) {
            // Fallback: thử gửi lại không có Markdown nếu parse fail
            try {
                SendMessage fallback = new SendMessage();
                fallback.setChatId(String.valueOf(chatId));
                fallback.setText(textToSend.replaceAll("[*`_]", ""));
                execute(fallback);
            } catch (TelegramApiException ex) {
                System.err.println("Lỗi khi gửi tin nhắn Telegram: " + ex.getMessage());
            }
        }
    }

    public void notifyAdminNewOrder(OrderTable order) {
        Long adminId = botConfig.getAdminChatId();
        if (adminId != null && adminId != 0) {
            String adminMsg = "🔔 **ĐƠN HÀNG MỚI**\n\n" +
                    "Mã đơn: `" + order.getOrderCode() + "`\n" +
                    "Khách hàng: " + order.getCustomer().getFirstName() + " (@" + order.getCustomer().getUsername() + ")\n" +
                    "Tổng tiền: **" + order.getTotalAmount() + "đ**\n" +
                    "Phương thức: " + order.getPaymentMethod() + "\n" +
                    "Loại giao hàng: " + order.getDeliveryMode();

            InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
            List<List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton>> rowsInline = new java.util.ArrayList<>();
            List<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton> row1 = new java.util.ArrayList<>();
            
            org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton confirmBtn = new org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton();
            confirmBtn.setText("✅ Xác nhận đã thanh toán");
            confirmBtn.setCallbackData("CONFIRM_ORD_" + order.getOrderCode());
            row1.add(confirmBtn);
            
            rowsInline.add(row1);
            markupInline.setKeyboard(rowsInline);

            SendMessage message = new SendMessage();
            message.setChatId(String.valueOf(botConfig.getAdminChatId()));
            message.setText(adminMsg);
            message.setParseMode("Markdown");
            message.setReplyMarkup(markupInline);

            try {
                execute(message);
            } catch (TelegramApiException e) {
                System.err.println("Lỗi gửi thông báo cho admin: " + e.getMessage());
            }
        }
    }

    // Gửi ảnh QR Code (Sử dụng API miễn phí của vietqr.io)
    private void sendVietQR(long chatId, String bankName, String accNum, String accName, BigDecimal amount, String content, String caption) {
        try {
            String encodedContent = java.net.URLEncoder.encode(content, java.nio.charset.StandardCharsets.UTF_8.toString());
            String encodedAccName = java.net.URLEncoder.encode(accName, java.nio.charset.StandardCharsets.UTF_8.toString());
            
            // Format: https://img.vietqr.io/image/<BANK_BIN>-<ACCOUNT_NO>-compact2.png?amount=<AMOUNT>&addInfo=<DESCRIPTION>&accountName=<ACCOUNT_NAME>
            String qrUrl = "https://img.vietqr.io/image/" + bankName + "-" + accNum + "-compact2.png?amount=" + amount.toPlainString() + "&addInfo=" + encodedContent + "&accountName=" + encodedAccName;

            SendPhoto sendPhoto = new SendPhoto();
            sendPhoto.setChatId(String.valueOf(chatId));
            sendPhoto.setPhoto(new InputFile(qrUrl));
            sendPhoto.setCaption(caption);
            sendPhoto.setParseMode("Markdown");
            execute(sendPhoto);
        } catch (Exception e) {
            System.err.println("Lỗi tạo/gửi ảnh QR, chuyển về gửi text: " + e.getMessage());
            sendMessageToUser(chatId, caption + "\n\n_(⚠️ Không thể tải ảnh mã QR lúc này, bạn vui lòng copy thủ công số tài khoản ở trên nhé)_");
        }
    }
}
