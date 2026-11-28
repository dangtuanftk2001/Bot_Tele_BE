package com.botshop.bot;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/broadcast")
public class BroadcastController {

    private final BroadcastService broadcastService;

    public BroadcastController(BroadcastService broadcastService) {
        this.broadcastService = broadcastService;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<?> sendBroadcast(@RequestBody BroadcastRequest request) {
        if (request.getMessage() == null || request.getMessage().trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Nội dung thông báo không được để trống"));
        }

        // Chạy ngầm
        broadcastService.sendBroadcast(
                request.getMessage(),
                request.getImageUrl(),
                request.getProductId(),
                request.getButtonText());
        
        return ResponseEntity.ok(Map.of("message", "Đã khởi chạy tiến trình phát sóng thông báo!"));
    }
}
