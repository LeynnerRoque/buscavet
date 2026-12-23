package br.com.buscavet.domain.model.templates;

import java.time.Instant;

public record ServiceChatMessage(
        Long id,
        Long requestId,
        Long senderAccountId,
        String senderRole,
        String senderName,
        String content,
        boolean readByRecipient,
        Instant readAt,
        Instant createdAt
) {}
