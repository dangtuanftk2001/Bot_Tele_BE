package com.botshop.bot.handlers;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.payment.entity.PaymentConfig;
import com.botshop.payment.repository.PaymentConfigRepository;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationContext;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.bots.AbsSender;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MenuBotHandlerSupportTelegramTest {

    @Mock private BotConfig botConfig;
    @Mock private ApplicationContext applicationContext;
    @Mock private UserRepository userRepository;
    @Mock private PaymentConfigRepository paymentConfigRepository;
    @Mock private AbsSender sender;

    @Test
    @DisplayName("Chuẩn hóa username Telegram từ nhiều dạng (@user, user, https://t.me/user)")
    void normalizeTelegramUsername_handlesAllCommonFormats() {
        assertEquals("dt_admin", BotMessageSender.normalizeTelegramUsername(" @dt_admin "));
        assertEquals("dt_admin", BotMessageSender.normalizeTelegramUsername("dt_admin"));
        assertEquals("dt_admin", BotMessageSender.normalizeTelegramUsername("https://t.me/dt_admin"));
        assertEquals("dt_admin", BotMessageSender.normalizeTelegramUsername("t.me/dt_admin?start=1"));
        assertNull(BotMessageSender.normalizeTelegramUsername("   "));
        assertNull(BotMessageSender.normalizeTelegramUsername(null));
    }

    @Test
    @DisplayName("Ưu tiên username Telegram của Admin hỗ trợ; nếu trống thì tự lấy từ Cài đặt Bot (contactTelegram)")
    void resolveSupportTelegram_prefersSupportAdminsThenFallsBackToBotConfig() {
        BotMessageSender messageSender = new BotMessageSender(botConfig, userRepository, null, null);

        // Case 1: Danh bạ Admin chưa điền telegramUsername -> fallback về BotConfig.contactTelegram
        User adminNoTele = new User();
        adminNoTele.setUsername("admin");
        adminNoTele.setTelegramUsername("   ");
        when(userRepository.findByIsActiveTrueAndIsSupportContactTrueOrderByIdAsc()).thenReturn(List.of(adminNoTele));
        when(botConfig.getContactTelegram()).thenReturn("https://t.me/my_shop_support");
        when(botConfig.getContactPhone()).thenReturn("0901234567");

        assertEquals("@my_shop_support", messageSender.resolveSupportTelegramDisplay());
        InlineKeyboardMarkup fallbackKb = messageSender.buildAdminContactKeyboard();
        assertNotNull(fallbackKb);
        assertEquals("https://t.me/my_shop_support", fallbackKb.getKeyboard().get(0).get(0).getUrl());
        assertEquals("https://zalo.me/0901234567", fallbackKb.getKeyboard().get(0).get(1).getUrl());

        // Case 2: Danh bạ Admin có điền telegramUsername -> dùng trực tiếp username Admin đã điền
        User supportAdmin = new User();
        supportAdmin.setFullName("Tuấn Support");
        supportAdmin.setUsername("tuan");
        supportAdmin.setTelegramUsername("@tuan_real_admin");
        when(userRepository.findByIsActiveTrueAndIsSupportContactTrueOrderByIdAsc()).thenReturn(List.of(supportAdmin));

        assertEquals("@tuan_real_admin", messageSender.resolveSupportTelegramDisplay());
        InlineKeyboardMarkup adminKb = messageSender.buildAdminContactKeyboard();
        assertNotNull(adminKb);
        assertEquals("https://t.me/tuan_real_admin", adminKb.getKeyboard().get(0).get(0).getUrl());
    }

    @Test
    @DisplayName("Lời chào /start, /help và Hỗ trợ / Bảo hành tự thay bằng user tele Admin đã điền (không hardcode tele mặc định)")
    void welcomeHelpAndContact_useConfiguredAdminTelegram() {
        User supportAdmin = new User();
        supportAdmin.setFullName("Admin Shop");
        supportAdmin.setUsername("admin");
        supportAdmin.setTelegramUsername("@my_custom_admin");

        BotMessageSender spySender = spy(new BotMessageSender(botConfig, userRepository, null, null));
        doReturn(1).when(spySender).sendMessageToUser(eq(sender), eq(123L), anyString());
        doReturn(1).when(spySender).sendMessageWithMarkup(eq(sender), eq(123L), anyString(), any());

        when(userRepository.findByIsActiveTrueAndIsSupportContactTrueOrderByIdAsc()).thenReturn(List.of(supportAdmin));
        when(paymentConfigRepository.findByIsDefaultTrue()).thenReturn(Optional.empty());

        MenuBotHandler handler = new MenuBotHandler(
                botConfig, spySender, applicationContext, userRepository, paymentConfigRepository);

        String welcome = handler.renderWelcome(MenuBotHandler.DEFAULT_WELCOME_TEMPLATE, "Nam", null, "nam99");
        assertTrue(welcome.contains("*Hỗ trợ / Bảo hành:* @my_custom_admin"));
        assertFalse(welcome.contains("@dangtuanpremium"));

        handler.sendHelp(sender, 123L);
        ArgumentCaptor<String> helpCaptor = ArgumentCaptor.forClass(String.class);
        verify(spySender).sendMessageToUser(eq(sender), eq(123L), helpCaptor.capture());
        assertTrue(helpCaptor.getValue().contains("*Hỗ trợ / Bảo hành:* @my_custom_admin"));

        handler.handleContactAdmin(sender, 123L);
        ArgumentCaptor<String> contactCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<InlineKeyboardMarkup> kbCaptor = ArgumentCaptor.forClass(InlineKeyboardMarkup.class);
        verify(spySender).sendMessageWithMarkup(eq(sender), eq(123L), contactCaptor.capture(), kbCaptor.capture());
        assertTrue(contactCaptor.getValue().contains("@my_custom_admin"));
        assertFalse(contactCaptor.getValue().contains("@admin_username"));
        assertEquals("https://t.me/my_custom_admin", kbCaptor.getValue().getKeyboard().get(0).get(0).getUrl());
    }

    @Test
    @DisplayName("Hướng dẫn tùy chỉnh có biến {supportTelegram} được thay tự động bằng tele Admin")
    void sendHelp_replacesSupportTelegramInCustomGuide() {
        BotMessageSender mockSender = mock(BotMessageSender.class);
        when(mockSender.resolveSupportTelegramDisplay()).thenReturn("@vip_support");
        PaymentConfig cfg = new PaymentConfig();
        cfg.setGuideContent("Bảo hành 24/7 qua {supportTelegram}");
        when(paymentConfigRepository.findByIsDefaultTrue()).thenReturn(Optional.of(cfg));

        MenuBotHandler handler = new MenuBotHandler(
                botConfig, mockSender, applicationContext, userRepository, paymentConfigRepository);

        handler.sendHelp(sender, 123L);

        verify(mockSender).sendMessageToUser(sender, 123L, "Bảo hành 24/7 qua @vip_support");
    }
}
