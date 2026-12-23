package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.ServiceChatMessage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ServiceChatRepository {
    List<ServiceChatMessage> findByRequestId(Long requestId, Long afterId, int limit);
    Optional<ServiceChatMessage> findLatestMessage(Long requestId);
    long countUnreadForRecipient(Long requestId, Long recipientAccountId);
    int markReadForRecipient(Long requestId, Long recipientAccountId, Instant readAt);
    ServiceChatMessage save(ServiceChatMessage message);
}
