package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.CareLifecycleDtos.AcceptCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.AvailabilityResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.AvailableSlot;
import br.com.buscavet.application.dto.CareLifecycleDtos.CareEventResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.CareRequestDetailResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.CareRequestSummary;
import br.com.buscavet.application.dto.CareLifecycleDtos.CompleteCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.CreateCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.PagedCareRequestsResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.PriceAdjustmentResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ReviewResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.TravelSessionResponse;
import br.com.buscavet.application.exception.RateLimitExceededException;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.templates.*;
import br.com.buscavet.domain.model.enums.NotificationType;
import br.com.buscavet.domain.model.enums.ServiceModality;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import br.com.buscavet.domain.model.enums.ServiceUrgency;
import br.com.buscavet.domain.repository.PetRepository;
import br.com.buscavet.domain.repository.ServiceRequestEventRepository;
import br.com.buscavet.domain.repository.ServiceRequestPriceAdjustmentRepository;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.ServiceReviewRepository;
import br.com.buscavet.domain.repository.TutorProfileRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import br.com.buscavet.domain.service.DistanceCalculator;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.OptimisticLockException;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@ApplicationScoped
public class ServiceRequestLifecycleService {
    private static final int DEFAULT_DURATION_MINUTES = 45;
    private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");
    private static final Set<ServiceRequestStatus> ACTIVE_SLOT_STATES = EnumSet.of(
            ServiceRequestStatus.ACCEPTED,
            ServiceRequestStatus.SCHEDULED,
            ServiceRequestStatus.IN_PROGRESS
    );

    private final ServiceRequestRepository requestRepository;
    private final ServiceRequestEventRepository eventRepository;
    private final VetProfileRepository vetProfileRepository;
    private final VetAccountRepository accountRepository;
    private final TutorProfileRepository tutorProfileRepository;
    private final PetRepository petRepository;
    private final ServiceReviewRepository reviewRepository;
    private final ServiceRequestPriceAdjustmentRepository priceAdjustmentRepository;
    private final ServiceRequestPriceAdjustmentService priceAdjustmentService;
    private final ServiceTravelService travelService;
    private final ServiceChatService chatService;
    private final ServiceReviewService reviewService;
    private final UserNotificationService notificationService;
    private final int maxRequestsPerWindow;
    private final long requestRateWindowSeconds;
    private final long duplicateWindowSeconds;
    private final Cache<Long, Deque<Instant>> tutorCreationRateBuckets;

    @Inject
    public ServiceRequestLifecycleService(
            ServiceRequestRepository requestRepository,
            ServiceRequestEventRepository eventRepository,
            VetProfileRepository vetProfileRepository,
            VetAccountRepository accountRepository,
            TutorProfileRepository tutorProfileRepository,
            PetRepository petRepository,
            ServiceReviewRepository reviewRepository,
            ServiceRequestPriceAdjustmentRepository priceAdjustmentRepository,
            ServiceRequestPriceAdjustmentService priceAdjustmentService,
            ServiceTravelService travelService,
            ServiceChatService chatService,
            ServiceReviewService reviewService,
            UserNotificationService notificationService,
            @ConfigProperty(name = "buscavet.requests.rate-limit.max-per-window", defaultValue = "15") int maxRequestsPerWindow,
            @ConfigProperty(name = "buscavet.requests.rate-limit.window-seconds", defaultValue = "600") long requestRateWindowSeconds,
            @ConfigProperty(name = "buscavet.requests.rate-limit.max-buckets", defaultValue = "10000") long requestRateMaxBuckets,
            @ConfigProperty(name = "buscavet.requests.duplicate-window-seconds", defaultValue = "60") long duplicateWindowSeconds) {
        this.requestRepository = requestRepository;
        this.eventRepository = eventRepository;
        this.vetProfileRepository = vetProfileRepository;
        this.accountRepository = accountRepository;
        this.tutorProfileRepository = tutorProfileRepository;
        this.petRepository = petRepository;
        this.reviewRepository = reviewRepository;
        this.priceAdjustmentRepository = priceAdjustmentRepository;
        this.priceAdjustmentService = priceAdjustmentService;
        this.travelService = travelService;
        this.chatService = chatService;
        this.reviewService = reviewService;
        this.notificationService = notificationService;
        this.maxRequestsPerWindow = Math.max(1, maxRequestsPerWindow);
        this.requestRateWindowSeconds = Math.max(1L, requestRateWindowSeconds);
        this.duplicateWindowSeconds = Math.max(0L, duplicateWindowSeconds);
        this.tutorCreationRateBuckets = Caffeine.newBuilder()
                .maximumSize(Math.max(100L, requestRateMaxBuckets))
                .expireAfterAccess(Duration.ofSeconds(Math.max(60L, this.requestRateWindowSeconds * 2)))
                .build();
    }

    public void resetCreationRateLimit() {
        tutorCreationRateBuckets.invalidateAll();
    }

    public AvailabilityResponse getAvailability(long vetProfileId, String dateStr) {
        VetProfile profile = vetProfileRepository.findProfileById(vetProfileId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));
        LocalDate date;
        try {
            date = (dateStr == null || dateStr.isBlank())
                    ? LocalDate.now(BRAZIL_ZONE)
                    : LocalDate.parse(dateStr.trim());
        } catch (Exception ex) {
            throw new BadRequestException("Data inválida (use YYYY-MM-DD).");
        }

        int duration = DEFAULT_DURATION_MINUTES;
        LocalTime openStart;
        LocalTime openEnd;
        boolean enabledDay = true;

        if (profile.open24Hours()) {
            openStart = LocalTime.of(0, 0);
            openEnd = LocalTime.of(23, 15);
        } else if (profile.weeklySchedule() != null && !profile.weeklySchedule().isEmpty()) {
            Optional<DaySchedule> match = profile.weeklySchedule().stream()
                    .filter(ds -> ds.dayOfWeek() == date.getDayOfWeek())
                    .findFirst();
            if (match.isEmpty() || !match.get().enabled()) {
                enabledDay = false;
                openStart = LocalTime.of(8, 0);
                openEnd = LocalTime.of(18, 0);
            } else {
                openStart = LocalTime.parse(match.get().startTime());
                openEnd = LocalTime.parse(match.get().endTime());
            }
        } else {
            // Default business hours if vet has not configured custom weekly schedule yet
            openStart = LocalTime.of(8, 0);
            openEnd = LocalTime.of(18, 0);
        }

        List<ServiceRequestItem> activeBookings = requestRepository.findByVetProfileIdAndStatuses(vetProfileId, ACTIVE_SLOT_STATES);
        List<AvailableSlot> slots = new ArrayList<>();
        DateTimeFormatter hhmm = DateTimeFormatter.ofPattern("HH:mm");
        Instant now = Instant.now();

