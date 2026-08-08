package com.botshop.bot;

import org.springframework.stereotype.Service;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class BotSessionService {
    private final ConcurrentHashMap<Long, UserSession> sessions = new ConcurrentHashMap<>();

    public UserSession getSession(Long chatId) {
        return sessions.computeIfAbsent(chatId, k -> new UserSession());
    }

    public void updateSession(Long chatId, UserSession session) {
        session.setLastUpdatedAt(java.time.LocalDateTime.now());
        sessions.put(chatId, session);
    }

    public void clearSession(Long chatId) {
        sessions.remove(chatId);
    }
}
