package com.botshop.bot.controller;

import com.botshop.bot.dto.BotConfigDto;
import com.botshop.bot.dto.BotConfigSaveRequest;
import com.botshop.bot.dto.ConnectBotRequest;
import com.botshop.bot.dto.DisconnectBotRequest;
import com.botshop.bot.dto.MenuMessagesRequest;
import com.botshop.bot.dto.SetupStatusDto;
import com.botshop.bot.dto.WelcomeMessageRequest;
import com.botshop.bot.service.BotConfigService;
import com.botshop.common.annotation.ApiMessage;
import com.botshop.order.service.RenewalReminderService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@RestController
@RequestMapping("/api/v1/admin/bot-config")
@PreAuthorize("hasAuthority('ADMIN') or hasRole('ADMIN')")
public class BotAdminController {

    private final BotConfigService botConfigService;
    private final RenewalReminderService renewalReminderService;

    public BotAdminController(BotConfigService botConfigService) {
        this(botConfigService, null);
    }

    @Autowired
    public BotAdminController(BotConfigService botConfigService,
                              @Autowired(required = false) RenewalReminderService renewalReminderService) {
        this.botConfigService = botConfigService;
        this.renewalReminderService = renewalReminderService;
    }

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

    @PutMapping("/messages/welcome")
    @ApiMessage("Update bot welcome message")
    public ResponseEntity<BotConfigDto> updateWelcomeMessage(
            @Valid @RequestBody WelcomeMessageRequest request,
            Principal principal) {
        BotConfigDto result = botConfigService.updateWelcomeMessage(request, principal.getName());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/messages/welcome/test")
    @ApiMessage("Send welcome message draft to admin chat")
    public ResponseEntity<Void> testWelcomeMessage(@Valid @RequestBody WelcomeMessageRequest request) {
        botConfigService.sendWelcomePreview(request.getWelcomeMessage());
        return ResponseEntity.ok().build();
    }

    @PutMapping("/messages/menu")
    @ApiMessage("Update bot menu messages")
    public ResponseEntity<BotConfigDto> updateMenuMessages(
            @Valid @RequestBody MenuMessagesRequest request,
            Principal principal) {
        BotConfigDto result = botConfigService.updateMenuMessages(request, principal.getName());
        return ResponseEntity.ok(result);
    }

    @PutMapping("/notification-groups")
    @ApiMessage("Update 4 Telegram notification group chat IDs")
    public ResponseEntity<BotConfigDto> updateNotificationGroups(
            @RequestBody com.botshop.bot.dto.NotificationGroupsRequest request,
            Principal principal) {
        BotConfigDto result = botConfigService.updateNotificationGroups(request, principal.getName());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/notification-groups/test")
    @ApiMessage("Send test message to a notification group")
    public ResponseEntity<Void> testNotificationGroup(
            @Valid @RequestBody com.botshop.bot.dto.TestNotificationGroupRequest request) {
        botConfigService.sendTestNotificationToGroup(request.getChatId(), request.getGroupName());
        return ResponseEntity.ok().build();
    }

    @PostMapping("/notification-groups/scan-renewals")
    @ApiMessage("Scan expiring seats and timed orders now")
    public ResponseEntity<RenewalReminderService.ScanSummary> scanRenewalsNow() {
        if (renewalReminderService == null) {
            return ResponseEntity.ok(new RenewalReminderService.ScanSummary(
                    0, 0, 0, "Dịch vụ quét gia hạn chưa được kích hoạt."));
        }
        return ResponseEntity.ok(renewalReminderService.scanAndNotify(true));
    }

    @GetMapping("/setup-status")
    @ApiMessage("Get setup status")
    public ResponseEntity<SetupStatusDto> getSetupStatus() {
        return ResponseEntity.ok(botConfigService.getSetupStatus());
    }
}

