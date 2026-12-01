package com.botshop.bot.i18n;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.service.UsdtPaymentConfigService;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.objects.User;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class BotLocaleServiceTest {

    @Test
    void detectsLanguageFromTelegramUser() {
        User viUser = new User();
        viUser.setLanguageCode("vi");
        assertEquals("vi", BotLocaleService.detectFromTelegramUser(viUser));

        User enUser = new User();
        enUser.setLanguageCode("en-US");
        assertEquals("en", BotLocaleService.detectFromTelegramUser(enUser));

        User otherUser = new User();
        otherUser.setLanguageCode("de");
        assertEquals("en", BotLocaleService.detectFromTelegramUser(otherUser));

        assertEquals("vi", BotLocaleService.detectFromTelegramUser(null));
    }

    @Test
    void formatsPriceAsVndInViAndUsdtInEn() {
        TelegramCustomerRepository repo = mock(TelegramCustomerRepository.class);
        UsdtPaymentConfigService usdtCfgSvc = mock(UsdtPaymentConfigService.class);
        when(usdtCfgSvc.getActiveConfigEntity()).thenReturn(
                UsdtPaymentConfig.builder().exchangeRateVnd(new BigDecimal("25000")).build()
        );
        when(repo.findByTelegramId(1001L)).thenReturn(Optional.of(
                TelegramCustomer.builder().telegramId(1001L).language("vi").build()));
        when(repo.findByTelegramId(1002L)).thenReturn(Optional.of(
                TelegramCustomer.builder().telegramId(1002L).language("en").build()));
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BotLocaleService service = new BotLocaleService(repo, usdtCfgSvc);

        assertEquals("25,000đ", service.formatPrice(1001L, new BigDecimal("25000")));
        assertEquals("1.00 USDT", service.formatPrice(1002L, new BigDecimal("25000")));
        assertEquals("2.00 USDT", service.formatBalance(1002L, new BigDecimal("50000")));

        // Switching user 1001L to English updates cache immediately
        service.setLanguage(1001L, "en", null);
        assertTrue(service.isEnglish(1001L));
        assertEquals("1.00 USDT", service.formatPrice(1001L, new BigDecimal("25000")));
        // Exchange rate is cached so repeated formatPrice calls hit usdtConfigService only once
        verify(usdtCfgSvc, times(1)).getActiveConfigEntity();
    }
}
