package com.botshop.bot;

import com.botshop.bot.handlers.BuffTokenBotHandler;
import com.botshop.bot.handlers.MenuBotHandler;
import com.botshop.bot.handlers.OrderBotHandler;
import com.botshop.bot.handlers.OrderHistoryBotHandler;
import com.botshop.bot.handlers.ProductBotHandler;
import com.botshop.bot.handlers.QuangTrucRenewalBotHandler;
import com.botshop.bot.handlers.WalletBotHandler;
import com.botshop.customer.service.CustomerService;
import org.apache.http.client.config.RequestConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.bots.DefaultBotOptions;

@Component
public class BotInstanceFactory {

    // DefaultAbsSender áp 75s cho cả ba timeout khi RequestConfig null (mặc định ngầm của thư viện,
    // đổi theo version). DeliveryOutboxWorker gia hạn lease trước từng chunk, nên thời gian tối đa
    // giữa hai lần gia hạn = SOCKET_TIMEOUT_MS và phải đọc được trong code dự án, không phải 75s ngầm.
    //
    // DefaultBotSession.ReaderThread dùng CHUNG RequestConfig này cho getUpdates, mà getUpdatesTimeout
    // mặc định là 50s -> SOCKET_TIMEOUT_MS bắt buộc phải lớn hơn 50s, nếu không long polling sẽ
    // timeout mỗi chu kỳ. Đổi giá trị này phải kiểm lại DefaultBotOptions.getUpdatesTimeout.
    static final int CONNECT_TIMEOUT_MS = 10_000;
    static final int SOCKET_TIMEOUT_MS = 60_000;
    static final int CONNECTION_REQUEST_TIMEOUT_MS = 5_000;

    private final BotConfig botConfig;
    private final BotSessionService sessionService;
    private final MenuBotHandler menuBotHandler;
    private final ProductBotHandler productBotHandler;
    private final OrderBotHandler orderBotHandler;
    private final WalletBotHandler walletBotHandler;
    private final OrderHistoryBotHandler orderHistoryBotHandler;
    private final CustomerService customerService;
    private final BuffTokenBotHandler buffTokenBotHandler;
    private final QuangTrucRenewalBotHandler quangTrucRenewalBotHandler;

    public BotInstanceFactory(BotConfig botConfig, BotSessionService sessionService,
                              MenuBotHandler menuBotHandler, ProductBotHandler productBotHandler,
                              OrderBotHandler orderBotHandler, WalletBotHandler walletBotHandler,
                              OrderHistoryBotHandler orderHistoryBotHandler, CustomerService customerService) {
        this(botConfig, sessionService, menuBotHandler, productBotHandler, orderBotHandler,
                walletBotHandler, orderHistoryBotHandler, customerService, null, null);
    }

    public BotInstanceFactory(BotConfig botConfig, BotSessionService sessionService,
                              MenuBotHandler menuBotHandler, ProductBotHandler productBotHandler,
                              OrderBotHandler orderBotHandler, WalletBotHandler walletBotHandler,
                              OrderHistoryBotHandler orderHistoryBotHandler, CustomerService customerService,
                              BuffTokenBotHandler buffTokenBotHandler) {
        this(botConfig, sessionService, menuBotHandler, productBotHandler, orderBotHandler,
                walletBotHandler, orderHistoryBotHandler, customerService, buffTokenBotHandler, null);
    }

    @Autowired
    public BotInstanceFactory(BotConfig botConfig, BotSessionService sessionService,
                              MenuBotHandler menuBotHandler, ProductBotHandler productBotHandler,
                              OrderBotHandler orderBotHandler, WalletBotHandler walletBotHandler,
                              OrderHistoryBotHandler orderHistoryBotHandler, CustomerService customerService,
                              @Autowired(required = false) BuffTokenBotHandler buffTokenBotHandler,
                              @Autowired(required = false) QuangTrucRenewalBotHandler quangTrucRenewalBotHandler) {
        this.botConfig = botConfig;
        this.sessionService = sessionService;
        this.menuBotHandler = menuBotHandler;
        this.productBotHandler = productBotHandler;
        this.orderBotHandler = orderBotHandler;
        this.walletBotHandler = walletBotHandler;
        this.orderHistoryBotHandler = orderHistoryBotHandler;
        this.customerService = customerService;
        this.buffTokenBotHandler = buffTokenBotHandler;
        this.quangTrucRenewalBotHandler = quangTrucRenewalBotHandler;
    }

    static DefaultBotOptions botOptions() {
        DefaultBotOptions options = new DefaultBotOptions();
        options.setRequestConfig(RequestConfig.custom()
                .setConnectTimeout(CONNECT_TIMEOUT_MS)
                .setSocketTimeout(SOCKET_TIMEOUT_MS)
                .setConnectionRequestTimeout(CONNECTION_REQUEST_TIMEOUT_MS)
                .build());
        return options;
    }

    public BotShopTelegramBot createBot(String plainToken, String botUsername) {
        return new BotShopTelegramBot(
                botOptions(),
                plainToken,
                botUsername,
                botConfig,
                sessionService,
                menuBotHandler,
                productBotHandler,
                orderBotHandler,
                walletBotHandler,
                orderHistoryBotHandler,
                customerService,
                buffTokenBotHandler,
                quangTrucRenewalBotHandler
        );
    }
}
