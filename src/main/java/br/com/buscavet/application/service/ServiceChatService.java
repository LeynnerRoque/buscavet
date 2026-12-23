package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.CareLifecycleDtos.ChatMessageResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ChatMessagesPageResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.SendChatMessageRequest;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.enums.NotificationType;
import br.com.buscavet.domain.model.templates.ServiceChatMessage;
import br.com.buscavet.domain.model.templates.ServiceRequestItem;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.model.templates.VetProfile;
import br.com.buscavet.domain.repository.ServiceChatRepository;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.core.Response;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class ServiceChatService {
    private static final int MAX_MESSAGE_LENGTH = 1000;
    private static final int MAX_MESSAGES_PER_MINUTE = 25;
    private static final long RATE_WINDOW_MS = 60_000L;

    private final ConcurrentHashMap<Long, Deque<Long>> rateBuckets = new ConcurrentHashMap<>();

    private final ServiceChatRepository chatRepository;
    private final ServiceRequestRepository requestRepository;
    private final VetProfileRepository vetProfileRepository;
    private final VetAccountRepository accountRepository;
    private final UserNotificationService notificationService;

    @Inject
    public ServiceChatService(
            ServiceChatRepository chatRepository,
            ServiceRequestRepository requestRepository,
            VetProfileRepository vetProfileRepository,
            VetAccountRepository accountRepository,
            UserNotificationService notificationService) {
        this.chatRepository = chatRepository;
        this.requestRepository = requestRepository;
        this.vetProfileRepository = vetProfileRepository;
        this.accountRepository = accountRepository;
        this.notificationService = notificationService;
    }

    public ChatMessagesPageResponse listMessages(Long viewerAccountId, long requestId, Long afterId, int limit) {
        ServiceRequestItem req = requireAuthorizedParticipant(viewerAccountId, requestId);
        if (!req.hasConfirmedVetAcceptance()) {
            throw new BadRequestException("O chat é habilitado somente após a aceitação do chamado por um veterinário.");
        }
        List<ChatMessageResponse> messages = chatRepository.findByRequestId(requestId, afterId, limit)
                .stream()
                .map(m -> ChatMessageResponse.fromDomain(m, viewerAccountId))
                .toList();
        long unread = chatRepository.countUnreadForRecipient(requestId, viewerAccountId);
        return new ChatMessagesPageResponse(requestId, req.hasActiveChat(), unread, messages);
    }

    @Transactional
    public ChatMessageResponse sendMessage(Long senderAccountId, long requestId, SendChatMessageRequest payload) {
        ServiceRequestItem req = requireAuthorizedParticipant(senderAccountId, requestId);
        if (!req.hasActiveChat()) {
            throw new BadRequestException("O envio de mensagens está disponível apenas para atendimentos aceitos, agendados ou em andamento.");
        }
        enforceRateLimit(senderAccountId);

        String content = sanitizeContent(payload != null ? payload.content() : null);
        Long vetAccountId = resolveVetAccountId(req);
        boolean senderIsVet = vetAccountId != null && vetAccountId.equals(senderAccountId);
        String senderRole = senderIsVet ? AccountRole.VETERINARIAN.name() : AccountRole.TUTOR.name();

        VetAccount senderAccount = accountRepository.findById(senderAccountId).orElse(null);
        String senderName = senderAccount != null
                ? senderAccount.fullName()
                : (senderIsVet ? "Veterinário" : req.tutorName());

        Instant now = Instant.now();
        ServiceChatMessage saved = chatRepository.save(new ServiceChatMessage(
                null,
                requestId,
                senderAccountId,
                senderRole,
                senderName,
                content,
                false,
                null,
                now
        ));

        Long recipientAccountId = senderIsVet ? req.tutorAccountId() : vetAccountId;
        if (recipientAccountId != null && !recipientAccountId.equals(senderAccountId)) {
            // Privacy/LGPD: never expose private message body inside notification payloads;
            // identify only the sender, appointment id, and pet context.
            String petContext = req.petName() != null && !req.petName().isBlank()
                    ? " (" + req.petName().trim() + ")"
                    : "";
            notificationService.notify(
                    recipientAccountId,
                    NotificationType.CHAT_MESSAGE,
                    requestId,
                    "Nova mensagem de " + senderName,
                    "Você recebeu uma nova mensagem no atendimento #" + requestId + petContext + "."
            );
        }

        return ChatMessageResponse.fromDomain(saved, senderAccountId);
    }

    @Transactional
    public int markRead(Long viewerAccountId, long requestId) {
        ServiceRequestItem req = requireAuthorizedParticipant(viewerAccountId, requestId);
        if (!req.hasConfirmedVetAcceptance()) {
            return 0;
        }
        int marked = chatRepository.markReadForRecipient(requestId, viewerAccountId, Instant.now());
        notificationService.markReadForRequest(viewerAccountId, NotificationType.CHAT_MESSAGE, requestId);
        return marked;
    }

    public long countUnread(long requestId, Long viewerAccountId) {
        return chatRepository.countUnreadForRecipient(requestId, viewerAccountId);
    }

    public java.util.Optional<ServiceChatMessage> findLatestMessage(long requestId) {
        return chatRepository.findLatestMessage(requestId);
    }

    private ServiceRequestItem requireAuthorizedParticipant(Long accountId, long requestId) {
        if (accountId == null) {
            throw new ForbiddenException("Sessão autenticada obrigatória para acessar esta conversa.");
        }
        ServiceRequestItem req = requestRepository.findRequestById(requestId)
                .orElseThrow(() -> new NotFoundException("Atendimento não encontrado."));
        Long vetAccountId = resolveVetAccountId(req);
        boolean isTutor = req.tutorAccountId() != null && req.tutorAccountId().equals(accountId);
        boolean isVet = vetAccountId != null && vetAccountId.equals(accountId);
        if (!isTutor && !isVet) {
            throw new ForbiddenException("Apenas o tutor e o veterinário participantes podem acessar esta conversa.");
        }
        return req;
    }

    private Long resolveVetAccountId(ServiceRequestItem req) {
        if (req.vetAccountId() != null) return req.vetAccountId();
        return vetProfileRepository.findProfileById(req.vetProfileId()).map(VetProfile::accountId).orElse(null);
    }

    private static String sanitizeContent(String raw) {
        if (raw == null) {
            throw new BadRequestException("A mensagem não pode estar vazia.");
        }
        String cleaned = raw.replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").trim();
        if (cleaned.isBlank()) {
            throw new BadRequestException("A mensagem não pode estar vazia.");
        }
        if (cleaned.length() > MAX_MESSAGE_LENGTH) {
            throw new BadRequestException("A mensagem pode ter no máximo " + MAX_MESSAGE_LENGTH + " caracteres.");
        }
        return cleaned;
    }

    private void enforceRateLimit(Long accountId) {
        long now = System.currentTimeMillis();
        Deque<Long> window = rateBuckets.computeIfAbsent(accountId, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && now - window.peekFirst() > RATE_WINDOW_MS) {
                window.pollFirst();
            }
            if (window.size() >= MAX_MESSAGES_PER_MINUTE) {
                throw new ClientErrorException("Muitas mensagens enviadas em sequência. Aguarde alguns segundos.", Response.Status.TOO_MANY_REQUESTS);
            }
            window.addLast(now);
        }
    }
}
