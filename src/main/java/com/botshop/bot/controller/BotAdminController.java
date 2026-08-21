package com.botshop.bot.controller;

import com.botshop.bot.dto.BotConfigDto;
import com.botshop.bot.dto.BotConfigSaveRequest;
import com.botshop.bot.dto.ConnectBotRequest;
import com.botshop.bot.dto.DisconnectBotRequest;
import com.botshop.bot.dto.SetupStatusDto;
import com.botshop.bot.service.BotConfigService;
import com.botshop.common.annotation.ApiMessage;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@RestController
@RequestMapping("/api/v1/admin/bot-config")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ADMIN') or hasRole('ADMIN')")
public class BotAdminController {

    private final BotConfigService botConfigService;

    @GetMapping
    @ApiMessage("Get active bot configuration")
    public ResponseEntity<BotConfigDto> getActiveConfig() {
        return ResponseEntity.ok(botConfigService.getActiveConfig());
    }

    @PostMapping("/connect")
    @ApiMessage("Connect Telegram bot")
    public ResponseEntity<BotConfigDto> connectBot(
            @Valid @RequestBody ConnectBotRequest request,
            Principal principal) {
        BotConfigDto result = botConfigService.connectBot(request, principal.getName());
        return ResponseEntity.ok(result);
    }

    @PutMapping
    @ApiMessage("Update bot configuration")
    public ResponseEntity<BotConfigDto> updateConfig(
            @Valid @RequestBody BotConfigSaveRequest request,
            Principal principal) {
        BotConfigDto result = botConfigService.updateConfig(request, principal.getName());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/disconnect")
    @ApiMessage("Disconnect Telegram bot")
    public ResponseEntity<Void> disconnectBot(
            @Valid @RequestBody DisconnectBotRequest request,
            Principal principal) {
        botConfigService.disconnectBot(request, principal.getName());
        return ResponseEntity.ok().build();
    }

    @GetMapping("/setup-status")
    @ApiMessage("Get setup status")
    public ResponseEntity<SetupStatusDto> getSetupStatus() {
        return ResponseEntity.ok(botConfigService.getSetupStatus());
    }
}

