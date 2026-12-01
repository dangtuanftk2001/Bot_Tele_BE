package com.botshop.bot;

import com.botshop.bot.handlers.MenuBotHandler;
import com.botshop.bot.handlers.OrderBotHandler;
import com.botshop.bot.handlers.OrderHistoryBotHandler;
import com.botshop.bot.handlers.ProductBotHandler;
import com.botshop.bot.handlers.WalletBotHandler;
import com.botshop.customer.service.CustomerService;
import com.botshop.supplier.entity.SupplierConfig;
import com.botshop.supplier.repository.SupplierConfigRepository;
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
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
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

        verify(customerService).saveOrUpdateCustomer(eq(USER_ID), any(), any(), any(), any());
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

    @Test
    @DisplayName("Chat riêng: gõ /, /contact, /start có tham số và /menu@TenBot đều định tuyến đúng")
    void privateChat_slashAndContactCommands_shouldBeHandled() {
        bot.onUpdateReceived(textUpdate(USER_ID, "private", "/"));
        bot.onUpdateReceived(textUpdate(USER_ID, "private", "/contact"));
        bot.onUpdateReceived(textUpdate(USER_ID, "private", "/start ref_promo123"));
        bot.onUpdateReceived(textUpdate(USER_ID, "private", "/menu@test_bot"));

        verify(menuBotHandler).sendHelp(bot, USER_ID);
        verify(menuBotHandler).handleContactAdmin(bot, USER_ID);
        verify(menuBotHandler).sendWelcomeWithKeyboard(eq(bot), eq(USER_ID), any());
        verify(productBotHandler).sendMenu(bot, USER_ID);
    }

    @Test
    @DisplayName("Chat riêng: các nút inline của màn hình /start điều hướng đúng handler")
    void privateChat_startInlineCallbacks_shouldRouteToHandlers() {
        bot.onUpdateReceived(callbackUpdate(USER_ID, "private", MenuBotHandler.START_MENU_CALLBACK));
        bot.onUpdateReceived(callbackUpdate(USER_ID, "private", MenuBotHandler.START_WALLET_CALLBACK));
        bot.onUpdateReceived(callbackUpdate(USER_ID, "private", MenuBotHandler.START_ORDERS_CALLBACK));
        bot.onUpdateReceived(callbackUpdate(USER_ID, "private", MenuBotHandler.START_HELP_CALLBACK));
        bot.onUpdateReceived(callbackUpdate(USER_ID, "private", MenuBotHandler.START_CONTACT_CALLBACK));

        verify(productBotHandler).sendMenu(bot, USER_ID);
        verify(walletBotHandler).sendWalletInfo(bot, USER_ID);
        verify(orderHistoryBotHandler).sendOrderList(bot, USER_ID, USER_ID, 0, null);
        verify(menuBotHandler).sendHelp(bot, USER_ID);
        verify(menuBotHandler).handleContactAdmin(bot, USER_ID);
    }

    @Test
    @DisplayName("Menu lệnh mặc định (SetMyCommands) hợp lệ theo chuẩn Telegram")
    void defaultSlashCommands_shouldBeValidTelegramCommands() {
        List<BotCommand> commands = BotRuntimeManager.buildDefaultBotCommands();

        assertThat(commands).hasSize(7);
        assertThat(commands).allSatisfy(cmd -> {
            assertThat(cmd.getCommand()).matches("^[a-z0-9_]{1,32}$");
            assertThat(cmd.getDescription()).isNotBlank();
        });
    }

    @Test
    @DisplayName("Bàn phím inline /start dùng đúng tên nút, Custom Emoji ID và tự bật Buff Token khi có cấu hình")
    void welcomeInlineKeyboard_shouldBuildCompactTwoColumnMenu() {
        SupplierConfigRepository supplierRepo = mock(SupplierConfigRepository.class);
        MenuBotHandler realMenuHandler = new MenuBotHandler(botConfig, null, null, null, null, supplierRepo);

        when(supplierRepo.findFirstByIsActiveTrueOrderByIdAsc()).thenReturn(Optional.empty());
        InlineKeyboardMarkup withoutBuff = realMenuHandler.buildWelcomeInlineKeyboard();
        assertThat(withoutBuff.getKeyboard()).hasSize(4);
        assertThat(withoutBuff.getKeyboard().get(0)).extracting("text")
                .containsExactly("Danh mục", "Ví");
        assertThat(withoutBuff.getKeyboard().get(0)).extracting("callbackData")
                .containsExactly(MenuBotHandler.START_MENU_CALLBACK, MenuBotHandler.START_WALLET_CALLBACK);
        assertThat(((CustomInlineKeyboardButton) withoutBuff.getKeyboard().get(0).get(0)).getIconCustomEmojiId())
                .isEqualTo("5312361253610475399");
        assertThat(((CustomInlineKeyboardButton) withoutBuff.getKeyboard().get(0).get(1)).getIconCustomEmojiId())
                .isEqualTo("6088990159334808217");

        assertThat(withoutBuff.getKeyboard().get(1)).extracting("text")
                .containsExactly("Nạp tiền", "Lịch sử");
        assertThat(withoutBuff.getKeyboard().get(1)).extracting("callbackData")
                .containsExactly("WALLET_DEPOSIT", MenuBotHandler.START_ORDERS_CALLBACK);
        assertThat(((CustomInlineKeyboardButton) withoutBuff.getKeyboard().get(1).get(0)).getIconCustomEmojiId())
                .isEqualTo("5409048419211682843");
        assertThat(((CustomInlineKeyboardButton) withoutBuff.getKeyboard().get(1).get(1)).getIconCustomEmojiId())
                .isEqualTo("5197269100878907942");

        assertThat(withoutBuff.getKeyboard().get(2)).extracting("text")
                .containsExactly("Hướng dẫn", "Hỗ trợ / Bảo hành");
        assertThat(withoutBuff.getKeyboard().get(2)).extracting("callbackData")
                .containsExactly(MenuBotHandler.START_HELP_CALLBACK, MenuBotHandler.START_CONTACT_CALLBACK);
        assertThat(((CustomInlineKeyboardButton) withoutBuff.getKeyboard().get(2).get(0)).getIconCustomEmojiId())
                .isEqualTo("6089047892285200811");
        assertThat(((CustomInlineKeyboardButton) withoutBuff.getKeyboard().get(2).get(1)).getIconCustomEmojiId())
                .isEqualTo("6257917132961483195");

        SupplierConfig activeBuff = new SupplierConfig();
        activeBuff.setBuffEnabled(true);
        activeBuff.setApiKeyEncrypted("enc-key");
        when(supplierRepo.findFirstByIsActiveTrueOrderByIdAsc()).thenReturn(Optional.of(activeBuff));
        InlineKeyboardMarkup withBuff = realMenuHandler.buildWelcomeInlineKeyboard();
        assertThat(withBuff.getKeyboard()).hasSize(4);
        assertThat(withBuff.getKeyboard().get(2)).extracting("text")
                .containsExactly("Buff Token", "Hướng dẫn");
        assertThat(withBuff.getKeyboard().get(2)).extracting("callbackData")
                .containsExactly(MenuBuilder.BUFF_TOKEN_CALLBACK, MenuBotHandler.START_HELP_CALLBACK);
        assertThat(((CustomInlineKeyboardButton) withBuff.getKeyboard().get(2).get(0)).getIconCustomEmojiId())
                .isEqualTo("5199785165735367039");
        assertThat(((CustomInlineKeyboardButton) withBuff.getKeyboard().get(2).get(1)).getIconCustomEmojiId())
                .isEqualTo("6089047892285200811");
        assertThat(withBuff.getKeyboard().get(3)).extracting("callbackData")
                .containsExactly(MenuBotHandler.START_CONTACT_CALLBACK, MenuBotHandler.START_LANGUAGE_CALLBACK);
        assertThat(((CustomInlineKeyboardButton) withBuff.getKeyboard().get(3).get(0)).getIconCustomEmojiId())
                .isEqualTo("6257917132961483195");
    }

    @Test
    @DisplayName("Tất cả nút Làm mới, Quay lại và bộ Custom Emoji thanh toán/liên hệ khớp chính xác ID")
    void refreshButtons_shouldUseUnifiedLabelAndCustomEmojiId() {
        InlineKeyboardMarkup categoryMenu = MenuBuilder.buildCategoryMenu(List.of(), c -> 0);
        CustomInlineKeyboardButton catRefresh = (CustomInlineKeyboardButton) categoryMenu.getKeyboard().get(0).get(0);
        assertThat(catRefresh.getText()).isEqualTo("Làm mới");
        assertThat(catRefresh.getCallbackData()).isEqualTo("MENU");
        assertThat(catRefresh.getIconCustomEmojiId()).isEqualTo("5386367538735104399");

        InlineKeyboardMarkup productMenu = MenuBuilder.buildProductMenu(List.of(), 7L, p -> 0);
        CustomInlineKeyboardButton prodRefresh = (CustomInlineKeyboardButton) productMenu.getKeyboard().get(0).get(0);
        assertThat(prodRefresh.getText()).isEqualTo("Làm mới");
        assertThat(prodRefresh.getCallbackData()).isEqualTo("C_7");
        assertThat(prodRefresh.getIconCustomEmojiId()).isEqualTo("5386367538735104399");

        CustomInlineKeyboardButton prodBack = (CustomInlineKeyboardButton) productMenu.getKeyboard().get(0).get(1);
        assertThat(prodBack.getText()).isEqualTo("Menu chính");
        assertThat(prodBack.getCallbackData()).isEqualTo("MENU");
        assertThat(prodBack.getIconCustomEmojiId()).isEqualTo("5332348837405145999");

        assertThat(MenuBuilder.EMOJI_BUY).isEqualTo("5240228673738527951");
        assertThat(MenuBuilder.EMOJI_BANK_TRANSFER).isEqualTo("5332455502917949981");
        assertThat(MenuBuilder.EMOJI_WALLET).isEqualTo("6088990159334808217");
        assertThat(MenuBuilder.EMOJI_GUIDE).isEqualTo("6089047892285200811");
        assertThat(MenuBuilder.EMOJI_VOUCHER).isEqualTo("5294167145079395967");
        assertThat(MenuBuilder.EMOJI_FREE_CLAIM).isEqualTo("6089193719309801680");
        assertThat(MenuBuilder.EMOJI_CANCEL).isEqualTo("6181467651395558500");
        assertThat(MenuBuilder.EMOJI_TELE).isEqualTo("6181565374786444601");
        assertThat(MenuBuilder.EMOJI_ZALO).isEqualTo("6075384682193626639");
    }

    @Test
    @DisplayName("Bàn phím cố định bên dưới đồng bộ 100% tên nút và Custom Emoji ID với bàn phím inline bên trên")
    void replyKeyboard_shouldMirrorInlineKeyboardAndRouteNewButtonTexts() {
        SupplierConfigRepository supplierRepo = mock(SupplierConfigRepository.class);
        SupplierConfig activeBuff = new SupplierConfig();
        activeBuff.setBuffEnabled(true);
        activeBuff.setApiKeyEncrypted("enc-key");
        when(supplierRepo.findFirstByIsActiveTrueOrderByIdAsc()).thenReturn(Optional.of(activeBuff));

        MenuBotHandler realMenuHandler = new MenuBotHandler(botConfig, null, null, null, null, supplierRepo);
        InlineKeyboardMarkup inline = realMenuHandler.buildWelcomeInlineKeyboard();
        ReplyKeyboardMarkup reply = realMenuHandler.buildWelcomeReplyKeyboard();

        assertThat(reply.getKeyboard()).hasSameSizeAs(inline.getKeyboard());
        for (int r = 0; r < inline.getKeyboard().size(); r++) {
            assertThat(reply.getKeyboard().get(r)).hasSameSizeAs(inline.getKeyboard().get(r));
            for (int c = 0; c < inline.getKeyboard().get(r).size(); c++) {
                CustomInlineKeyboardButton inBtn = (CustomInlineKeyboardButton) inline.getKeyboard().get(r).get(c);
                CustomKeyboardButton repBtn = (CustomKeyboardButton) reply.getKeyboard().get(r).get(c);
                assertThat(repBtn.getText()).isEqualTo(inBtn.getText());
                assertThat(repBtn.getIconCustomEmojiId()).isEqualTo(inBtn.getIconCustomEmojiId());
            }
        }

        // Bấm các nút mới trên bàn phím cố định bên dưới định tuyến đúng handler
        bot.onUpdateReceived(textUpdate(USER_ID, "private", MenuBotHandler.BTN_CATEGORY));
        bot.onUpdateReceived(textUpdate(USER_ID, "private", MenuBotHandler.BTN_WALLET));
        bot.onUpdateReceived(textUpdate(USER_ID, "private", MenuBotHandler.BTN_DEPOSIT));
        bot.onUpdateReceived(textUpdate(USER_ID, "private", MenuBotHandler.BTN_HISTORY));
        bot.onUpdateReceived(textUpdate(USER_ID, "private", MenuBotHandler.BTN_GUIDE));
        bot.onUpdateReceived(textUpdate(USER_ID, "private", MenuBotHandler.BTN_SUPPORT));

        verify(productBotHandler).sendMenu(bot, USER_ID);
        verify(walletBotHandler).sendWalletInfo(bot, USER_ID);
        verify(walletBotHandler).handleDepositRequest(bot, USER_ID);
        verify(orderHistoryBotHandler).sendOrderList(bot, USER_ID, USER_ID, 0, null);
        verify(menuBotHandler).sendHelp(bot, USER_ID);
        verify(menuBotHandler).handleContactAdmin(bot, USER_ID);
    }

    @Test
    @DisplayName("Callback chọn nhanh số lượng QTY_<id>_<qty> và QTY_CUSTOM_<id> điều hướng đúng handler")
    void quickQuantityCallbacks_shouldRouteToOrderAndProductHandlers() {
        UserSession session = new UserSession();
        when(sessionService.getSession(USER_ID)).thenReturn(session);

        Update qtyUpdate = callbackUpdate(USER_ID, "private", "QTY_42_5");
        bot.onUpdateReceived(qtyUpdate);
        bot.onUpdateReceived(callbackUpdate(USER_ID, "private", "QTY_CUSTOM_42"));

        assertThat(session.getProductId()).isEqualTo(42L);
        verify(orderBotHandler).handleQuantityInput(bot, USER_ID, "5", session, qtyUpdate, 1L);
        verify(productBotHandler).handleCustomQuantityPrompt(bot, USER_ID, 1L, "QTY_CUSTOM_42");

        // Bấm Quay lại sản phẩm (P_42) phải dọn session chờ nhập số
        bot.onUpdateReceived(callbackUpdate(USER_ID, "private", "P_42"));
        verify(sessionService).clearSession(USER_ID);
        verify(productBotHandler).handleProductSelection(bot, USER_ID, 1L, "P_42");
    }

    @Test
    @DisplayName("BUY_ từ tin chi tiết SP sửa tại chỗ, còn BUY_ từ tin broadcast có ảnh gửi tin chọn số lượng mới")
    void buyCallback_distinguishesProductCardFromBroadcastPhoto() {
        when(sessionService.isTrackedBrowseMessage(USER_ID, 77L)).thenReturn(true);
        Update fromProductCard = callbackUpdate(USER_ID, "private", "BUY_42");
        ((Message) fromProductCard.getCallbackQuery().getMessage()).setMessageId(77);
        bot.onUpdateReceived(fromProductCard);
        verify(productBotHandler).handleBuyProduct(bot, USER_ID, 77L, "BUY_42");

        Update fromBroadcastPhoto = callbackUpdate(USER_ID, "private", "BUY_42");
        Message photoMsg = (Message) fromBroadcastPhoto.getCallbackQuery().getMessage();
        photoMsg.setMessageId(88);
        photoMsg.setPhoto(List.of(new org.telegram.telegrambots.meta.api.objects.PhotoSize()));
        bot.onUpdateReceived(fromBroadcastPhoto);
        verify(productBotHandler).handleBuyProduct(bot, USER_ID, null, "BUY_42");
    }
}
