package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.CareLifecycleDtos.CreatePriceAdjustmentRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.PriceAdjustmentResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.PriceAdjustmentsResponse;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.enums.NotificationType;
import br.com.buscavet.domain.model.enums.PriceAdjustmentStatus;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import br.com.buscavet.domain.model.templates.ServiceRequestEvent;
import br.com.buscavet.domain.model.templates.ServiceRequestItem;
import br.com.buscavet.domain.model.templates.ServiceRequestPriceAdjustment;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.model.templates.VetProfile;
import br.com.buscavet.domain.repository.ServiceRequestEventRepository;
import br.com.buscavet.domain.repository.ServiceRequestPriceAdjustmentRepository;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.OptimisticLockException;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.core.Response;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class ServiceRequestPriceAdjustmentService {
    private static final BigDecimal MAX_ADJUSTMENT_AMOUNT = new BigDecimal("999999.99");
    private static final int MIN_TEXT_LENGTH = 3;
    private static final int MAX_DESCRIPTION_LENGTH = 500;
    private static final int MAX_JUSTIFICATION_LENGTH = 600;

    private final ConcurrentHashMap<Long, Object> requestLocks = new ConcurrentHashMap<>();

    private final ServiceRequestPriceAdjustmentRepository adjustmentRepository;
    private final ServiceRequestRepository requestRepository;
    private final ServiceRequestEventRepository eventRepository;
    private final VetProfileRepository vetProfileRepository;
    private final VetAccountRepository accountRepository;
    private final UserNotificationService notificationService;

    @Inject
    public ServiceRequestPriceAdjustmentService(
            ServiceRequestPriceAdjustmentRepository adjustmentRepository,
            ServiceRequestRepository requestRepository,
            ServiceRequestEventRepository eventRepository,
            VetProfileRepository vetProfileRepository,
            VetAccountRepository accountRepository,
            UserNotificationService notificationService) {
        this.adjustmentRepository = adjustmentRepository;
        this.requestRepository = requestRepository;
        this.eventRepository = eventRepository;
        this.vetProfileRepository = vetProfileRepository;
        this.accountRepository = accountRepository;
        this.notificationService = notificationService;
    }

    Object lockFor(long requestId) {
        return requestLocks.computeIfAbsent(requestId, k -> new Object());
    }

    public PriceAdjustmentsResponse listForParticipant(Long viewerAccountId, long requestId) {
        ServiceRequestItem req = requestRepository.findRequestById(requestId)
                .orElseThrow(() -> new NotFoundException("Atendimento não encontrado."));
        ensureParticipant(viewerAccountId, req);

        BigDecimal originalPrice = req.effectiveOriginalPrice();
        BigDecimal approvedTotal = adjustmentRepository.sumApprovedAmountByServiceRequestId(requestId);
        BigDecimal pendingTotal = adjustmentRepository.sumPendingAmountByServiceRequestId(requestId);
        BigDecimal currentApprovedTotal = originalPrice.add(approvedTotal).setScale(2, RoundingMode.HALF_UP);
        long pendingCount = adjustmentRepository.countPendingByServiceRequestId(requestId);

        List<PriceAdjustmentResponse> items = listResponsesForRequest(req, currentApprovedTotal);
        return new PriceAdjustmentsResponse(
                req.id(),
                originalPrice,
                approvedTotal,
                pendingTotal,
                currentApprovedTotal,
                req.finalPrice(),
                pendingCount,
                items
        );
    }

    public List<PriceAdjustmentResponse> listResponsesForRequest(ServiceRequestItem req, BigDecimal currentApprovedTotal) {
        List<ServiceRequestPriceAdjustment> list = adjustmentRepository.findByServiceRequestId(req.id());
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, String> accountNames = new HashMap<>();
        String vetProfileName = vetProfileRepository.findProfileById(req.vetProfileId())
                .map(VetProfile::nome)
                .orElse(null);

        return list.stream().map(adj -> {
            String vetName = vetProfileName != null
                    ? vetProfileName
                    : resolveAccountName(adj.requestedByVetAccountId(), accountNames, "Veterinário");
            String responderName = adj.respondedByAccountId() != null
                    ? resolveAccountName(adj.respondedByAccountId(), accountNames, req.tutorName())
                    : null;
            return PriceAdjustmentResponse.fromDomain(adj, vetName, responderName, currentApprovedTotal);
        }).toList();
    }

    @Transactional
    public PriceAdjustmentResponse requestAdjustment(Long vetAccountId, long requestId, CreatePriceAdjustmentRequest payload) {
        synchronized (lockFor(requestId)) {
            if (payload == null) {
                throw new BadRequestException("Informe valor, descrição e justificativa do acréscimo.");
            }
            ServiceRequestItem req = requestRepository.findRequestById(requestId)
                    .orElseThrow(() -> new NotFoundException("Atendimento não encontrado."));

            Long assignedVetAccountId = resolveVetAccountId(req);
            if (assignedVetAccountId == null || !assignedVetAccountId.equals(vetAccountId)) {
                throw new ForbiddenException("Apenas o veterinário responsável por este atendimento pode solicitar acréscimos.");
            }

            if (!req.status().allowsPriceAdjustments()) {
                throw new ClientErrorException(
                        "Acréscimos só podem ser solicitados enquanto o atendimento estiver aberto (aceito, agendado ou em andamento).",
                        Response.Status.CONFLICT
                );
            }

            BigDecimal amount = validateAmount(payload.amount());
            String description = validateRequiredText(payload.description(), "Descrição detalhada", MAX_DESCRIPTION_LENGTH);
            String justification = validateRequiredText(payload.justification(), "Justificativa", MAX_JUSTIFICATION_LENGTH);

            Instant now = Instant.now();
            ServiceRequestPriceAdjustment saved = adjustmentRepository.save(new ServiceRequestPriceAdjustment(
                    null,
                    req.id(),
                    vetAccountId,
                    amount,
                    description,
                    justification,
                    PriceAdjustmentStatus.PENDING,
                    now,
                    null,
                    null,
                    0L
            ));

            String vetName = vetProfileRepository.findProfileById(req.vetProfileId())
                    .map(VetProfile::nome)
                    .orElseGet(() -> accountRepository.findById(vetAccountId).map(VetAccount::fullName).orElse("Veterinário"));

            BigDecimal approvedTotal = adjustmentRepository.sumApprovedAmountByServiceRequestId(requestId);
            BigDecimal currentApprovedTotal = req.effectiveOriginalPrice().add(approvedTotal).setScale(2, RoundingMode.HALF_UP);

            recordEvent(
                    req.id(),
                    req.status(),
                    vetAccountId,
                    AccountRole.VETERINARIAN.name(),
                    vetName,
                    "Acréscimo solicitado (#" + saved.id() + "): +" + formatBrl(amount)
                            + " | Descrição: " + truncate(description, 160)
                            + " | Justificativa: " + truncate(justification, 160)
            );

            notificationService.notify(
                    req.tutorAccountId(),
                    NotificationType.PRICE_ADJUSTMENT_REQUESTED,
                    req.id(),
                    "Solicitação de acréscimo no atendimento #" + req.id(),
                    vetName + " solicitou acréscimo de " + formatBrl(amount) + " no atendimento de " + req.petName()
                            + ". Acesse os detalhes para aprovar ou recusar."
            );

            return PriceAdjustmentResponse.fromDomain(saved, vetName, null, currentApprovedTotal);
        }
    }

    @Transactional
    public PriceAdjustmentResponse approveAdjustment(Long tutorAccountId, long requestId, long adjustmentId) {
        return decideAdjustment(tutorAccountId, requestId, adjustmentId, PriceAdjustmentStatus.APPROVED);
    }

    @Transactional
    public PriceAdjustmentResponse rejectAdjustment(Long tutorAccountId, long requestId, long adjustmentId) {
        return decideAdjustment(tutorAccountId, requestId, adjustmentId, PriceAdjustmentStatus.REJECTED);
    }

    private PriceAdjustmentResponse decideAdjustment(
            Long tutorAccountId,
            long requestId,
            long adjustmentId,
            PriceAdjustmentStatus decision) {
        synchronized (lockFor(requestId)) {
            ServiceRequestItem req = requestRepository.findRequestById(requestId)
                    .orElseThrow(() -> new NotFoundException("Atendimento não encontrado."));

            if (req.tutorAccountId() == null || !req.tutorAccountId().equals(tutorAccountId)) {
                throw new ForbiddenException("Apenas o tutor responsável por este atendimento pode decidir sobre acréscimos.");
            }

            if (!req.status().allowsPriceAdjustments()) {
                throw new ClientErrorException(
                        "Não é possível decidir sobre acréscimos após o encerramento ou cancelamento do atendimento.",
                        Response.Status.CONFLICT
                );
            }

            ServiceRequestPriceAdjustment existing = adjustmentRepository.findByIdAndServiceRequestId(adjustmentId, requestId)
                    .orElseThrow(() -> new NotFoundException("Solicitação de acréscimo não encontrada para este atendimento."));

            if (existing.status() != PriceAdjustmentStatus.PENDING) {
                throw new ClientErrorException(
                        "Esta solicitação de acréscimo já foi decidida anteriormente (" + existing.status().name() + ").",
                        Response.Status.CONFLICT
                );
            }

            Instant now = Instant.now();
            ServiceRequestPriceAdjustment updated;
            try {
                updated = adjustmentRepository.save(new ServiceRequestPriceAdjustment(
                        existing.id(),
                        existing.serviceRequestId(),
                        existing.requestedByVetAccountId(),
                        existing.amount(),
                        existing.description(),
                        existing.justification(),
                        decision,
                        existing.requestedAt(),
                        now,
                        tutorAccountId,
                        existing.version()
                ));
            } catch (OptimisticLockException ex) {
                throw new ClientErrorException("Esta solicitação de acréscimo foi alterada simultaneamente. Atualize e tente novamente.", Response.Status.CONFLICT);
            }

            BigDecimal approvedTotal = adjustmentRepository.sumApprovedAmountByServiceRequestId(requestId);
            BigDecimal currentApprovedTotal = req.effectiveOriginalPrice().add(approvedTotal).setScale(2, RoundingMode.HALF_UP);

            if (decision == PriceAdjustmentStatus.APPROVED) {
                // Keep estimatedValue synchronized with originalPrice + approvedAdjustments without touching immutable originalPrice
                try {
                    requestRepository.save(new ServiceRequestItem(
                            req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                            req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                            req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                            req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(),
                            req.searchLatitude(), req.searchLongitude(), req.scheduledAt(), req.durationMinutes(),
                            req.confirmedAt(), req.startedAt(), req.completedAt(), req.cancelledAt(), req.expiresAt(),
                            req.rejectionReason(), req.cancellationReason(),
                            req.originalPrice(), req.finalPrice(), currentApprovedTotal.doubleValue(),
                            req.status(), req.requestedAt(), req.version()
                    ));
                } catch (OptimisticLockException ex) {
                    throw new ClientErrorException("Conflito ao atualizar o valor do atendimento. Tente novamente.", Response.Status.CONFLICT);
                }
            }

            String tutorName = accountRepository.findById(tutorAccountId)
                    .map(VetAccount::fullName)
                    .orElse(req.tutorName() != null ? req.tutorName() : "Tutor");
            String vetName = vetProfileRepository.findProfileById(req.vetProfileId())
                    .map(VetProfile::nome)
                    .orElse("Veterinário");
            Long vetAccountId = resolveVetAccountId(req);

            if (decision == PriceAdjustmentStatus.APPROVED) {
                recordEvent(
                        req.id(),
                        req.status(),
                        tutorAccountId,
                        AccountRole.TUTOR.name(),
                        tutorName,
                        "Acréscimo #" + updated.id() + " aprovado (+" + formatBrl(updated.amount()) + ") por " + tutorName
                                + ". Total aprovado: " + formatBrl(currentApprovedTotal) + "."
                );
                notificationService.notify(
                        vetAccountId,
                        NotificationType.PRICE_ADJUSTMENT_APPROVED,
                        req.id(),
                        "Acréscimo aprovado no atendimento #" + req.id(),
                        tutorName + " aprovou o acréscimo de " + formatBrl(updated.amount())
                                + ". Novo total aprovado: " + formatBrl(currentApprovedTotal) + "."
                );
            } else {
                recordEvent(
                        req.id(),
                        req.status(),
                        tutorAccountId,
                        AccountRole.TUTOR.name(),
                        tutorName,
                        "Acréscimo #" + updated.id() + " recusado (" + formatBrl(updated.amount()) + ") por " + tutorName
                                + ". Total mantido em " + formatBrl(currentApprovedTotal) + "."
                );
                notificationService.notify(
                        vetAccountId,
                        NotificationType.PRICE_ADJUSTMENT_REJECTED,
                        req.id(),
                        "Acréscimo recusado no atendimento #" + req.id(),
                        tutorName + " recusou o acréscimo de " + formatBrl(updated.amount())
                                + " no atendimento de " + req.petName() + "."
                );
            }

            return PriceAdjustmentResponse.fromDomain(updated, vetName, tutorName, currentApprovedTotal);
        }
    }

    private void ensureParticipant(Long accountId, ServiceRequestItem req) {
        if (accountId == null) {
            throw new ForbiddenException("Autenticação obrigatória.");
        }
        Long vetAccountId = resolveVetAccountId(req);
        boolean isTutor = req.tutorAccountId() != null && req.tutorAccountId().equals(accountId);
        boolean isVet = vetAccountId != null && vetAccountId.equals(accountId);
        if (!isTutor && !isVet) {
            throw new ForbiddenException("Acesso negado aos valores financeiros deste atendimento.");
        }
    }

    private Long resolveVetAccountId(ServiceRequestItem req) {
        if (req.vetAccountId() != null) {
            return req.vetAccountId();
        }
        return vetProfileRepository.findProfileById(req.vetProfileId())
                .map(VetProfile::accountId)
                .orElse(null);
    }

    private String resolveAccountName(Long accountId, Map<Long, String> cache, String fallback) {
        if (accountId == null) return fallback;
        return cache.computeIfAbsent(accountId, id -> accountRepository.findById(id).map(VetAccount::fullName).orElse(fallback));
    }

    private void recordEvent(
            Long requestId,
            ServiceRequestStatus status,
            Long actorAccountId,
            String actorRole,
            String actorName,
            String note) {
        eventRepository.save(new ServiceRequestEvent(
                null,
                requestId,
                status,
                status,
                actorAccountId,
                actorRole,
                actorName,
                truncate(note, 500),
                Instant.now()
        ));
    }

    private static BigDecimal validateAmount(BigDecimal raw) {
        if (raw == null) {
            throw new BadRequestException("Informe um valor adicional válido.");
        }
        BigDecimal scaled = raw.setScale(2, RoundingMode.HALF_UP);
        if (scaled.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BadRequestException("O valor adicional deve ser maior que zero.");
        }
        if (scaled.compareTo(MAX_ADJUSTMENT_AMOUNT) > 0) {
            throw new BadRequestException("O valor adicional excede o limite permitido.");
        }
        return scaled;
    }

    private static String validateRequiredText(String raw, String fieldLabel, int maxLen) {
        if (raw == null) {
            throw new BadRequestException(fieldLabel + " é obrigatório(a).");
        }
        String cleaned = raw.replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").trim();
        if (cleaned.length() < MIN_TEXT_LENGTH) {
            throw new BadRequestException(fieldLabel + " deve ter pelo menos " + MIN_TEXT_LENGTH + " caracteres.");
        }
        if (cleaned.length() > maxLen) {
            throw new BadRequestException(fieldLabel + " pode ter no máximo " + maxLen + " caracteres.");
        }
        return cleaned;
    }

    static String formatBrl(BigDecimal value) {
        BigDecimal safe = value == null ? BigDecimal.ZERO : value;
        NumberFormat nf = NumberFormat.getCurrencyInstance(Locale.of("pt", "BR"));
        return nf.format(safe);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }
}
