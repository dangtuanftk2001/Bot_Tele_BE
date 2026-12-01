package com.botshop.bot.handlers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.bots.AbsSender;

import com.botshop.bot.BotConfig;
import com.botshop.bot.BotMessageSender;
import com.botshop.bot.BotSessionService;
import com.botshop.bot.MenuBuilder;
import com.botshop.bot.SessionState;
import com.botshop.bot.UserSession;
import com.botshop.category.entity.Category;
import com.botshop.category.repository.CategoryRepository;
import com.botshop.product.entity.Product;
import com.botshop.product.repository.ProductRepository;
import com.botshop.product.service.ProductService;

@Component
public class ProductBotHandler {

    public static final String QTY_SELECT_PREFIX = "QTY_";
    public static final String QTY_CUSTOM_PREFIX = "QTY_CUSTOM_";
    private static final String PRODUCT_SECTION_DIVIDER = "──────────────────────";

    public static final String DEFAULT_CATEGORY_MENU_TEXT =
              "[e:6075364830854783181] *DTPREMIUM - THẾ GIỚI AI SIÊU TIẾT KIỆM* {supportTelegram}\n\n"
            + "Chào mừng bạn đến với *DTPREMIUM* — Tận hưởng công nghệ AI đỉnh cao với giá cực hời!\n\n"
            + "[e:5463392464314315076] _Chọn danh mục bên dưới để bắt đầu trải nghiệm ngay!_";

    public static final String DEFAULT_CATEGORY_PRODUCTS_TEXT =
              "{categoryEmoji} *{categoryName}*\n"
            + "[e:5864125355551364392] *CHÍNH SÁCH BẢO HÀNH & ĐỊNH DẠNG*\n"
            + PRODUCT_SECTION_DIVIDER + "\n"
            + "{categoryDescription}\n"
            + "[e:5296265790654264117] *Hệ thống phân loại gói cước:*\n\n"
            + "[e:4956337889593000947] *NW: No Warranty*\n"
            + "• _Giá siêu rẻ - Không bảo hành._\n"
            + "• Phù hợp để test hoặc sử dụng ngắn hạn.\n\n"
            + "[e:5348236797606379943] *W(Số): Warranty Days*\n"
            + "• _Bảo hành theo số ngày cụ thể._\n"
            + "• Ví dụ: W30 (30 ngày), W365 (1 năm).\n\n"
            + "[e:5197288647275071607] *FW: Full Warranty*\n"
            + "• *BẢO HÀNH TRỌN VÒNG ĐỜI GÓI*\n"
            + "• Yên tâm sử dụng đến giây cuối cùng!\n\n"
            + "[e:6257917132961483195] *Support:* {supportTelegram}\n\n"
            + PRODUCT_SECTION_DIVIDER + "\n"
            + "[e:5463392464314315076] _Chọn sản phẩm bên dưới để xem giá & mua ngay:_";

    public static final String DEFAULT_CATEGORY_MENU_TEXT_EN =
              "[e:6075364830854783181] *DTPREMIUM - AUTOMATED DIGITAL STORE* {supportTelegram}\n\n"
            + "Welcome to *DTPREMIUM* — Top AI accounts & digital services at great prices!\n\n"
            + "[e:5463392464314315076] _Select a category below to get started:_";

    public static final String DEFAULT_CATEGORY_PRODUCTS_TEXT_EN =
              "{categoryEmoji} *{categoryName}*\n"
            + "[e:5864125355551364392] *WARRANTY TIERS & GUIDE*\n"
            + PRODUCT_SECTION_DIVIDER + "\n"
            + "{categoryDescription}\n"
            + "[e:5296265790654264117] *Package Labels:*\n\n"
            + "[e:4956337889593000947] *NW: No Warranty*\n"
            + "• _Lowest price — no warranty._\n"
            + "• Best for testing or short-term use.\n\n"
            + "[e:5348236797606379943] *W(Days): Warranty Days*\n"
            + "• _Covered for the specified number of days._\n"
            + "• Example: W30 (30 days), W365 (1 year).\n\n"
            + "[e:5197288647275071607] *FW: Full Warranty*\n"
            + "• *FULL DURATION WARRANTY*\n"
            + "• Peace of mind for the entire subscription period!\n\n"
            + "[e:6257917132961483195] *Support:* {supportTelegram}\n\n"
            + PRODUCT_SECTION_DIVIDER + "\n"
            + "[e:5463392464314315076] _Select a product below to view details & buy:_";

