package com.botshop.bot;

import com.botshop.bot.handlers.MenuBotHandler;
import com.botshop.bot.handlers.OrderBotHandler;
import com.botshop.bot.handlers.OrderHistoryBotHandler;
import com.botshop.bot.handlers.ProductBotHandler;
import com.botshop.bot.handlers.WalletBotHandler;
import com.botshop.customer.service.CustomerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BotShopTelegramBotChatFilterTest {

    private static final long USER_ID = 111L;
    private static final long GROUP_ID = -100200300L;
    private static final long ADMIN_GROUP_ID = -100999L;

    @Mock private BotConfig botConfig;
    @Mock private BotSessionService sessionService;
    @Mock private MenuBotHandler menuBotHandler;
    @Mock private ProductBotHandler productBotHandler;
    @Mock private OrderBotHandler orderBotHandler;
    @Mock private WalletBotHandler walletBotHandler;
    @Mock private OrderHistoryBotHandler orderHistoryBotHandler;
    @Mock private CustomerService customerService;

    private BotShopTelegramBot bot;

    @BeforeEach
    void setUp() {
        bot = new BotShopTelegramBot(BotInstanceFactory.botOptions(), "123:TEST", "test_bot", botConfig,
                sessionService, menuBotHandler, productBotHandler, orderBotHandler, walletBotHandler,
                orderHistoryBotHandler, customerService);
    }

    private Update textUpdate(long chatId, String chatType, String text) {
        Chat chat = new Chat();
        chat.setId(chatId);
        chat.setType(chatType);
        User from = new User();
        from.setId(USER_ID);
        from.setFirstName("Khach");
        Message message = new Message();
        message.setMessageId(1);
        message.setChat(chat);
        message.setFrom(from);
        message.setText(text);
        Update update = new Update();
        update.setMessage(message);
        return update;
    }

    private Update callbackUpdate(long chatId, String chatType, String data) {
        Update base = textUpdate(chatId, chatType, "x");
        CallbackQuery callback = new CallbackQuery();
        callback.setId("cb");
        callback.setFrom(base.getMessage().getFrom());
        callback.setMessage(base.getMessage());
        callback.setData(data);
        Update update = new Update();
        update.setCallbackQuery(callback);
        return update;
    }

    @Test
    @DisplayName("Chat riêng: /orders được xử lý bình thường")
    void privateChat_ordersCommand_shouldBeHandled() {
        bot.onUpdateReceived(textUpdate(USER_ID, "private", "/orders"));

        verify(customerService).saveOrUpdateCustomer(eq(USER_ID), any(), any(), any());
        verify(orderHistoryBotHandler).sendOrderList(bot, USER_ID, USER_ID, 0, null);
    }

    @Test
    @DisplayName("Group thường: bỏ qua hoàn toàn, không lưu khách, không gọi handler")
    void groupChat_shouldBeIgnored() {
        when(botConfig.getAdminChatId()).thenReturn(ADMIN_GROUP_ID);

        bot.onUpdateReceived(textUpdate(GROUP_ID, "supergroup", "/orders"));
        bot.onUpdateReceived(callbackUpdate(GROUP_ID, "supergroup", "BUY_1"));

        verifyNoInteractions(customerService, orderHistoryBotHandler, orderBotHandler, productBotHandler, menuBotHandler);
    }

    @Test
    @DisplayName("Group admin: lệnh mua hàng/xem đơn bị bỏ qua")
    void adminGroup_customerCommands_shouldBeIgnored() {
        when(botConfig.getAdminChatId()).thenReturn(ADMIN_GROUP_ID);

        bot.onUpdateReceived(textUpdate(ADMIN_GROUP_ID, "group", "/orders"));
        bot.onUpdateReceived(callbackUpdate(ADMIN_GROUP_ID, "group", "MYORD_V_1"));

        verifyNoInteractions(customerService, orderHistoryBotHandler, productBotHandler);
    }

    @Test
    @DisplayName("Group admin: /broadcast từ admin vẫn chạy")
    void adminGroup_broadcastFromAdmin_shouldBeHandled() {
        when(botConfig.getAdminChatId()).thenReturn(ADMIN_GROUP_ID);
        when(botConfig.isAdminUser(USER_ID)).thenReturn(true);

        bot.onUpdateReceived(textUpdate(ADMIN_GROUP_ID, "group", "/broadcast Khuyến mãi"));

        verify(menuBotHandler).handleBroadcastCommand(bot, ADMIN_GROUP_ID, "/broadcast Khuyến mãi");
    }

    @Test
    @DisplayName("Group admin: /broadcast từ thành viên không phải admin bị bỏ qua")
    void adminGroup_broadcastFromNonAdmin_shouldBeIgnored() {
        when(botConfig.getAdminChatId()).thenReturn(ADMIN_GROUP_ID);
        when(botConfig.isAdminUser(USER_ID)).thenReturn(false);

        bot.onUpdateReceived(textUpdate(ADMIN_GROUP_ID, "group", "/broadcast spam"));

        verify(menuBotHandler, never()).handleBroadcastCommand(any(), anyLong(), anyString());
    }
}
