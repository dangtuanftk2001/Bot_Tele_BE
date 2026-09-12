package com.botshop.bot;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.Setter;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;

/**
 * Nút inline có thêm 2 field của Bot API 9.4 mà thư viện telegrambots 6.9.7.1 chưa định nghĩa.
 *
 * <p>Jackson serialize theo kiểu runtime (InlineKeyboardMarkup.keyboard khai báo phần tử kiểu
 * InlineKeyboardButton, không final, không có @JsonSerialize(as=...)), nên 2 field này vẫn được
 * đẩy vào JSON gửi lên Telegram.</p>
 *
 * <p>KHÔNG nâng telegrambots lên 9.x/10.x vì bản mới đã xoá TelegramLongPollingBot và AbsSender —
 * toàn bộ handler trong dự án đang dựa vào 2 class đó. Artifact telegrambots-spring-boot-starter
 * cũng chỉ phát hành tới 6.9.7.1.</p>
 */
@Getter
@Setter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class CustomInlineKeyboardButton extends InlineKeyboardButton {

    /** "success" = xanh lá, "danger" = đỏ, "primary" = xanh dương. Null = màu mặc định. */
    @JsonProperty("style")
    private String style;

    /** ID của custom emoji hiển thị trước text của nút. */
    @JsonProperty("icon_custom_emoji_id")
    private String iconCustomEmojiId;

    public CustomInlineKeyboardButton() {
        super();
    }
}