    private static final String EMPTY_SHOP_TEXT = "Hiện tại cửa hàng chưa có sản phẩm nào. Vui lòng quay lại sau 🙏";
    private static final String EMPTY_SHOP_TEXT_EN = "No products are available right now. Please check back later 🙏";
    private static final String MD_UNSAFE_CHARS = "*_`[]";

    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final ProductService productService;
    private final BotMessageSender messageSender;
    private final BotSessionService sessionService;
    private final com.botshop.supplier.service.SupplierSyncService supplierSyncService;
    private final com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository;
    private final BotConfig botConfig;
    private final com.botshop.supplier.service.SupplierPricingService supplierPricingService;
    private final com.botshop.voucher.service.VoucherService voucherService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.botshop.bot.i18n.BotLocaleService localeService;

    private boolean isEn(long chatId) {
        return localeService != null && localeService.isEnglish(chatId);
    }

    private String formatPrice(long chatId, java.math.BigDecimal vndAmount) {
        if (localeService != null) {
            return localeService.formatPrice(chatId, vndAmount);
        }
        return (vndAmount != null ? String.format("%,d", vndAmount.longValue()) : "0") + "đ";
    }

    public ProductBotHandler(CategoryRepository categoryRepository, ProductRepository productRepository,
            ProductService productService, BotMessageSender messageSender, BotSessionService sessionService) {
        this(categoryRepository, productRepository, productService, messageSender, sessionService, null, null, null,
                null, null);
    }

    public ProductBotHandler(CategoryRepository categoryRepository, ProductRepository productRepository,
            ProductService productService, BotMessageSender messageSender, BotSessionService sessionService,
            com.botshop.supplier.service.SupplierSyncService supplierSyncService) {
        this(categoryRepository, productRepository, productService, messageSender, sessionService, supplierSyncService,
                null, null, null, null);
    }

    public ProductBotHandler(CategoryRepository categoryRepository, ProductRepository productRepository,
            ProductService productService, BotMessageSender messageSender, BotSessionService sessionService,
            com.botshop.supplier.service.SupplierSyncService supplierSyncService,
            com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository) {
        this(categoryRepository, productRepository, productService, messageSender, sessionService,
                supplierSyncService, supplierConfigRepository, null, null, null);
    }

    public ProductBotHandler(CategoryRepository categoryRepository, ProductRepository productRepository,
            ProductService productService, BotMessageSender messageSender, BotSessionService sessionService,
            com.botshop.supplier.service.SupplierSyncService supplierSyncService,
            com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository,
            BotConfig botConfig) {
        this(categoryRepository, productRepository, productService, messageSender, sessionService,
                supplierSyncService, supplierConfigRepository, botConfig, null, null);
    }

