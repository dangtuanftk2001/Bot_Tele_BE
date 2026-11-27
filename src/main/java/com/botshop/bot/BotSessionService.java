package com.botshop.bot;

import org.springframework.stereotype.Service;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class BotSessionService {
    private final ConcurrentHashMap<Long, UserSession> sessions = new ConcurrentHashMap<>();
    // Lưu ID tin nhắn duyệt danh mục / sản phẩm tạm thời gần nhất để dọn khi mở lại Danh mục.
    // Tách riêng khỏi sessions để không bị mất khi clearSession() được gọi trước sendMenu().
    private final ConcurrentHashMap<Long, Integer> activeBrowseMessageIds = new ConcurrentHashMap<>();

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

    public void trackBrowseMessage(Long chatId, Integer messageId) {
        if (chatId != null && messageId != null) {
            activeBrowseMessageIds.put(chatId, messageId);
        }
    }

    public Integer consumeBrowseMessage(Long chatId) {
        return chatId != null ? activeBrowseMessageIds.remove(chatId) : null;
    }

    public boolean isTrackedBrowseMessage(Long chatId, Long messageId) {
        if (chatId == null || messageId == null) {
            return false;
        }
        Integer tracked = activeBrowseMessageIds.get(chatId);
        return tracked != null && tracked.longValue() == messageId;
    }

    public void untrackBrowseMessageIfMatches(Long chatId, Long messageId) {
        if (chatId != null && messageId != null) {
            activeBrowseMessageIds.remove(chatId, messageId.intValue());
        }
    }
}
