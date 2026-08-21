package com.botshop.bot.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SetupStatusDto {
    private boolean botConnected;
    private boolean productsCreated;
    private boolean paymentConfigured;
    private String botUsername;
}
