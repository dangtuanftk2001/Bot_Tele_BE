package com.botshop.bot;

import com.botshop.bot.handlers.MenuBotHandler;
import com.botshop.bot.handlers.OrderBotHandler;
import com.botshop.bot.handlers.OrderHistoryBotHandler;
import com.botshop.bot.handlers.ProductBotHandler;
import com.botshop.bot.handlers.WalletBotHandler;
import com.botshop.customer.service.CustomerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class BotInstanceFactory {

    private final BotConfig botConfig;
    private final BotSessionService sessionService;
    private final MenuBotHandler menuBotHandler;
    private final ProductBotHandler productBotHandler;
    private final OrderBotHandler orderBotHandler;
    private final WalletBotHandler walletBotHandler;
    private final OrderHistoryBotHandler orderHistoryBotHandler;
    private final CustomerService customerService;

    public BotShopTelegramBot createBot(String plainToken, String botUsername) {
        return new BotShopTelegramBot(
                plainToken,
                botUsername,
                botConfig,
                sessionService,
                menuBotHandler,
                productBotHandler,
                orderBotHandler,
                walletBotHandler,
                orderHistoryBotHandler,
                customerService
        );
    }
}