    public ProductBotHandler(CategoryRepository categoryRepository, ProductRepository productRepository,
            ProductService productService, BotMessageSender messageSender, BotSessionService sessionService,
            com.botshop.supplier.service.SupplierSyncService supplierSyncService,
            com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository,
            BotConfig botConfig,
            com.botshop.supplier.service.SupplierPricingService supplierPricingService) {
        this(categoryRepository, productRepository, productService, messageSender, sessionService,
                supplierSyncService, supplierConfigRepository, botConfig, supplierPricingService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ProductBotHandler(CategoryRepository categoryRepository, ProductRepository productRepository,
            ProductService productService, BotMessageSender messageSender, BotSessionService sessionService,
            @org.springframework.beans.factory.annotation.Autowired(required = false) com.botshop.supplier.service.SupplierSyncService supplierSyncService,
            @org.springframework.beans.factory.annotation.Autowired(required = false) com.botshop.supplier.repository.SupplierConfigRepository supplierConfigRepository,
            @org.springframework.beans.factory.annotation.Autowired(required = false) BotConfig botConfig,
            @org.springframework.beans.factory.annotation.Autowired(required = false) com.botshop.supplier.service.SupplierPricingService supplierPricingService,
            @org.springframework.beans.factory.annotation.Autowired(required = false) com.botshop.voucher.service.VoucherService voucherService) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.productService = productService;
        this.messageSender = messageSender;
        this.sessionService = sessionService;
        this.supplierSyncService = supplierSyncService;
        this.supplierConfigRepository = supplierConfigRepository;
        this.botConfig = botConfig;
        this.supplierPricingService = supplierPricingService;
        this.voucherService = voucherService;
    }

    private String resolveCategoryMenuText(boolean en) {
        if (en) {
            return renderCategoryMenuText(DEFAULT_CATEGORY_MENU_TEXT_EN);
        }
        String raw = DEFAULT_CATEGORY_MENU_TEXT;
        if (botConfig != null) {
            String custom = botConfig.getCategoryMenuMessage();
            if (custom != null && !custom.isBlank()) {
                raw = custom;
            }
        }
        return renderCategoryMenuText(raw);
    }

    private String renderCategoryMenuText(String template) {
        if (template == null || !template.contains("{supportTelegram}")) {
            return template;
        }
        String configuredTele = resolveConfiguredSupportTelegram();
        if (configuredTele != null && !configuredTele.isBlank()) {
            return template.replace("{supportTelegram}", configuredTele);
        }
        return template.replace(" {supportTelegram}", "").replace("{supportTelegram}", "");
    }

    private String resolveRawCategoryProductsTemplate(boolean en) {
        if (en) {
            return DEFAULT_CATEGORY_PRODUCTS_TEXT_EN;
        }
        if (botConfig != null) {
            String custom = botConfig.getCategoryProductsMessage();
            if (custom != null && !custom.isBlank()) {
                return custom;
            }
        }
        return DEFAULT_CATEGORY_PRODUCTS_TEXT;
    }

    private String renderCategoryProductsText(String template, Category category) {
        String rendered = template;
        if (rendered.contains("{categoryEmoji}")) {
            String emoji = category != null
                    ? com.botshop.bot.BotEmojiUtil.toMessageToken(category.getIconCustomEmojiId(), "📁")
                    : "📁";
            rendered = rendered.replace("{categoryEmoji}", emoji);
        }
        if (rendered.contains("{categoryName}")) {
            String rawName = category != null && category.getName() != null ? category.getName() : "";
            String safeName = sanitizeMarkdownValue(rawName);
            rendered = rendered.replace("{categoryName}", safeName.isEmpty() ? "Danh mục" : safeName);
        }
        if (rendered.contains("{categoryDescription}")) {
            String rawDesc = category != null && category.getDescription() != null
                    ? com.botshop.bot.BotEmojiUtil.formatRichDescription(category.getDescription(), 1000)
                    : "";
            String descBlock = rawDesc.isEmpty()
                    ? ""
                    : "\n" + MenuBuilder.emojiTag(MenuBuilder.EMOJI_DESCRIPTION) + " " + rawDesc + "\n";
            rendered = rendered.replace("{categoryDescription}", descBlock);
        }
        if (rendered.contains("{supportTelegram}")) {
            String supportTele = resolveSupportTelegramDisplay();
            rendered = rendered.replace("{supportTelegram}", supportTele);
        }
        return rendered;
    }

    private String resolveConfiguredSupportTelegram() {
        if (messageSender != null) {
            String fromSender = messageSender.resolveSupportTelegramDisplay();
            if (fromSender != null && !fromSender.isBlank()) {
                return fromSender;
            }
        }
        if (botConfig != null) {
            String configTele = BotMessageSender.normalizeTelegramUsername(botConfig.getContactTelegram());
            if (configTele != null) {
                return "@" + configTele;
            }
        }
        return null;
    }

    private String resolveSupportTelegramDisplay() {
        String configured = resolveConfiguredSupportTelegram();
        return configured != null ? configured : "Admin";
    }

    private static String sanitizeMarkdownValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (MD_UNSAFE_CHARS.indexOf(c) < 0) {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    /**
     * Danh mục hiển thị trên bot.
     *
     * Chỉ ẩn DUY NHẤT danh mục mặc định ("Sản phẩm khác", slug = other) khi tồn kho
     * của nó
     * bằng 0 — tức đúng lúc nút sắp hiện "(0)" đỏ. Đó là danh mục hệ thống hứng sản
     * phẩm
     * mồ côi khi admin xoá danh mục, bình thường luôn rỗng nên không có gì để quảng
     * cáo.
     *
     * Mọi danh mục khác giữ nguyên hành vi: vẫn hiện, vẫn đỏ khi hết hàng.
     *
     * Đây chỉ là lọc lúc vẽ nút — không tắt, không xoá, không di chuyển sản phẩm.
     * Dữ liệu và
     * trang admin không đổi, và nút tự hiện lại ngay khi có hàng dồn vào.
     */
    private List<Category> loadVisibleCategories(Map<Long, Integer> stockByCategory) {
        return categoryRepository.findByIsActiveTrueOrderBySortOrderAsc().stream()
                .filter(c -> !(Category.DEFAULT_SLUG.equals(c.getSlug())
                        && stockByCategory.getOrDefault(c.getId(), 0) <= 0))
                .toList();
    }

    private InlineKeyboardMarkup buildCategoryMarkup(List<Category> categories,
            Map<Long, Integer> stockByCategory, boolean en) {
        return MenuBuilder.buildCategoryMenu(categories,
                c -> stockByCategory.getOrDefault(c.getId(), 0), en);
    }

    private void deletePreviousBrowseMessage(AbsSender sender, long chatId) {
        if (sessionService == null || messageSender == null) {
            return;
        }
        Integer previousMsgId = sessionService.consumeBrowseMessage(chatId);
        if (previousMsgId != null) {
            messageSender.deleteMessage(sender, chatId, previousMsgId);
        }
    }

    public void sendMenu(AbsSender sender, long chatId) {
        deletePreviousBrowseMessage(sender, chatId);
        boolean en = isEn(chatId);

        Map<Long, Integer> stockByCategory = productService.getStockByCategory();
        List<Category> categories = loadVisibleCategories(stockByCategory);

        org.telegram.telegrambots.meta.api.methods.send.SendMessage message = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(categories.isEmpty() ? (en ? EMPTY_SHOP_TEXT_EN : EMPTY_SHOP_TEXT) : resolveCategoryMenuText(en));
        message.setParseMode("Markdown");
        message.setReplyMarkup(buildCategoryMarkup(categories, stockByCategory, en));

        org.telegram.telegrambots.meta.api.objects.Message sent = null;
        try {
            sent = sender.execute(message);
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            message.setParseMode(null);
            try {
                sent = sender.execute(message);
            } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e2) {
                System.err.println("Lỗi gửi menu: " + e2.getMessage());
            }
        }
        if (sent != null && sent.getMessageId() != null && sessionService != null) {
            sessionService.trackBrowseMessage(chatId, sent.getMessageId());
        }
    }

    public void handleCategorySelection(AbsSender sender, long chatId, long messageId, String callData) {
        boolean en = isEn(chatId);
        if (callData.equals("MENU")) {
            if (sessionService != null) {
                sessionService.trackBrowseMessage(chatId, (int) messageId);
            }
            Map<Long, Integer> stockByCategory = productService.getStockByCategory();
            List<Category> categories = loadVisibleCategories(stockByCategory);
            messageSender.editMessage(sender, chatId, messageId,
                    categories.isEmpty() ? (en ? EMPTY_SHOP_TEXT_EN : EMPTY_SHOP_TEXT) : resolveCategoryMenuText(en),
                    buildCategoryMarkup(categories, stockByCategory, en));
        } else if (callData.equals("ALL_PRODUCTS")) {
            if (sessionService != null) {
                sessionService.trackBrowseMessage(chatId, (int) messageId);
            }
            List<Product> products = productRepository.findByIsActiveTrue();
            InlineKeyboardMarkup markup = MenuBuilder.buildProductMenu(products, null,
                    productService::getAvailableStock, false, null, null,
                    p -> formatPrice(chatId, p.getPrice()), en);
            if (products.isEmpty()) {
                messageSender.editMessage(sender, chatId, messageId,
                        en ? "No products are available right now." : "Cửa hàng hiện chưa có sản phẩm nào.",
                        markup);
            } else {
                messageSender.editMessage(sender, chatId, messageId,
                        en ? "All available products:" : "Dưới đây là tất cả các sản phẩm đang bán:",
                        markup);
            }
        } else if (callData.startsWith("C_")) {
            if (sessionService != null) {
                sessionService.trackBrowseMessage(chatId, (int) messageId);
            }
            Long categoryId = Long.parseLong(callData.substring(2));
            List<Product> products = productRepository.findByCategoryIdAndIsActiveTrue(categoryId);
            String rawTemplate = resolveRawCategoryProductsTemplate(en);
            boolean needsCategory = rawTemplate.contains("{categoryName}")
                    || rawTemplate.contains("{categoryEmoji}")
                    || rawTemplate.contains("{categoryDescription}");
            Category preloadedCategory = needsCategory
                    ? categoryRepository.findById(categoryId).orElse(null)
                    : null;
            var activeSupplier = resolveActiveBuffSupplierForCategory(categoryId, preloadedCategory);
            boolean includeBuff = activeSupplier != null;
            String buffPriceLabel = resolveBuffButtonPriceLabel(activeSupplier);
            InlineKeyboardMarkup markup = MenuBuilder.buildProductMenu(products, categoryId,
                    productService::getAvailableStock, includeBuff, buffPriceLabel, preloadedCategory,
                    p -> formatPrice(chatId, p.getPrice()), en);
            if (products.isEmpty() && !includeBuff) {
                messageSender.editMessage(sender, chatId, messageId,
                        en ? "No products in this category yet." : "Danh mục này hiện chưa có sản phẩm nào.",
                        markup);
            } else {
                messageSender.editMessage(sender, chatId, messageId,
                        renderCategoryProductsText(rawTemplate, preloadedCategory),
                        markup);
            }
        }
    }

    private String resolveBuffButtonPriceLabel(com.botshop.supplier.entity.SupplierConfig activeSupplier) {
        if (activeSupplier == null || supplierPricingService == null) {
            return null;
        }
        return supplierPricingService.formatBuffDisplayPriceLabel(activeSupplier);
    }

    private com.botshop.supplier.entity.SupplierConfig resolveActiveBuffSupplierForCategory(
            Long categoryId, Category preloadedCategory) {
        if (categoryId == null || supplierConfigRepository == null) {
            return null;
        }
        var cfg = supplierConfigRepository.findFirstByIsActiveTrueAndBuffEnabledTrueOrderByIdAsc()
                .or(() -> supplierConfigRepository.findFirstByIsActiveTrueOrderByIdAsc())
                .orElse(null);
        if (cfg == null || !Boolean.TRUE.equals(cfg.getBuffEnabled())
                || cfg.getApiKeyEncrypted() == null || cfg.getApiKeyEncrypted().isBlank()) {
            return null;
        }
        if (cfg.getBuffCategoryId() != null) {
            return cfg.getBuffCategoryId().equals(categoryId) ? cfg : null;
        }
        // Mặc định: tự nhận diện danh mục có tên hoặc slug chứa "muse" (VD: "Muse AI")
        Category category = preloadedCategory != null
                ? preloadedCategory
                : categoryRepository.findById(categoryId).orElse(null);
        if (category == null) {
            return null;
        }
        String name = category.getName() != null ? category.getName().toLowerCase(java.util.Locale.ROOT) : "";
        String slug = category.getSlug() != null ? category.getSlug().toLowerCase(java.util.Locale.ROOT) : "";
        return (name.contains("muse") || slug.contains("muse")) ? cfg : null;
    }

    public void handleProductSelection(AbsSender sender, long chatId, long messageId, String callData) {
        boolean forceRefresh = callData.startsWith("PR_");
        if (callData.startsWith("P_") || forceRefresh) {
            Long productId = Long.parseLong(callData.substring(forceRefresh ? 3 : 2));
            Product product = productRepository.findById(productId).orElse(null);
            if (product != null) {
                // Chỉ gọi API nguồn đồng bộ nóng khi khách bấm nút "🔄 Cập nhật tồn kho" (PR_),
                // còn khi bấm xem sản phẩm từ menu (P_) thì đọc thẳng DB (đã có scheduler đồng
                // bộ nền) cho phản hồi tức thì.
                if (forceRefresh && supplierSyncService != null) {
                    product = supplierSyncService.refreshProductLiveIfExternal(product, true);
                }
                int availableStock = productService.getAvailableStock(product);
                boolean en = isEn(chatId);
                String productEmoji = com.botshop.bot.BotEmojiUtil.resolveProductMessageEmoji(product, "📦");
                String safeProductName = sanitizeMarkdownValue(
                        product.getName() != null ? product.getName() : (en ? "Product" : "Sản phẩm"));
                String formattedPrice = formatPrice(chatId, product.getPrice());

                StringBuilder textBuilder = new StringBuilder();
                textBuilder.append(productEmoji).append(" **").append(safeProductName).append("**\n\n");
                textBuilder.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_STOCK))
                        .append(en ? " **In Stock:** " : " **Số lượng còn lại:** ")
                        .append(availableStock).append(en ? " items\n" : " sản phẩm\n");
                textBuilder.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE))
                        .append(en ? " **Price:** " : " **Giá:** ").append(formattedPrice);

