package com.botshop.notification.service;

import com.botshop.notification.dto.AppNotificationDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Slf4j
@Service
public class NotificationSseService {

    // Thời gian timeout cho SSE connection (30 phút)
    private static final Long SSE_TIMEOUT = 30 * 60 * 1000L;

    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();

    public SseEmitter subscribe(Long userId) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT);

        emitters.add(emitter);
        log.info("Admin user [{}] connected to SSE notifications. Total active connections: {}", userId, emitters.size());

        // Gửi event init ban đầu để xác nhận kết nối thành công
        try {
            emitter.send(SseEmitter.event()
                    .name("INIT")
                    .data("Connected successfully to Real-time Notification Stream"));
        } catch (IOException e) {
            emitters.remove(emitter);
        }

        emitter.onCompletion(() -> {
            emitters.remove(emitter);
            log.debug("SSE connection completed for user [{}]. Active: {}", userId, emitters.size());
        });

        emitter.onTimeout(() -> {
            emitter.complete();
            emitters.remove(emitter);
            log.debug("SSE connection timed out for user [{}]. Active: {}", userId, emitters.size());
        });

        emitter.onError(e -> {
            emitter.complete();
            emitters.remove(emitter);
            log.debug("SSE connection error for user [{}]: {}", userId, e.getMessage());
        });

        return emitter;
    }

    public void broadcast(AppNotificationDto notification) {
        if (emitters.isEmpty()) {
            return;
        }

        List<SseEmitter> deadEmitters = new CopyOnWriteArrayList<>();

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name("NOTIFICATION")
                        .data(notification));
            } catch (Exception e) {
                deadEmitters.add(emitter);
            }
        }

        emitters.removeAll(deadEmitters);
    }
}
