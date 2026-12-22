package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.CareLifecycleDtos.NotificationResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.NotificationsPageResponse;
import br.com.buscavet.domain.model.NotificationType;
import br.com.buscavet.domain.model.UserNotification;
import br.com.buscavet.domain.repository.UserNotificationRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;

import java.time.Instant;
import java.util.List;

@ApplicationScoped
public class UserNotificationService {
    private static final long DEDUP_WINDOW_SECONDS = 20L;

    private final UserNotificationRepository notificationRepository;

    @Inject
    public UserNotificationService(UserNotificationRepository notificationRepository) {
        this.notificationRepository = notificationRepository;
    }

    @Transactional
    public void notify(Long recipientAccountId, NotificationType type, Long referenceRequestId, String title, String message) {
        if (recipientAccountId == null || type == null) {
            return;
        }
        Instant now = Instant.now();
        // Deduplicate rapid repeated unread notifications of same type & request (e.g., rapid chat or GPS pings)
        if (notificationRepository.existsRecentUnread(recipientAccountId, type, referenceRequestId, now.minusSeconds(DEDUP_WINDOW_SECONDS))) {
            return;
        }
        notificationRepository.save(new UserNotification(
                null,
                recipientAccountId,
                type,
                referenceRequestId,
                truncate(title, 160),
                truncate(message, 500),
                false,
                null,
                now
        ));
    }

    public NotificationsPageResponse listForAccount(Long accountId, boolean unreadOnly, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 50));
        List<NotificationResponse> items = notificationRepository.findByRecipient(accountId, unreadOnly, safePage, safeSize)
                .stream()
                .map(NotificationResponse::fromDomain)
                .toList();
        long unreadCount = notificationRepository.countUnreadByRecipient(accountId);
        return new NotificationsPageResponse(items, unreadCount, safePage, safeSize);
    }

    @Transactional
    public NotificationResponse markRead(Long accountId, long notificationId) {
        UserNotification existing = notificationRepository.findByIdAndRecipient(notificationId, accountId)
                .orElseThrow(() -> new NotFoundException("Notificação não encontrada"));
        if (existing.read()) {
            return NotificationResponse.fromDomain(existing);
        }
        UserNotification updated = notificationRepository.save(new UserNotification(
                existing.id(),
                existing.recipientAccountId(),
                existing.type(),
                existing.referenceRequestId(),
                existing.title(),
                existing.message(),
                true,
                Instant.now(),
                existing.createdAt()
        ));
        return NotificationResponse.fromDomain(updated);
    }

    @Transactional
    public int markAllRead(Long accountId) {
        return notificationRepository.markAllReadByRecipient(accountId, Instant.now());
    }

    @Transactional
    public int markReadForRequest(Long accountId, NotificationType type, Long referenceRequestId) {
        if (accountId == null || type == null || referenceRequestId == null) {
            return 0;
        }
        return notificationRepository.markReadByRecipientAndTypeAndRequest(accountId, type, referenceRequestId, Instant.now());
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        String trimmed = s.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }
}