                com.botshop.voucher.service.VoucherService.FlashSaleOffer flashOffer = resolveFlashSalePreview(product, chatId);
                if (flashOffer != null) {
                    textBuilder.append("\n\n🔥 **FLASH SALE:** ").append(flashOffer.formatDiscountSummary())
                            .append(en ? " _(auto-applied)_" : " _(tự động áp dụng)_");
                    if (flashOffer.meetsMinOrder() && flashOffer.discountAmount().signum() > 0) {
                        textBuilder.append(en ? "\n⚡ **Sale price (1 item):** **" : "\n⚡ **Giá ưu đãi (1 sp):** **")
                                .append(formatPrice(chatId, flashOffer.finalTotal()))
                                .append(en ? "** _(save " : "** _(tiết kiệm ")
                                .append(formatPrice(chatId, flashOffer.discountAmount()))
                                .append(")_");
                    } else if (!flashOffer.meetsMinOrder() && flashOffer.minOrderAmount() != null) {
                        textBuilder.append(en ? "\n📌 _Applies to orders from " : "\n📌 _Áp dụng cho đơn từ ")
                                .append(formatPrice(chatId, flashOffer.minOrderAmount()))
                                .append("_");
                    }
                    String remTime = flashOffer.formatRemainingTime();
                    if (remTime != null || flashOffer.remainingQuantity() != null) {
                        textBuilder.append("\n⏳ ");
                        if (remTime != null) {
                            textBuilder.append(en ? "Time left: **" : "Còn lại: **").append(remTime).append("**");
                        }
                        if (flashOffer.remainingQuantity() != null) {
                            if (remTime != null) textBuilder.append(" • ");
                            textBuilder.append(en ? "**" + flashOffer.remainingQuantity() + " left**" : "Còn **" + flashOffer.remainingQuantity() + " suất**");
                        }
                    }
                }

