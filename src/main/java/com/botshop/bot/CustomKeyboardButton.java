package com.botshop.bot;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.Setter;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardButton;

/**
 * Nút ReplyKeyboard mở rộng thêm 2 field của Bot API 9.4 (style, icon_custom_emoji_id)
 * để đồng bộ hoàn toàn bàn phím nhanh bên dưới với các nút inline bên trên.
 */
@Getter
@Setter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class CustomKeyboardButton extends KeyboardButton {

    /** "success" = xanh lá, "danger" = đỏ, "primary" = xanh dương. Null = màu mặc định. */
    @JsonProperty("style")
    private String style;

    /** ID của custom emoji hiển thị trước text của nút. */
    @JsonProperty("icon_custom_emoji_id")
    private String iconCustomEmojiId;

    public CustomKeyboardButton() {
        super();
    }

    public CustomKeyboardButton(String text) {
        super(text);
    }
}
