package br.com.buscavet.domain.model.templates;

import br.com.buscavet.domain.model.enums.NotificationType;

import java.time.Instant;

public record UserNotification(
        Long id,
        Long recipientAccountId,
        NotificationType type,
        Long referenceRequestId,
        String title,
        String message,
        boolean read,
        Instant readAt,
        Instant createdAt
) {}