                String text = textBuilder.toString();

                InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
                List<List<InlineKeyboardButton>> rowsInline = new ArrayList<>();

                // Nút Mua ngay
                List<InlineKeyboardButton> buyRow = new ArrayList<>();
                String buyBaseLabel = en ? "Buy Now" : "Mua ngay";
                com.botshop.bot.CustomInlineKeyboardButton buyBtn = MenuBuilder.emojiButton(
                        flashOffer != null ? buyBaseLabel + " (" + flashOffer.formatShortBadge() + ")" : buyBaseLabel,
                        "BUY_" + product.getId(),
                        MenuBuilder.EMOJI_BUY);
                if (flashOffer != null) {
                    buyBtn.setStyle("success");
                }
                buyRow.add(buyBtn);
                rowsInline.add(buyRow);

                // Nếu là sản phẩm mời Email QuangTruc (ChatGPT Business) -> hiển thị thêm nút Gia hạn 1/3/6 tháng
                if (isQuangTrucProduct(product)) {
                    InlineKeyboardButton renewBtn = new InlineKeyboardButton();
                    renewBtn.setText(en ? "🔄 Renew Existing Plan (1/3/6 months)" : "🔄 Gia hạn gói đã mua (1/3/6 tháng)");
                    renewBtn.setCallbackData(QuangTrucRenewalBotHandler.RENEW_START_PREFIX + product.getId());
                    rowsInline.add(List.of(renewBtn));
                }

