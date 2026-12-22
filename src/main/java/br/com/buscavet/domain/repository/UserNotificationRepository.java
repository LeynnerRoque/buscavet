package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.NotificationType;
import br.com.buscavet.domain.model.UserNotification;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserNotificationRepository {
    List<UserNotification> findByRecipient(Long recipientAccountId, boolean unreadOnly, int page, int size);
    long countUnreadByRecipient(Long recipientAccountId);
    Optional<UserNotification> findByIdAndRecipient(Long id, Long recipientAccountId);
    boolean existsRecentUnread(Long recipientAccountId, NotificationType type, Long referenceRequestId, Instant since);
    int markAllReadByRecipient(Long recipientAccountId, Instant readAt);
    int markReadByRecipientAndTypeAndRequest(Long recipientAccountId, NotificationType type, Long referenceRequestId, Instant readAt);
    UserNotification save(UserNotification notification);
}
