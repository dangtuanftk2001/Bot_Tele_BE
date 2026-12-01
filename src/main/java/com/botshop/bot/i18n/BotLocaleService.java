package com.botshop.bot.i18n;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.service.UsdtPaymentConfigService;
import com.botshop.customer.entity.TelegramCustomer;
import com.botshop.customer.repository.TelegramCustomerRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.meta.api.objects.User;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Quản lý ngôn ngữ theo từng khách hàng Telegram (vi | en) kèm cache nhẹ trong RAM
 * và hàm format giá tiền (VND cho Tiếng Việt, ưu tiên USDT cho Tiếng Anh).
 */
@Slf4j
@Service
public class BotLocaleService {

    public static final String LANG_VI = "vi";
    public static final String LANG_EN = "en";
    private static final BigDecimal FALLBACK_USDT_RATE = new BigDecimal("25500");
    private static final long RATE_CACHE_TTL_MS = 30_000L;
    private static final int LANG_CACHE_MAX_SIZE = 10_000;

    private final TelegramCustomerRepository customerRepository;
    private final UsdtPaymentConfigService usdtConfigService;
    private final ConcurrentHashMap<Long, String> langCache = new ConcurrentHashMap<>();
    private volatile BigDecimal cachedUsdtRate;
    private volatile long cachedUsdtRateAtMs = 0L;

    @Autowired
    public BotLocaleService(
            TelegramCustomerRepository customerRepository,
            @Autowired(required = false) UsdtPaymentConfigService usdtConfigService
    ) {
        this.customerRepository = customerRepository;
        this.usdtConfigService = usdtConfigService;
    }

    public String getLanguage(long telegramId) {
        String cached = langCache.get(telegramId);
        if (cached != null) {
            return cached;
        }
        String resolved = customerRepository.findByTelegramId(telegramId)
                .map(c -> normalize(c.getLanguage()))
                .orElse(LANG_VI);
        putLangCache(telegramId, resolved);
        return resolved;
    }

    private void putLangCache(long telegramId, String lang) {
        if (langCache.size() >= LANG_CACHE_MAX_SIZE) {
            langCache.clear();
        }
        langCache.put(telegramId, lang);
    }

    public void invalidateRateCache() {
        cachedUsdtRateAtMs = 0L;
    }

    public boolean isEnglish(long telegramId) {
        return LANG_EN.equals(getLanguage(telegramId));
    }

    /**
     * Tự nhận diện ngôn ngữ từ Telegram client khi khách bấm /start lần đầu.
     * Nếu khách đã tồn tại trong DB thì giữ nguyên lựa chọn đã lưu.
     */
    @Transactional
    public String detectAndEnsureLanguage(long telegramId, User telegramUser) {
        TelegramCustomer existing = customerRepository.findByTelegramId(telegramId).orElse(null);
        if (existing != null) {
            String lang = normalize(existing.getLanguage());
            langCache.put(telegramId, lang);
            return lang;
        }
        String detected = detectFromTelegramUser(telegramUser);
        TelegramCustomer created = TelegramCustomer.builder()
                .telegramId(telegramId)
                .username(telegramUser != null ? telegramUser.getUserName() : null)
                .firstName(telegramUser != null ? telegramUser.getFirstName() : null)
                .lastName(telegramUser != null ? telegramUser.getLastName() : null)
                .language(detected)
                .totalOrders(0)
                .totalSpent(BigDecimal.ZERO)
                .isDeleted(false)
                .build();
        customerRepository.save(created);
        langCache.put(telegramId, detected);
        return detected;
    }

    @Transactional
    public String setLanguage(long telegramId, String requestedLang, User telegramUser) {
        String normalized = normalize(requestedLang);
        TelegramCustomer customer = customerRepository.findByTelegramId(telegramId).orElseGet(() -> {
            TelegramCustomer c = TelegramCustomer.builder()
                    .telegramId(telegramId)
                    .username(telegramUser != null ? telegramUser.getUserName() : null)
                    .firstName(telegramUser != null ? telegramUser.getFirstName() : null)
                    .lastName(telegramUser != null ? telegramUser.getLastName() : null)
                    .totalOrders(0)
                    .totalSpent(BigDecimal.ZERO)
                    .isDeleted(false)
                    .build();
            return c;
        });
        customer.setLanguage(normalized);
        customerRepository.save(customer);
        langCache.put(telegramId, normalized);
        return normalized;
    }

    public BigDecimal getUsdtExchangeRate() {
        long now = System.currentTimeMillis();
        BigDecimal cached = cachedUsdtRate;
        if (cached != null && (now - cachedUsdtRateAtMs) < RATE_CACHE_TTL_MS) {
            return cached;
        }
        BigDecimal resolved = FALLBACK_USDT_RATE;
        if (usdtConfigService != null) {
            try {
                UsdtPaymentConfig cfg = usdtConfigService.getActiveConfigEntity();
                if (cfg != null && cfg.getExchangeRateVnd() != null && cfg.getExchangeRateVnd().signum() > 0) {
                    resolved = cfg.getExchangeRateVnd();
                }
            } catch (Exception ignored) {
            }
        }
        cachedUsdtRate = resolved;
        cachedUsdtRateAtMs = now;
        return resolved;
    }

    public BigDecimal vndToUsdt(BigDecimal vndAmount) {
        if (vndAmount == null || vndAmount.signum() <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal rate = getUsdtExchangeRate();
        BigDecimal usdt = vndAmount.divide(rate, 2, RoundingMode.CEILING);
        return usdt.compareTo(new BigDecimal("0.01")) < 0 ? new BigDecimal("0.01") : usdt;
    }

    public BigDecimal vndBalanceToUsdt(BigDecimal vndBalance) {
        if (vndBalance == null || vndBalance.signum() <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.DOWN);
        }
        return vndBalance.divide(getUsdtExchangeRate(), 2, RoundingMode.DOWN);
    }

    /**
     * Format giá sản phẩm / đơn hàng theo ngôn ngữ khách:
     * - VI: "25,500đ"
     * - EN: "1.00 USDT"
     */
    public String formatPrice(long telegramId, BigDecimal vndAmount) {
        BigDecimal safe = vndAmount != null ? vndAmount : BigDecimal.ZERO;
        if (isEnglish(telegramId)) {
            if (safe.signum() <= 0) {
                return "0.00 USDT";
            }
            return vndToUsdt(safe).toPlainString() + " USDT";
        }
        return String.format("%,d", safe.longValue()) + "đ";
    }

    /**
     * Format số dư ví theo ngôn ngữ khách:
     * - VI: "50,000đ"
     * - EN: "1.96 USDT"
     */
    public String formatBalance(long telegramId, BigDecimal vndBalance) {
        BigDecimal safe = vndBalance != null ? vndBalance : BigDecimal.ZERO;
        if (isEnglish(telegramId)) {
            return vndBalanceToUsdt(safe).toPlainString() + " USDT";
        }
        return String.format("%,d", safe.longValue()) + "đ";
    }

    public static String detectFromTelegramUser(User user) {
        return detectFromTelegramLanguageCode(user != null ? user.getLanguageCode() : null);
    }

    public static String detectFromTelegramLanguageCode(String languageCode) {
        if (languageCode == null || languageCode.isBlank()) {
            return LANG_VI;
        }
        String code = languageCode.trim().toLowerCase(Locale.ROOT);
        return code.startsWith("vi") ? LANG_VI : LANG_EN;
    }

    public static String normalize(String raw) {
        if (raw != null && raw.trim().toLowerCase(Locale.ROOT).startsWith("en")) {
            return LANG_EN;
        }
        return LANG_VI;
    }
}