                // Hàng điều hướng: Nút Làm mới + Nút Quay lại
                List<InlineKeyboardButton> navRow = new ArrayList<>();
                navRow.add(MenuBuilder.buildRefreshButton("PR_" + product.getId(), en));

                String backCallback = product.getCategory() != null
                        ? "C_" + product.getCategory().getId()
                        : "MENU";
                navRow.add(MenuBuilder.buildBackButton(en ? "Back" : "Quay lại", backCallback));
                rowsInline.add(navRow);
                markupInline.setKeyboard(rowsInline);

                messageSender.editMessage(sender, chatId, messageId, text, markupInline);
                if (sessionService != null) {
                    sessionService.trackBrowseMessage(chatId, (int) messageId);
                }
            }
        }
    }

    public void handleBuyProduct(AbsSender sender, long chatId, String callData) {
        handleBuyProduct(sender, chatId, null, callData);
    }

    public void handleBuyProduct(AbsSender sender, long chatId, Long editMessageId, String callData) {
        Long productId = Long.parseLong(callData.substring(4));
        Product product = productRepository.findById(productId).orElse(null);
        int availableStock = product != null ? productService.getAvailableStock(product) : 0;

        boolean en = isEn(chatId);
        if (product == null || availableStock <= 0) {
            int reservedCount = product != null ? productService.getReservedStock(product) : 0;
            if (product != null && reservedCount > 0) {
                String remainingTime = productService.getPendingRemainingTimeStr(productId);
                String msg = en
                        ? "⏳ **ITEM CURRENTLY RESERVED!**\n\n"
                                + "- **" + reservedCount + " item(s)** are currently held by another customer pending payment.\n"
                                + "- Remaining hold time: **" + remainingTime + "**.\n\n"
                                + "👉 Please check back in **" + remainingTime + "**!"
                        : "⏳ **SẢN PHẨM ĐANG ĐƯỢC GIỮ CHỖ THANH TOÁN!**\n\n"
                                + "- Hiện tại **" + reservedCount
                                + " sản phẩm** đang được khách hàng khác đặt mua và chờ quét mã chuyển khoản.\n"
                                + "- Thời gian giữ chỗ còn lại: **" + remainingTime + "**.\n\n"
                                + "👉 Nếu người mua không hoàn tất chuyển khoản trong thời gian trên, sản phẩm sẽ **tự động mở bán lại**. Bạn vui lòng quay lại kiểm tra sau **"
                                + remainingTime + "** nhé!";
                messageSender.sendMessageToUser(sender, chatId, msg);
                return;
            }
            messageSender.sendMessageToUser(sender, chatId,
                    MenuBuilder.emojiTag(MenuBuilder.EMOJI_CANCEL)
                            + (en
                                    ? " **OUT OF STOCK!**\n\nThis product is currently sold out. Please check back soon!"
                                    : " **SẢN PHẨM HIỆN ĐÃ HẾT HÀNG!**\n\nSản phẩm này trong kho đã được bán hết. Vui lòng quay lại sau khi shop nhập thêm hàng nhé!"));
            return;
        }

        UserSession session = sessionService.getSession(chatId);
        session.setState(SessionState.AWAITING_QUANTITY);
        session.setProductId(productId);
        session.setQuantity(null);
        session.setVoucherCode(null);
        session.setInviteEmails(null);
        session.setCheckoutNonce(null);
        sessionService.updateSession(chatId, session);

        String productEmoji = com.botshop.bot.BotEmojiUtil.resolveProductMessageEmoji(product, "📦");
        String safeName = sanitizeMarkdownValue(product.getName() != null ? product.getName() : (en ? "Product" : "Sản phẩm"));
        String priceText = formatPrice(chatId, product.getPrice());

        StringBuilder sb = new StringBuilder();
        sb.append(productEmoji).append(" **").append(safeName).append("**\n\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_STOCK))
                .append(en ? " ┌ In Stock: **" : " ┌ Còn lại: **").append(availableStock).append("**\n");
        sb.append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_PRICE))
                .append(en ? " └ Price: **" : " └ Giá: **").append(priceText)
                .append(en ? "** / unit\n" : "** / tài khoản\n");
        com.botshop.voucher.service.VoucherService.FlashSaleOffer flashOffer = resolveFlashSalePreview(product, chatId);
        if (flashOffer != null) {
            sb.append("\n🔥 **FLASH SALE:** ").append(flashOffer.formatDiscountSummary());
            String remTime = flashOffer.formatRemainingTime();
            if (remTime != null) {
                sb.append(en ? " • Left: **" : " • Còn **").append(remTime).append("**");
            }
            sb.append(en ? " _(auto-applied at checkout)_\n" : " _(tự động áp dụng khi thanh toán)_\n");
        }
        if (product.getDescription() != null && !product.getDescription().isBlank()) {
            String desc = com.botshop.bot.BotEmojiUtil.formatRichDescription(product.getDescription(), 1500);
            if (!desc.isEmpty()) {
                sb.append("\n").append(MenuBuilder.emojiTag(MenuBuilder.EMOJI_DESCRIPTION))
                        .append(en ? " **Description:**\n" : " **Mô tả:**\n")
                        .append(desc).append("\n");
            }
        }
        sb.append(en
                ? "\n💡 _Tap a quantity below or type the number of items you want to buy._"
                : "\n💡 _Nhấn các nút bên dưới hoặc nhắn số lượng bạn muốn mua._");

        InlineKeyboardMarkup markupInline = buildQuickQuantityKeyboard(productId, availableStock, en);

        if (editMessageId != null) {
            messageSender.editMessage(sender, chatId, editMessageId, sb.toString(), markupInline);
            sessionService.trackBrowseMessage(chatId, editMessageId.intValue());
            return;
        }

        deletePreviousBrowseMessage(sender, chatId);

        org.telegram.telegrambots.meta.api.methods.send.SendMessage message = new org.telegram.telegrambots.meta.api.methods.send.SendMessage();
        message.setChatId(String.valueOf(chatId));
        message.setText(sb.toString());
        message.setParseMode("Markdown");
        message.setReplyMarkup(markupInline);
        org.telegram.telegrambots.meta.api.objects.Message sent = null;
        try {
            sent = sender.execute(message);
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e) {
            message.setParseMode(null);
            try {
                sent = sender.execute(message);
            } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException e2) {
                System.err.println("Lỗi gửi tin nhắn: " + e2.getMessage());
            }
        }
        if (sent != null && sent.getMessageId() != null) {
            sessionService.trackBrowseMessage(chatId, sent.getMessageId());
        }
    }

    public InlineKeyboardMarkup buildQuickQuantityKeyboard(Long productId, int availableStock) {
        return buildQuickQuantityKeyboard(productId, availableStock, false);
    }

    public InlineKeyboardMarkup buildQuickQuantityKeyboard(Long productId, int availableStock, boolean en) {
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();

        List<InlineKeyboardButton> row1 = new ArrayList<>();
        for (int qty : new int[] { 1, 2, 3 }) {
            if (qty <= availableStock) {
                InlineKeyboardButton btn = new InlineKeyboardButton();
                btn.setText(String.valueOf(qty));
                btn.setCallbackData(QTY_SELECT_PREFIX + productId + "_" + qty);
                row1.add(btn);
            }
        }
        if (!row1.isEmpty()) {
            rows.add(row1);
        }

        List<InlineKeyboardButton> row2 = new ArrayList<>();
        for (int qty : new int[] { 5, 10 }) {
            if (qty <= availableStock) {
                InlineKeyboardButton btn = new InlineKeyboardButton();
                btn.setText(String.valueOf(qty));
                btn.setCallbackData(QTY_SELECT_PREFIX + productId + "_" + qty);
                row2.add(btn);
            }
        }
        if (!row2.isEmpty()) {
            rows.add(row2);
        }

        rows.add(List.of(MenuBuilder.emojiButton(
                en ? "Enter custom quantity" : "Nhập số khác", QTY_CUSTOM_PREFIX + productId, MenuBuilder.EMOJI_DESCRIPTION)));

        rows.add(List.of(
                MenuBuilder.buildBackButton(en ? "Back" : "Quay lại", "P_" + productId),
                MenuBuilder.emojiButton(en ? "Close" : "Đóng", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL)));

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(rows);
        return markup;
    }

    public void handleCustomQuantityPrompt(AbsSender sender, long chatId, String callData) {
        handleCustomQuantityPrompt(sender, chatId, null, callData);
    }

    public void handleCustomQuantityPrompt(AbsSender sender, long chatId, Long editMessageId, String callData) {
        boolean en = isEn(chatId);
        Long productId = Long.parseLong(callData.substring(QTY_CUSTOM_PREFIX.length()));
        Product product = productRepository.findById(productId).orElse(null);
        int availableStock = product != null ? productService.getAvailableStock(product) : 0;
        if (product == null || availableStock <= 0) {
            messageSender.sendMessageToUser(sender, chatId,
                    MenuBuilder.emojiTag(MenuBuilder.EMOJI_CANCEL)
                            + (en ? " **OUT OF STOCK!**" : " **SẢN PHẨM HIỆN ĐÃ HẾT HÀNG!**"));
            return;
        }

        int maxAllowed = "EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode())
                ? Math.min(availableStock, isQuangTrucProduct(product) ? com.botshop.supplier.client.QuangTrucApiClient.MAX_EMAILS_PER_ORDER : 100)
                : availableStock;

        UserSession session = sessionService.getSession(chatId);
        session.setState(SessionState.AWAITING_QUANTITY);
        session.setProductId(productId);
        session.setQuantity(null);
        session.setVoucherCode(null);
        session.setInviteEmails(null);
        session.setCheckoutNonce(null);
        sessionService.updateSession(chatId, session);

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(List.of(List.of(
                MenuBuilder.emojiButton(en ? "Cancel" : "Hủy", "PAY_CANCEL", MenuBuilder.EMOJI_CANCEL))));
        String promptText = MenuBuilder.emojiTag(MenuBuilder.EMOJI_DESCRIPTION)
                + (en
                        ? " Please type the quantity you want to buy *(max " + maxAllowed + ", e.g. 4)*:"
                        : " Vui lòng nhắn số lượng bạn muốn mua *(tối đa " + maxAllowed + ", ví dụ: 4)*:");
        if (editMessageId != null) {
            messageSender.editMessage(sender, chatId, editMessageId, promptText, markup);
            sessionService.trackBrowseMessage(chatId, editMessageId.intValue());
        } else {
            Integer sentId = messageSender.sendMessageWithMarkup(sender, chatId, promptText, markup);
            sessionService.trackBrowseMessage(chatId, sentId);
        }
    }

    private com.botshop.voucher.service.VoucherService.FlashSaleOffer resolveFlashSalePreview(Product product, long chatId) {
        if (voucherService == null || product == null || product.getId() == null || product.getPrice() == null) {
            return null;
        }
        try {
            return voucherService.findActiveFlashSalePreviewForProduct(product.getId(), chatId, product.getPrice())
                    .orElse(null);
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean isQuangTrucProduct(Product product) {
        if (product == null || !"EXTERNAL_API".equalsIgnoreCase(product.getDeliveryMode())
                || product.getSupplierId() == null || supplierConfigRepository == null) {
            return false;
        }
        return supplierConfigRepository.findById(product.getSupplierId())
                .map(cfg -> com.botshop.supplier.client.QuangTrucApiClient.PROVIDER_TYPE.equalsIgnoreCase(cfg.getProviderType()))
                .orElse(false);
    }
}