        if (enabledDay && openStart.isBefore(openEnd)) {
            LocalTime cursor = openStart;
            while (!cursor.plusMinutes(duration).isAfter(openEnd)) {
                ZonedDateTime slotStartZdt = ZonedDateTime.of(date, cursor, BRAZIL_ZONE);
                Instant slotStart = slotStartZdt.toInstant();
                Instant slotEnd = slotStart.plusSeconds(duration * 60L);
                boolean inPast = slotStart.isBefore(now.plusSeconds(300));
                boolean conflict = hasScheduleConflict(activeBookings, slotStart, duration, null);
                slots.add(new AvailableSlot(
                        slotStart.toString(),
                        slotEnd.toString(),
                        cursor.format(hhmm),
                        !inPast && !conflict
                ));
                cursor = cursor.plusMinutes(duration);
                if (slots.size() >= 32) break;
            }
        }

        return new AvailabilityResponse(vetProfileId, date.toString(), profile.open24Hours(), duration, slots);
    }

    @Transactional
    public CareRequestDetailResponse createRequest(Long tutorAccountId, CreateCareRequest payload) {
        if (payload == null || payload.vetProfileId() == null) {
            throw new BadRequestException("Selecione um veterinário para enviar o chamado.");
        }
        VetAccount tutorAccount = accountRepository.findById(tutorAccountId)
                .orElseThrow(() -> new NotFoundException("Conta do tutor não encontrada."));
        if (!tutorAccount.hasRole(AccountRole.TUTOR)) {
            throw new ForbiddenException("Apenas contas com perfil de Tutor podem criar chamados.");
        }

        VetProfile vetProfile = vetProfileRepository.findProfileById(payload.vetProfileId())
                .orElseThrow(() -> new NotFoundException("Veterinário não encontrado."));
        if (vetProfile.accountId() != null && vetProfile.accountId().equals(tutorAccountId)) {
            throw new BadRequestException("Você não pode abrir um chamado para o seu próprio perfil profissional.");
        }

        // Validate Pet (optional; when petId is provided, verify strict ownership!)
        Long resolvedPetId = null;
        String petName;
        String petSpecies;
        if (payload.petId() != null) {
            Pet pet = petRepository.findByIdAndTutorAccountId(payload.petId(), tutorAccountId)
                    .orElseThrow(() -> new ForbiddenException("Pet não encontrado ou não pertence à sua conta."));
            resolvedPetId = pet.id();
            petName = pet.name();
            petSpecies = pet.species().name();
        } else {
            petName = cleanOptional(payload.petName(), 120);
            if (petName.isBlank()) {
                petName = "Pet sem cadastro";
            }
            petSpecies = cleanOptional(payload.petSpecies(), 80);
            if (petSpecies.isBlank()) {
                petSpecies = "OTHER";
            }
        }

        // Validate Specialty compatibility against vet profile
        String requestedSpecialty = cleanOptional(payload.specialty(), 120);
        List<String> vetSpecialties = vetProfile.especialidades() == null ? List.of() : vetProfile.especialidades();
        if (!vetSpecialties.isEmpty()) {
            if (requestedSpecialty.isBlank()) {
                requestedSpecialty = vetSpecialties.get(0);
            } else {
                String finalReqSpec = requestedSpecialty;
                boolean matched = vetSpecialties.stream().anyMatch(s -> s.equalsIgnoreCase(finalReqSpec));
                if (!matched) {
                    throw new BadRequestException("O profissional selecionado não atende a especialidade informada: " + requestedSpecialty);
                }
            }
        } else if (requestedSpecialty.isBlank()) {
            requestedSpecialty = "Clínica Geral";
        }

        // Validate Modality & Configured Price (never use hardcoded or fictitious default price)
        ServiceModality modality = ServiceModality.fromString(payload.modality());
        if (modality == ServiceModality.HOME_VISIT && !vetProfile.homeService()) {
            throw new BadRequestException("Este profissional realiza apenas atendimentos em clínica/consultório.");
        }
        BigDecimal contractedPrice = modality == ServiceModality.HOME_VISIT
                ? vetProfile.homeVisitPrice()
                : vetProfile.clinicPrice();
        if (contractedPrice == null || contractedPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BadRequestException("O veterinário ainda não configurou o preço para esta modalidade de atendimento.");
        }
        contractedPrice = contractedPrice.setScale(2, RoundingMode.HALF_UP);

        // Validate Urgency & Schedule
        ServiceUrgency urgency = ServiceUrgency.fromString(payload.urgency());
        int duration = payload.durationMinutes() != null && payload.durationMinutes() >= 15 && payload.durationMinutes() <= 240
                ? payload.durationMinutes()
                : DEFAULT_DURATION_MINUTES;
        Instant scheduledAt = null;
        if (urgency == ServiceUrgency.SCHEDULED) {
            if (payload.scheduledAt() == null || payload.scheduledAt().isBlank()) {
                throw new BadRequestException("Informe a data e o horário desejados para atendimento agendado.");
            }
            scheduledAt = parseIsoInstant(payload.scheduledAt());
            if (scheduledAt.isBefore(Instant.now().minusSeconds(60))) {
                throw new BadRequestException("Escolha uma data e horário futuros para o agendamento.");
            }
            validateAgainstVetSchedule(vetProfile, scheduledAt, duration);
            List<ServiceRequestItem> activeBookings = requestRepository.findByVetProfileIdAndStatuses(vetProfile.id(), ACTIVE_SLOT_STATES);
            if (hasScheduleConflict(activeBookings, scheduledAt, duration, null)) {
                throw new ClientErrorException("O horário selecionado já está ocupado na agenda do veterinário.", Response.Status.CONFLICT);
            }
        }

        // Address & coordinates: explicitly separate Search Location from Service Destination Location
        String serviceAddress = cleanOptional(payload.serviceAddress(), 320);
        String serviceRegion = cleanOptional(payload.serviceRegion(), 200);
        String serviceAccessNotes = cleanOptional(payload.serviceAccessNotes(), 400);
        Double serviceLat = payload.serviceLatitude();
        Double serviceLng = payload.serviceLongitude();
        Double searchLat = payload.searchLatitude();
        Double searchLng = payload.searchLongitude();
        if (searchLat != null || searchLng != null) {
            validateCoordinates(searchLat, searchLng);
        }

        if (modality == ServiceModality.HOME_VISIT) {
            if (serviceAddress.isBlank()) {
                throw new BadRequestException("Informe o endereço completo para o atendimento domiciliar.");
            }
            if (serviceLat != null || serviceLng != null) {
                validateCoordinates(serviceLat, serviceLng);
            }
            if (serviceRegion.isBlank()) {
                serviceRegion = deriveRegionSummary(serviceAddress, vetProfile.cidade());
            }
        } else {
            // Clinic visit uses vet's clinic location
            serviceAddress = vetProfile.cidade();
            serviceRegion = vetProfile.cidade();
            serviceAccessNotes = "";
            serviceLat = vetProfile.latitude();
            serviceLng = vetProfile.longitude();
        }

        String reason = cleanOptional(payload.reason(), 240);
        if (reason.isBlank()) {
            throw new BadRequestException("Informe o motivo principal do atendimento.");
        }
        String notes = cleanOptional(payload.notes(), 1000);
        String insuranceName = cleanOptional(payload.insuranceName(), 120);

        Instant now = Instant.now();
        enforceTutorCreationRateLimit(tutorAccountId, now);
        rejectRecentDuplicateRequest(
                tutorAccountId,
                vetProfile.id(),
                resolvedPetId,
                petName,
                requestedSpecialty,
                modality,
                urgency,
                scheduledAt,
                reason,
                now
        );
        Instant expiresAt;
        if (payload.expiresInSeconds() != null && payload.expiresInSeconds() >= 1 && payload.expiresInSeconds() <= 86400) {
            expiresAt = now.plusSeconds(payload.expiresInSeconds());
        } else {
            expiresAt = urgency == ServiceUrgency.IMMEDIATE
                    ? now.plus(Duration.ofHours(4))
                    : (scheduledAt != null ? scheduledAt : now.plus(Duration.ofHours(24)));
        }

        ServiceRequestItem saved = requestRepository.save(new ServiceRequestItem(
                null,
                vetProfile.id(),
                vetProfile.accountId(),
                tutorAccountId,
                resolvedPetId,
                tutorAccount.fullName(),
                petName,
                petSpecies,
                requestedSpecialty,
                requestedSpecialty,
                modality,
                urgency,
                insuranceName,
                reason,
                notes,
                serviceRegion,
                serviceAddress,
                serviceAccessNotes,
                serviceLat,
                serviceLng,
                searchLat,
                searchLng,
                scheduledAt,
                duration,
                null,
                null,
                null,
                null,
                expiresAt,
                null,
                null,
                contractedPrice,
                null,
                contractedPrice.doubleValue(),
                ServiceRequestStatus.PENDING,
                now,
                0L
        ));

        recordEvent(saved.id(), null, ServiceRequestStatus.PENDING, tutorAccountId, AccountRole.TUTOR.name(),
                tutorAccount.fullName(),
                "Chamado criado (" + modality.name() + ") · Valor contratado: " + ServiceRequestPriceAdjustmentService.formatBrl(contractedPrice));

        notificationService.notify(
                vetProfile.accountId(),
                NotificationType.NEW_REQUEST,
                saved.id(),
                "Novo chamado recebido",
                tutorAccount.fullName() + " solicitou " + requestedSpecialty + " para " + petName + "."
        );

        return buildDetailResponse(saved, tutorAccountId, AccountRole.TUTOR);
    }

    @Transactional
    public CareRequestDetailResponse acceptRequest(Long vetAccountId, long requestId, AcceptCareRequest payload) {
        synchronized (lockFor(requestId)) {
            ServiceRequestItem req = expireIfOverdue(requireVetRequest(vetAccountId, requestId));
            VetProfile vetProfile = vetProfileRepository.findProfileById(req.vetProfileId())
                    .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));

            Instant confirmedSlot = req.scheduledAt();
            if (payload != null && payload.scheduledAt() != null && !payload.scheduledAt().isBlank()) {
                confirmedSlot = parseIsoInstant(payload.scheduledAt());
            }

            ServiceRequestStatus targetStatus = (req.urgency() == ServiceUrgency.SCHEDULED || confirmedSlot != null)
                    ? ServiceRequestStatus.SCHEDULED
                    : ServiceRequestStatus.ACCEPTED;

            ensureTransitionAllowed(req, targetStatus);

            int duration = req.durationMinutes() != null ? req.durationMinutes() : DEFAULT_DURATION_MINUTES;
            if (confirmedSlot != null) {
                validateAgainstVetSchedule(vetProfile, confirmedSlot, duration);
                List<ServiceRequestItem> activeBookings = requestRepository.findByVetProfileIdAndStatuses(vetProfile.id(), ACTIVE_SLOT_STATES);
                if (hasScheduleConflict(activeBookings, confirmedSlot, duration, req.id())) {
                    throw new ClientErrorException("Conflito de agenda: já existe outro atendimento confirmado nesse horário.", Response.Status.CONFLICT);
                }
            }

            // Preserve contracted originalPrice snapshot — never overwrite with arbitrary client-supplied value
            BigDecimal approvedTotal = priceAdjustmentRepository.sumApprovedAmountByServiceRequestId(req.id());
            BigDecimal currentApprovedTotal = req.effectiveOriginalPrice().add(approvedTotal).setScale(2, RoundingMode.HALF_UP);
            Instant now = Instant.now();

            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), vetProfile.accountId(), req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    confirmedSlot, duration, now, req.startedAt(), req.completedAt(), req.cancelledAt(),
                    req.expiresAt(), null, null,
                    req.originalPrice(), req.finalPrice(), currentApprovedTotal.doubleValue(),
                    targetStatus, req.requestedAt(), req.version()
            ));

            String actorName = vetProfile.nome();
            recordEvent(updated.id(), req.status(), targetStatus, vetAccountId, AccountRole.VETERINARIAN.name(),
                    actorName, cleanOptional(payload != null ? payload.note() : null, 400));

            if (updated.modality() == ServiceModality.HOME_VISIT) {
                travelService.initializeEstimateOnAccept(updated, vetProfile);
            }

            notificationService.notify(
                    updated.tutorAccountId(),
                    targetStatus == ServiceRequestStatus.SCHEDULED ? NotificationType.REQUEST_SCHEDULED : NotificationType.REQUEST_ACCEPTED,
                    updated.id(),
                    targetStatus == ServiceRequestStatus.SCHEDULED ? "Atendimento agendado e confirmado" : "Chamado aceito",
                    actorName + " aceitou o atendimento de " + updated.petName() + ". O chat já está liberado."
            );

            return buildDetailResponse(updated, vetAccountId, AccountRole.VETERINARIAN);
        }
    }

    @Transactional
    public CareRequestDetailResponse rejectRequest(Long vetAccountId, long requestId, String reason) {
        synchronized (lockFor(requestId)) {
            ServiceRequestItem req = requireVetRequest(vetAccountId, requestId);
            ensureTransitionAllowed(req, ServiceRequestStatus.REJECTED);

            String cleanedReason = cleanOptional(reason, 400);
            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(), req.confirmedAt(), req.startedAt(), req.completedAt(),
                    req.cancelledAt(), req.expiresAt(), cleanedReason, req.cancellationReason(),
                    req.originalPrice(), req.finalPrice(), req.estimatedValue(), ServiceRequestStatus.REJECTED, req.requestedAt(), req.version()
            ));

            String vetName = resolveVetName(req.vetProfileId());
            recordEvent(updated.id(), req.status(), ServiceRequestStatus.REJECTED, vetAccountId, AccountRole.VETERINARIAN.name(),
                    vetName, cleanedReason.isBlank() ? "Chamado recusado pelo veterinário." : cleanedReason);

            notificationService.notify(
                    updated.tutorAccountId(),
                    NotificationType.REQUEST_REJECTED,
                    updated.id(),
                    "Chamado recusado",
                    vetName + " não pôde aceitar o chamado de " + updated.petName() + (cleanedReason.isBlank() ? "." : ": " + cleanedReason)
            );

            return buildDetailResponse(updated, vetAccountId, AccountRole.VETERINARIAN);
        }
    }

    @Transactional
    public CareRequestDetailResponse cancelRequest(Long actorAccountId, long requestId, String reason) {
        synchronized (lockFor(requestId)) {
            ServiceRequestItem req = requestRepository.findRequestById(requestId)
                    .orElseThrow(() -> new NotFoundException("Chamado não encontrado."));

            Long vetAccountId = resolveVetAccountId(req);
            boolean isTutor = req.tutorAccountId() != null && req.tutorAccountId().equals(actorAccountId);
            boolean isVet = vetAccountId != null && vetAccountId.equals(actorAccountId);
            if (!isTutor && !isVet) {
                throw new ForbiddenException("Você não tem permissão para cancelar este chamado.");
            }
            if (isTutor && req.status() == ServiceRequestStatus.IN_PROGRESS) {
                throw new BadRequestException("Um atendimento já em andamento só pode ser encerrado ou cancelado pelo veterinário.");
            }
            ensureTransitionAllowed(req, ServiceRequestStatus.CANCELLED);

            String cleanedReason = cleanOptional(reason, 400);
            Instant now = Instant.now();
            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), vetAccountId, req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(), req.confirmedAt(), req.startedAt(), req.completedAt(),
                    now, req.expiresAt(), req.rejectionReason(), cleanedReason,
                    req.originalPrice(), req.finalPrice(), req.estimatedValue(), ServiceRequestStatus.CANCELLED, req.requestedAt(), req.version()
            ));

            travelService.terminateIfActive(requestId);

            AccountRole actorRole = isTutor ? AccountRole.TUTOR : AccountRole.VETERINARIAN;
            String actorName = accountRepository.findById(actorAccountId).map(VetAccount::fullName).orElse(actorRole.name());
            recordEvent(updated.id(), req.status(), ServiceRequestStatus.CANCELLED, actorAccountId, actorRole.name(),
                    actorName, cleanedReason.isBlank() ? "Atendimento cancelado." : cleanedReason);

            Long recipient = isTutor ? vetAccountId : req.tutorAccountId();
            notificationService.notify(
                    recipient,
                    NotificationType.REQUEST_CANCELLED,
                    updated.id(),
                    "Atendimento cancelado",
                    actorName + " cancelou o atendimento de " + updated.petName() + (cleanedReason.isBlank() ? "." : ": " + cleanedReason)
            );

            return buildDetailResponse(updated, actorAccountId, actorRole);
        }
    }

    @Transactional
    public CareRequestDetailResponse startCare(Long vetAccountId, long requestId, String note) {
        synchronized (lockFor(requestId)) {
            ServiceRequestItem req = requireVetRequest(vetAccountId, requestId);
            ensureTransitionAllowed(req, ServiceRequestStatus.IN_PROGRESS);

            Instant now = Instant.now();
            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(), req.confirmedAt(), now, req.completedAt(),
                    req.cancelledAt(), req.expiresAt(), req.rejectionReason(), req.cancellationReason(),
                    req.originalPrice(), req.finalPrice(), req.estimatedValue(), ServiceRequestStatus.IN_PROGRESS, req.requestedAt(), req.version()
            ));

            String vetName = resolveVetName(req.vetProfileId());
            recordEvent(updated.id(), req.status(), ServiceRequestStatus.IN_PROGRESS, vetAccountId, AccountRole.VETERINARIAN.name(),
                    vetName, cleanOptional(note, 400).isBlank() ? "Atendimento iniciado." : cleanOptional(note, 400));

            notificationService.notify(
                    updated.tutorAccountId(),
                    NotificationType.SERVICE_STARTED,
                    updated.id(),
                    "Atendimento iniciado",
                    vetName + " iniciou o atendimento de " + updated.petName() + "."
            );

            return buildDetailResponse(updated, vetAccountId, AccountRole.VETERINARIAN);
        }
    }

    @Transactional
    public CareRequestDetailResponse completeCare(Long vetAccountId, long requestId, CompleteCareRequest payload) {
        synchronized (lockFor(requestId)) {
            ServiceRequestItem req = requireVetRequest(vetAccountId, requestId);
            ensureTransitionAllowed(req, ServiceRequestStatus.COMPLETED);

            // Mandatory financial closing rule: cannot complete while any price adjustment is PENDING
            long pendingAdjustments = priceAdjustmentRepository.countPendingByServiceRequestId(requestId);
            if (pendingAdjustments > 0) {
                notificationService.notifyIndependently(
                        vetAccountId,
                        NotificationType.CARE_COMPLETION_BLOCKED,
                        requestId,
                        "Conclusão bloqueada — acréscimo pendente",
                        "Não é possível concluir o atendimento #" + requestId + " enquanto houver "
                                + pendingAdjustments + " acréscimo(s) aguardando decisão do tutor."
                );
                throw new ClientErrorException(
                        "Não é possível concluir o atendimento enquanto houver solicitação de acréscimo pendente de decisão do tutor.",
                        Response.Status.CONFLICT
                );
            }

            Instant now = Instant.now();
            BigDecimal basePrice = req.effectiveOriginalPrice();
            BigDecimal approvedSum = priceAdjustmentRepository.sumApprovedAmountByServiceRequestId(requestId);
            BigDecimal finalPrice = basePrice.add(approvedSum).setScale(2, RoundingMode.HALF_UP);

            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(), req.confirmedAt(), req.startedAt(), now,
                    req.cancelledAt(), req.expiresAt(), req.rejectionReason(), req.cancellationReason(),
                    basePrice, finalPrice, finalPrice.doubleValue(), ServiceRequestStatus.COMPLETED, req.requestedAt(), req.version()
            ));

            travelService.terminateIfActive(requestId);

            String vetName = resolveVetName(req.vetProfileId());
            String note = cleanOptional(payload != null ? payload.note() : null, 400);
            String financialClosingSummary = "Valor final fechado: " + ServiceRequestPriceAdjustmentService.formatBrl(finalPrice)
                    + " (Base: " + ServiceRequestPriceAdjustmentService.formatBrl(basePrice)
                    + (approvedSum.compareTo(BigDecimal.ZERO) > 0
                        ? " + Acréscimos aprovados: " + ServiceRequestPriceAdjustmentService.formatBrl(approvedSum)
                        : "")
                    + ").";
            String closingEventNote = note.isBlank()
                    ? "Atendimento concluído. " + financialClosingSummary
                    : note + " · " + financialClosingSummary;
            recordEvent(updated.id(), req.status(), ServiceRequestStatus.COMPLETED, vetAccountId, AccountRole.VETERINARIAN.name(),
                    vetName, closingEventNote);

            notificationService.notify(
                    updated.tutorAccountId(),
                    NotificationType.SERVICE_COMPLETED,
                    updated.id(),
                    "Atendimento concluído",
                    vetName + " concluiu o atendimento de " + updated.petName() + ". " + financialClosingSummary + " Agora você pode avaliar a experiência."
            );
            notificationService.notify(
                    vetAccountId,
                    NotificationType.REVIEW_PENDING,
                    updated.id(),
                    "Avaliação disponível",
                    "Atendimento concluído. Você já pode avaliar o tutor " + updated.tutorName() + "."
            );

            return buildDetailResponse(updated, vetAccountId, AccountRole.VETERINARIAN);
        }
    }

    @Transactional
    public CareRequestDetailResponse markNoShow(Long vetAccountId, long requestId, String reason) {
        synchronized (lockFor(requestId)) {
            ServiceRequestItem req = requireVetRequest(vetAccountId, requestId);
            ensureTransitionAllowed(req, ServiceRequestStatus.NO_SHOW);

            String cleanedReason = cleanOptional(reason, 400);
            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(), req.confirmedAt(), req.startedAt(), req.completedAt(),
                    Instant.now(), req.expiresAt(), req.rejectionReason(), cleanedReason,
                    req.originalPrice(), req.finalPrice(), req.estimatedValue(), ServiceRequestStatus.NO_SHOW, req.requestedAt(), req.version()
            ));

            travelService.terminateIfActive(requestId);

            String vetName = resolveVetName(req.vetProfileId());
            recordEvent(updated.id(), req.status(), ServiceRequestStatus.NO_SHOW, vetAccountId, AccountRole.VETERINARIAN.name(),
                    vetName, cleanedReason.isBlank() ? "Ausência registrada." : cleanedReason);

            notificationService.notify(
                    updated.tutorAccountId(),
                    NotificationType.REQUEST_CANCELLED,
                    updated.id(),
                    "Ausência registrada",
                    vetName + " registrou ausência para o atendimento de " + updated.petName() + "."
            );

            return buildDetailResponse(updated, vetAccountId, AccountRole.VETERINARIAN);
        }
    }

    @Transactional
    public PagedCareRequestsResponse listTutorRequests(Long tutorAccountId, String bucket, String modalityFilter, int page, int size) {
        List<ServiceRequestItem> all = requestRepository.findByTutorAccountId(tutorAccountId).stream()
                .map(this::expireIfOverdue)
                .toList();
        return buildPagedResponse(all, tutorAccountId, AccountRole.TUTOR, bucket, modalityFilter, "all", null, null, page, size);
    }

    @Transactional
    public PagedCareRequestsResponse listVetRequests(Long vetAccountId, String bucket, String modalityFilter, String periodFilter, int page, int size) {
        return listVetRequests(vetAccountId, bucket, modalityFilter, periodFilter, null, null, page, size);
    }

    @Transactional
    public PagedCareRequestsResponse listVetRequests(
            Long vetAccountId,
            String bucket,
            String modalityFilter,
            String periodFilter,
            String specialtyFilter,
            String statusFilter,
            int page,
            int size) {
        VetProfile profile = vetProfileRepository.findByAccountId(vetAccountId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));
        List<ServiceRequestItem> all = requestRepository.findByVetProfileId(profile.id()).stream()
                .map(this::expireIfOverdue)
                .toList();
        return buildPagedResponse(all, vetAccountId, AccountRole.VETERINARIAN, bucket, modalityFilter, periodFilter, specialtyFilter, statusFilter, page, size);
    }

    @Transactional
    public CareRequestDetailResponse getRequestDetail(Long viewerAccountId, long requestId) {
        ServiceRequestItem req = expireIfOverdue(requestRepository.findRequestById(requestId)
                .orElseThrow(() -> new NotFoundException("Atendimento não encontrado.")));
        Long vetAccountId = resolveVetAccountId(req);
        boolean isTutor = req.tutorAccountId() != null && req.tutorAccountId().equals(viewerAccountId);
        boolean isVet = vetAccountId != null && vetAccountId.equals(viewerAccountId);
        if (!isTutor && !isVet) {
            throw new ForbiddenException("Acesso negado a este atendimento.");
        }
        AccountRole viewerRole = isVet ? AccountRole.VETERINARIAN : AccountRole.TUTOR;
        return buildDetailResponse(req, viewerAccountId, viewerRole);
    }

    private ServiceRequestItem expireIfOverdue(ServiceRequestItem req) {
        if (req == null || req.status() != ServiceRequestStatus.PENDING || req.expiresAt() == null) {
            return req;
        }
        if (!Instant.now().isAfter(req.expiresAt())) {
            return req;
        }
        ServiceRequestItem expired = requestRepository.save(new ServiceRequestItem(
                req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                req.scheduledAt(), req.durationMinutes(), req.confirmedAt(), req.startedAt(), req.completedAt(),
                req.cancelledAt(), req.expiresAt(), req.rejectionReason(), "Prazo de resposta expirado.",
                req.originalPrice(), req.finalPrice(), req.estimatedValue(), ServiceRequestStatus.EXPIRED, req.requestedAt(), req.version()
        ));
        recordEvent(expired.id(), ServiceRequestStatus.PENDING, ServiceRequestStatus.EXPIRED, null, "SYSTEM",
                "BuscaVet", "Solicitação expirada automaticamente sem resposta.");
        return expired;
    }

    private PagedCareRequestsResponse buildPagedResponse(
            List<ServiceRequestItem> all,
            Long viewerAccountId,
            AccountRole viewerRole,
            String bucket,
            String modalityFilter,
            String periodFilter,
            String specialtyFilter,
            String statusFilter,
            int page,
            int size) {
        long completedCount = all.stream().filter(r -> r.status() == ServiceRequestStatus.COMPLETED).count();
        BigDecimal earningsSum = all.stream()
                .filter(r -> r.status() == ServiceRequestStatus.COMPLETED)
                .map(r -> r.finalPrice() != null ? r.finalPrice() : r.effectiveOriginalPrice())
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        double estimatedEarnings = earningsSum.doubleValue();

        Map<String, Long> counters = new LinkedHashMap<>();
        counters.put("all", (long) all.size());
        counters.put("pending", all.stream().filter(r -> r.status() == ServiceRequestStatus.PENDING).count());
        counters.put("upcoming", all.stream().filter(r -> r.status() == ServiceRequestStatus.ACCEPTED || r.status() == ServiceRequestStatus.SCHEDULED).count());
        counters.put("in_progress", all.stream().filter(r -> r.status() == ServiceRequestStatus.IN_PROGRESS).count());
        counters.put("history", all.stream().filter(r -> r.status().isTerminal()).count());
        counters.put("completed", completedCount);
        counters.put("conversations", all.stream().filter(ServiceRequestItem::hasConfirmedVetAcceptance).count());

        List<ServiceRequestItem> filtered = all.stream()
                .filter(r -> matchesBucket(r, bucket))
                .filter(r -> matchesModality(r, modalityFilter))
                .filter(r -> matchesPeriod(r, periodFilter))
                .filter(r -> matchesSpecialty(r, specialtyFilter))
                .filter(r -> matchesStatus(r, statusFilter))
                .toList();

        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 50));
        int totalItems = filtered.size();
        int totalPages = totalItems == 0 ? 0 : (int) Math.ceil((double) totalItems / safeSize);
        int from = Math.min(safePage * safeSize, totalItems);
        int to = Math.min(from + safeSize, totalItems);

        SummaryLookupCache cache = new SummaryLookupCache();
        List<CareRequestSummary> items = filtered.subList(from, to).stream()
                .map(r -> toSummary(r, viewerAccountId, viewerRole, cache))
                .toList();

        return new PagedCareRequestsResponse(items, safePage, safeSize, totalItems, totalPages, counters, estimatedEarnings);
    }

    private CareRequestDetailResponse buildDetailResponse(ServiceRequestItem req, Long viewerAccountId, AccountRole viewerRole) {
        SummaryLookupCache cache = new SummaryLookupCache();
        CareRequestSummary summary = toSummary(req, viewerAccountId, viewerRole, cache);
        List<CareEventResponse> events = eventRepository.findEventsByRequestId(req.id()).stream()
                .map(CareEventResponse::fromDomain)
                .toList();
        TravelSessionResponse travel = travelService.getTravelForRequest(req).orElse(null);
        List<ReviewResponse> reviews = req.status() == ServiceRequestStatus.COMPLETED
                ? reviewService.listForRequest(req.id(), req.petName())
                : List.of();
        List<PriceAdjustmentResponse> priceAdjustments = priceAdjustmentService.listResponsesForRequest(req, summary.currentApprovedTotal());
        return new CareRequestDetailResponse(summary, events, travel, reviews, priceAdjustments);
    }

    private static final class SummaryLookupCache {
        final Map<Long, Optional<VetProfile>> vetProfiles = new java.util.HashMap<>();
        final Map<Long, Optional<VetAccount>> accounts = new java.util.HashMap<>();
        final Map<Long, Optional<TutorProfile>> tutorProfiles = new java.util.HashMap<>();
        final Map<String, Optional<Pet>> pets = new java.util.HashMap<>();
        final Map<Long, ReputationSummary> vetReputations = new java.util.HashMap<>();
        final Map<Long, ReputationSummary> tutorReputations = new java.util.HashMap<>();
    }

    private static String toLightweightPhotoUrl(String rawPhotoUrl, String endpointPath) {
        if (rawPhotoUrl == null || rawPhotoUrl.isBlank()) {
            return null;
        }
        String trimmed = rawPhotoUrl.trim();
        if (trimmed.startsWith("data:image/")) {
            int hash = Math.abs(trimmed.hashCode());
            return endpointPath + "?v=" + Integer.toHexString(hash);
        }
        return trimmed;
    }

    private CareRequestSummary toSummary(ServiceRequestItem req, Long viewerAccountId, AccountRole viewerRole, SummaryLookupCache cache) {
        VetProfile vetProfile = cache.vetProfiles
                .computeIfAbsent(req.vetProfileId(), id -> vetProfileRepository.findProfileById(id))
                .orElse(null);
        TutorProfile tutorProfile = req.tutorAccountId() != null
                ? cache.tutorProfiles.computeIfAbsent(req.tutorAccountId(), id -> tutorProfileRepository.findByAccountId(id)).orElse(null)
                : null;
        String rawTutorPhoto = tutorProfile != null && tutorProfile.photoUrl() != null && !tutorProfile.photoUrl().isBlank()
                ? tutorProfile.photoUrl()
                : (req.tutorAccountId() != null
                    ? cache.accounts.computeIfAbsent(req.tutorAccountId(), id -> accountRepository.findById(id))
                            .map(VetAccount::photoUrl)
                            .orElse(null)
                    : null);
        Pet pet = (req.petId() != null && req.tutorAccountId() != null)
                ? cache.pets.computeIfAbsent(
                        req.petId() + ":" + req.tutorAccountId(),
                        k -> petRepository.findByIdAndTutorAccountId(req.petId(), req.tutorAccountId())
                ).orElse(null)
                : null;

        // Privacy rule: full home-visit address & exact coordinates are hidden from the veterinarian until accepted!
        boolean isTutorViewer = req.tutorAccountId() != null && req.tutorAccountId().equals(viewerAccountId);
        boolean revealAddress = isTutorViewer
                || req.modality() == ServiceModality.CLINIC
                || req.status().revealsFullAddress();

        String visibleAddress = revealAddress
                ? req.serviceAddress()
                : (req.serviceRegion() != null && !req.serviceRegion().isBlank() ? req.serviceRegion() : "Endereço liberado após aceitação");
        String visibleAccessNotes = revealAddress ? req.serviceAccessNotes() : "";
        Double visibleLat = revealAddress ? req.serviceLatitude() : null;
        Double visibleLng = revealAddress ? req.serviceLongitude() : null;

        Double approxDistKm = null;
        if (vetProfile != null && req.serviceLatitude() != null && req.serviceLongitude() != null) {
            approxDistKm = Math.round(DistanceCalculator.haversineKm(
                    vetProfile.latitude(), vetProfile.longitude(),
                    req.serviceLatitude(), req.serviceLongitude()
            ) * 100.0) / 100.0;
        }

        Long resolvedVetAccountId = req.vetAccountId() != null
                ? req.vetAccountId()
                : (vetProfile != null ? vetProfile.accountId() : null);

        boolean canChat = req.hasConfirmedVetAcceptance() && resolvedVetAccountId != null && req.tutorAccountId() != null;
        boolean canSendChat = req.hasActiveChat() && resolvedVetAccountId != null && req.tutorAccountId() != null;

        long unread = canChat ? chatService.countUnread(req.id(), viewerAccountId) : 0L;
        var latestMsgOpt = canChat ? chatService.findLatestMessage(req.id()) : Optional.<ServiceChatMessage>empty();
        String lastMessagePreview = latestMsgOpt.map(m -> {
            String text = m.content() != null ? m.content().trim() : "";
            return text.length() > 110 ? text.substring(0, 107) + "..." : text;
        }).orElse(null);
        Instant lastMessageAt = latestMsgOpt.map(ServiceChatMessage::createdAt).orElse(null);
        boolean canReview = req.status() == ServiceRequestStatus.COMPLETED && req.tutorAccountId() != null;
        boolean viewerHasReviewed = canReview
                && viewerAccountId != null
                && reviewRepository.findByRequestIdAndReviewerAccountId(req.id(), viewerAccountId).isPresent();

        String vetPhoto = vetProfile != null
                ? toLightweightPhotoUrl(vetProfile.photoUrl(), "/api/media/avatar/vet/" + vetProfile.id())
                : null;
        String tutorPhoto = req.tutorAccountId() != null
                ? toLightweightPhotoUrl(rawTutorPhoto, "/api/media/avatar/tutor/" + req.tutorAccountId())
                : null;
        String petPhoto = pet != null
                ? toLightweightPhotoUrl(pet.photoUrl(), "/api/media/avatar/pet/" + pet.id())
                : null;

        ReputationSummary vetRep = resolvedVetAccountId != null
                ? cache.vetReputations.computeIfAbsent(resolvedVetAccountId, id -> reviewService.computeReputation(id, AccountRole.VETERINARIAN))
                : ReputationSummary.empty();
        ReputationSummary tutorRep = req.tutorAccountId() != null
                ? cache.tutorReputations.computeIfAbsent(req.tutorAccountId(), id -> reviewService.computeReputation(id, AccountRole.TUTOR))
                : ReputationSummary.empty();

        BigDecimal originalPrice = req.effectiveOriginalPrice();
        BigDecimal approvedAdjustmentsTotal = priceAdjustmentRepository.sumApprovedAmountByServiceRequestId(req.id());
        BigDecimal pendingAdjustmentsTotal = priceAdjustmentRepository.sumPendingAmountByServiceRequestId(req.id());
        long pendingAdjustmentsCount = priceAdjustmentRepository.countPendingByServiceRequestId(req.id());
        BigDecimal currentApprovedTotal = req.finalPrice() != null
                ? req.finalPrice()
                : originalPrice.add(approvedAdjustmentsTotal).setScale(2, RoundingMode.HALF_UP);

        return new CareRequestSummary(
                req.id(),
                req.vetProfileId(),
                resolvedVetAccountId,
                vetProfile != null ? vetProfile.nome() : "Veterinário",
                vetProfile != null ? vetProfile.crmv() : "",
                vetProfile != null ? vetProfile.cidade() : "",
                vetPhoto,
                vetRep.averageRating(),
                vetRep.reviewCount(),
                vetProfile != null ? vetProfile.latitude() : null,
                vetProfile != null ? vetProfile.longitude() : null,
                req.tutorAccountId(),
                req.tutorName(),
                tutorPhoto,
                tutorRep.averageRating(),
                tutorRep.reviewCount(),
                req.petId(),
                req.petName(),
                req.petSpecies(),
                petPhoto,
                req.specialty(),
                req.modality().name(),
                req.urgency().name(),
                req.status().name(),
                req.reason(),
                req.notes(),
                req.insuranceName(),
                req.serviceRegion(),
                visibleAddress,
                visibleAccessNotes,
                revealAddress,
                visibleLat,
                visibleLng,
                isTutorViewer ? req.searchLatitude() : null,
                isTutorViewer ? req.searchLongitude() : null,
                approxDistKm,
                req.scheduledAt(),
                req.durationMinutes(),
                req.confirmedAt(),
                req.startedAt(),
                req.completedAt(),
                req.cancelledAt(),
                req.expiresAt(),
                req.rejectionReason(),
                req.cancellationReason(),
                originalPrice,
                approvedAdjustmentsTotal,
                pendingAdjustmentsTotal,
                currentApprovedTotal,
                req.finalPrice(),
                pendingAdjustmentsCount,
                currentApprovedTotal.doubleValue(),
                req.requestedAt(),
                unread,
                lastMessagePreview,
                lastMessageAt,
                canChat,
                canSendChat,
                canReview,
                viewerHasReviewed
        );
    }

    private ServiceRequestItem requireVetRequest(Long vetAccountId, long requestId) {
        VetProfile profile = vetProfileRepository.findByAccountId(vetAccountId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));
        return requestRepository.findByIdAndVetProfileId(requestId, profile.id())
                .orElseThrow(() -> new ForbiddenException("Chamado não encontrado ou não pertence ao seu perfil profissional."));
    }

    private void ensureTransitionAllowed(ServiceRequestItem req, ServiceRequestStatus target) {
        if (!req.status().canTransitionTo(target)) {
            throw new ClientErrorException(
                    "Transição inválida de " + req.status().name() + " para " + target.name() + ".",
                    Response.Status.CONFLICT
            );
        }
    }

    private ServiceRequestItem saveWithOptimisticCheck(ServiceRequestItem item) {
        try {
            return requestRepository.save(item);
        } catch (OptimisticLockException ex) {
            throw new ClientErrorException("Este chamado foi alterado simultaneamente por outra operação. Atualize e tente novamente.", Response.Status.CONFLICT);
        }
    }

    private void recordEvent(
            Long requestId,
            ServiceRequestStatus prev,
            ServiceRequestStatus next,
            Long actorAccountId,
            String actorRole,
            String actorName,
            String note) {
        eventRepository.save(new ServiceRequestEvent(
                null,
                requestId,
                prev,
                next,
                actorAccountId,
                actorRole,
                actorName,
                note,
                Instant.now()
        ));
    }

    private void validateAgainstVetSchedule(VetProfile profile, Instant scheduledAt, int durationMinutes) {
        if (profile.open24Hours() || profile.weeklySchedule() == null || profile.weeklySchedule().isEmpty()) {
            return;
        }
        ZonedDateTime zdt = scheduledAt.atZone(BRAZIL_ZONE);
        Optional<DaySchedule> dayOpt = profile.weeklySchedule().stream()
                .filter(d -> d.dayOfWeek() == zdt.getDayOfWeek())
                .findFirst();
        if (dayOpt.isEmpty() || !dayOpt.get().enabled()) {
            throw new BadRequestException("O veterinário não atende no dia da semana escolhido.");
        }
        LocalTime start = LocalTime.parse(dayOpt.get().startTime());
        LocalTime end = LocalTime.parse(dayOpt.get().endTime());
        LocalTime reqStart = zdt.toLocalTime();
        LocalTime reqEnd = reqStart.plusMinutes(durationMinutes);
        if (reqStart.isBefore(start) || reqEnd.isAfter(end)) {
            throw new BadRequestException("O horário escolhido está fora do expediente configurado pelo profissional (" + start + " às " + end + ").");
        }
    }

    private boolean hasScheduleConflict(List<ServiceRequestItem> existing, Instant proposedStart, int durationMinutes, Long ignoreRequestId) {
        if (proposedStart == null) return false;
        Instant proposedEnd = proposedStart.plusSeconds(durationMinutes * 60L);
        for (ServiceRequestItem item : existing) {
            if (ignoreRequestId != null && ignoreRequestId.equals(item.id())) continue;
            if (item.scheduledAt() == null) continue;
            int itemDur = item.durationMinutes() != null ? item.durationMinutes() : DEFAULT_DURATION_MINUTES;
            Instant itemStart = item.scheduledAt();
            Instant itemEnd = itemStart.plusSeconds(itemDur * 60L);
            if (proposedStart.isBefore(itemEnd) && proposedEnd.isAfter(itemStart)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesBucket(ServiceRequestItem r, String bucket) {
        if (bucket == null || bucket.isBlank() || "all".equalsIgnoreCase(bucket)) return true;
        return switch (bucket.trim().toLowerCase()) {
            case "pending", "requests" -> r.status() == ServiceRequestStatus.PENDING;
            case "upcoming", "scheduled" -> r.status() == ServiceRequestStatus.ACCEPTED || r.status() == ServiceRequestStatus.SCHEDULED;
            case "in_progress", "active" -> r.status() == ServiceRequestStatus.IN_PROGRESS;
            case "history" -> r.status().isTerminal();
            case "conversations", "chat" -> r.hasConfirmedVetAcceptance();
            default -> r.status().name().equalsIgnoreCase(bucket.trim());
        };
    }

    private boolean matchesPeriod(ServiceRequestItem r, String periodFilter) {
        if (periodFilter == null || periodFilter.isBlank() || "all".equalsIgnoreCase(periodFilter)) return true;
        Instant ref = r.scheduledAt() != null ? r.scheduledAt() : r.requestedAt();
        if (ref == null) return true;
        LocalDate itemDate = ref.atZone(BRAZIL_ZONE).toLocalDate();
        LocalDate today = LocalDate.now(BRAZIL_ZONE);
        return switch (periodFilter.trim().toLowerCase()) {
            case "today" -> itemDate.isEqual(today);
            case "week", "7d" -> !itemDate.isBefore(today) && !itemDate.isAfter(today.plusDays(7));
            case "month", "30d" -> !itemDate.isBefore(today) && !itemDate.isAfter(today.plusDays(30));
            default -> true;
        };
    }

    private boolean matchesModality(ServiceRequestItem r, String modalityFilter) {
        if (modalityFilter == null || modalityFilter.isBlank() || "ALL".equalsIgnoreCase(modalityFilter)) return true;
        return r.modality().name().equalsIgnoreCase(modalityFilter.trim());
    }

    private boolean matchesSpecialty(ServiceRequestItem r, String specialtyFilter) {
        if (specialtyFilter == null || specialtyFilter.isBlank() || "ALL".equalsIgnoreCase(specialtyFilter)) return true;
        return r.specialty() != null && r.specialty().equalsIgnoreCase(specialtyFilter.trim());
    }

    private boolean matchesStatus(ServiceRequestItem r, String statusFilter) {
        if (statusFilter == null || statusFilter.isBlank() || "ALL".equalsIgnoreCase(statusFilter)) return true;
        return r.status().name().equalsIgnoreCase(statusFilter.trim());
    }

    private Long resolveVetAccountId(ServiceRequestItem req) {
        if (req.vetAccountId() != null) return req.vetAccountId();
        return vetProfileRepository.findProfileById(req.vetProfileId()).map(VetProfile::accountId).orElse(null);
    }

    private String resolveVetName(Long vetProfileId) {
        return vetProfileRepository.findProfileById(vetProfileId).map(VetProfile::nome).orElse("Veterinário");
    }

    private void enforceTutorCreationRateLimit(Long tutorAccountId, Instant now) {
        Deque<Instant> timestamps = tutorCreationRateBuckets.get(tutorAccountId, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            Instant cutoff = now.minusSeconds(requestRateWindowSeconds);
            while (!timestamps.isEmpty() && !timestamps.peekFirst().isAfter(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequestsPerWindow) {
                Instant oldest = timestamps.peekFirst();
                long retryAfter = oldest == null
                        ? requestRateWindowSeconds
                        : Math.max(1L, requestRateWindowSeconds - Duration.between(oldest, now).getSeconds());
                throw new RateLimitExceededException(
                        "Muitas solicitações de atendimento em um curto período. Aguarde antes de enviar um novo chamado.",
                        retryAfter
                );
            }
            timestamps.addLast(now);
        }
    }

    private void rejectRecentDuplicateRequest(
            Long tutorAccountId,
            Long vetProfileId,
            Long petId,
            String petName,
            String specialty,
            ServiceModality modality,
            ServiceUrgency urgency,
            Instant scheduledAt,
            String reason,
            Instant now) {
        if (duplicateWindowSeconds <= 0) {
            return;
        }
        Instant cutoff = now.minusSeconds(duplicateWindowSeconds);
        List<ServiceRequestItem> existing = requestRepository.findByTutorAccountId(tutorAccountId);
        for (ServiceRequestItem item : existing) {
            if (item.status() != ServiceRequestStatus.PENDING) {
                continue;
            }
            if (item.requestedAt() == null || item.requestedAt().isBefore(cutoff)) {
                continue;
            }
            boolean sameVet = Objects.equals(item.vetProfileId(), vetProfileId);
            boolean samePet = petId != null
                    ? Objects.equals(item.petId(), petId)
                    : (item.petId() == null && equalsIgnoreCaseSafe(item.petName(), petName));
            boolean sameSpecialty = equalsIgnoreCaseSafe(item.specialty(), specialty);
            boolean sameModality = item.modality() == modality;
            boolean sameUrgency = item.urgency() == urgency;
            boolean sameSchedule = Objects.equals(item.scheduledAt(), scheduledAt);
            boolean sameReason = equalsIgnoreCaseSafe(item.reason(), reason);
            if (sameVet && samePet && sameSpecialty && sameModality && sameUrgency && sameSchedule && sameReason) {
                throw new ClientErrorException(
                        "Já existe uma solicitação idêntica pendente para este veterinário. Aguarde antes de reenviar.",
                        Response.Status.CONFLICT
                );
            }
        }
    }

    private static boolean equalsIgnoreCaseSafe(String a, String b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        return a.trim().equalsIgnoreCase(b.trim());
    }

    private Object lockFor(long requestId) {
        return priceAdjustmentService.lockFor(requestId);
    }

    private static Instant parseIsoInstant(String raw) {
        try {
            return Instant.parse(raw.trim());
        } catch (Exception ex) {
            throw new BadRequestException("Data/horário inválido (use formato ISO-8601).");
        }
    }

    private static void validateCoordinates(Double lat, Double lng) {
        if (lat == null || lng == null || !Double.isFinite(lat) || !Double.isFinite(lng)
                || lat < -90.0 || lat > 90.0 || lng < -180.0 || lng > 180.0) {
            throw new BadRequestException("Coordenadas geográficas inválidas.");
        }
    }

    private static String deriveRegionSummary(String fullAddress, String fallbackCity) {
        if (fullAddress == null || fullAddress.isBlank()) {
            return fallbackCity != null ? fallbackCity : "Região não informada";
        }
        String[] parts = fullAddress.split(",");
        if (parts.length >= 2) {
            return parts[parts.length - 1].trim();
        }
        return fallbackCity != null && !fallbackCity.isBlank() ? fallbackCity : "Região informada no chamado";
    }

    private static String cleanOptional(String v, int maxLen) {
        if (v == null) return "";
        String cleaned = v.replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").trim();
        return cleaned.length() <= maxLen ? cleaned : cleaned.substring(0, maxLen);
    }
}
