package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.CareLifecycleDtos.AcceptCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.AvailabilityResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.AvailableSlot;
import br.com.buscavet.application.dto.CareLifecycleDtos.CalendarDayAvailability;
import br.com.buscavet.application.dto.CareLifecycleDtos.CalendarPeriodAvailabilityResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.CareEventResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.CareRequestDetailResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.CareRequestSummary;
import br.com.buscavet.application.dto.CareLifecycleDtos.CompleteCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.CreateCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.CreateScheduleBlockRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.PagedCareRequestsResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.PriceAdjustmentResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ReviewResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ScheduleOccurrenceResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.TravelSessionResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.TutorCalendarResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.VetCalendarResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.VetScheduleBlockResponse;
import br.com.buscavet.application.exception.RateLimitExceededException;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.enums.ScheduleOccurrenceType;
import br.com.buscavet.domain.model.templates.*;
import br.com.buscavet.domain.model.enums.NotificationType;
import br.com.buscavet.domain.model.enums.ServiceModality;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import br.com.buscavet.domain.model.enums.ServiceUrgency;
import br.com.buscavet.domain.repository.PetRepository;
import br.com.buscavet.domain.repository.ScheduleOccurrenceRepository;
import br.com.buscavet.domain.repository.ServiceRequestEventRepository;
import br.com.buscavet.domain.repository.ServiceRequestPriceAdjustmentRepository;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.ServiceReviewRepository;
import br.com.buscavet.domain.repository.TutorProfileRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import br.com.buscavet.domain.repository.VetScheduleBlockRepository;
import br.com.buscavet.domain.service.DistanceCalculator;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.quarkus.narayana.jta.QuarkusTransaction;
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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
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
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class ServiceRequestLifecycleService {
    private static final int DEFAULT_DURATION_MINUTES = 45;
    private static final int MAX_CALENDAR_RANGE_DAYS = 45;
    private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");
    private static final DateTimeFormatter BR_DATETIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm");
    private static final Set<ServiceRequestStatus> ACTIVE_SLOT_STATES = EnumSet.of(
            ServiceRequestStatus.PENDING,
            ServiceRequestStatus.ACCEPTED,
            ServiceRequestStatus.SCHEDULED,
            ServiceRequestStatus.CONFIRMED,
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
    private final SchedulePolicyConfig policyConfig;
    private final VetScheduleBlockRepository scheduleBlockRepository;
    private final ScheduleOccurrenceRepository occurrenceRepository;
    private final int maxRequestsPerWindow;
    private final long requestRateWindowSeconds;
    private final long duplicateWindowSeconds;
    private final Cache<Long, Deque<Instant>> tutorCreationRateBuckets;
    private final ConcurrentHashMap<Long, Object> vetScheduleLocks = new ConcurrentHashMap<>();
    private volatile Clock clock = Clock.systemUTC();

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
            SchedulePolicyConfig policyConfig,
            VetScheduleBlockRepository scheduleBlockRepository,
            ScheduleOccurrenceRepository occurrenceRepository,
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
        this.policyConfig = policyConfig;
        this.scheduleBlockRepository = scheduleBlockRepository;
        this.occurrenceRepository = occurrenceRepository;
        this.maxRequestsPerWindow = Math.max(1, maxRequestsPerWindow);
        this.requestRateWindowSeconds = Math.max(1L, requestRateWindowSeconds);
        this.duplicateWindowSeconds = Math.max(0L, duplicateWindowSeconds);
        this.tutorCreationRateBuckets = Caffeine.newBuilder()
                .maximumSize(Math.max(100L, requestRateMaxBuckets))
                .expireAfterAccess(Duration.ofSeconds(Math.max(60L, this.requestRateWindowSeconds * 2)))
                .build();
    }

    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public void resetCreationRateLimit() {
        tutorCreationRateBuckets.invalidateAll();
    }

    private Instant now() {
        return Instant.now(clock);
    }

    private Object vetLockFor(Long vetProfileId) {
        return vetScheduleLocks.computeIfAbsent(vetProfileId, k -> new Object());
    }

    @Transactional
    public AvailabilityResponse getAvailability(long vetProfileId, String dateStr) {
        return getAvailability(vetProfileId, dateStr, null);
    }

    @Transactional
    public AvailabilityResponse getAvailability(long vetProfileId, String dateStr, String modalityStr) {
        VetProfile profile = vetProfileRepository.findProfileById(vetProfileId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));
        LocalDate date = parseLocalDateOrDefault(dateStr, LocalDate.now(clock.withZone(BRAZIL_ZONE)));
        ServiceModality modality = (modalityStr == null || modalityStr.isBlank())
                ? ServiceModality.CLINIC
                : ServiceModality.fromString(modalityStr);

        List<ServiceRequestItem> activeBookings = loadActiveSlotBookingsForVet(vetProfileId);
        Instant dayStart = date.atStartOfDay(BRAZIL_ZONE).toInstant();
        Instant dayEnd = date.plusDays(1).atStartOfDay(BRAZIL_ZONE).toInstant();
        List<VetScheduleBlock> blocks = scheduleBlockRepository.findOverlapping(vetProfileId, dayStart, dayEnd);

        List<AvailableSlot> slots = computeSlotsForDay(profile, date, modality, activeBookings, blocks, now());
        return new AvailabilityResponse(vetProfileId, date.toString(), profile.open24Hours(), DEFAULT_DURATION_MINUTES, slots);
    }

    @Transactional
    public CalendarPeriodAvailabilityResponse getCalendarAvailability(
            long vetProfileId,
            String fromStr,
            String toStr,
            String modalityStr) {
        VetProfile profile = vetProfileRepository.findProfileById(vetProfileId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));
        LocalDate today = LocalDate.now(clock.withZone(BRAZIL_ZONE));
        LocalDate from = parseLocalDateOrDefault(fromStr, today.withDayOfMonth(1));
        LocalDate to = parseLocalDateOrDefault(toStr, from.withDayOfMonth(from.lengthOfMonth()));
        if (to.isBefore(from)) {
            throw new BadRequestException("Data final não pode ser anterior à data inicial.");
        }
        long spanDays = ChronoUnit.DAYS.between(from, to) + 1;
        if (spanDays > MAX_CALENDAR_RANGE_DAYS) {
            throw new BadRequestException("O período consultado no calendário pode ter no máximo " + MAX_CALENDAR_RANGE_DAYS + " dias.");
        }
        ServiceModality modality = (modalityStr == null || modalityStr.isBlank())
                ? ServiceModality.CLINIC
                : ServiceModality.fromString(modalityStr);

        List<ServiceRequestItem> activeBookings = loadActiveSlotBookingsForVet(vetProfileId);
        Instant rangeStart = from.atStartOfDay(BRAZIL_ZONE).toInstant();
        Instant rangeEnd = to.plusDays(1).atStartOfDay(BRAZIL_ZONE).toInstant();
        List<VetScheduleBlock> rangeBlocks = scheduleBlockRepository.findOverlapping(vetProfileId, rangeStart, rangeEnd);

        Instant currentNow = now();
        List<CalendarDayAvailability> days = new ArrayList<>();
        AvailableSlot firstNextAvailable = null;

        for (LocalDate cursor = from; !cursor.isAfter(to); cursor = cursor.plusDays(1)) {
            boolean workingDay = isWorkingDay(profile, cursor);
            List<AvailableSlot> daySlots = workingDay
                    ? computeSlotsForDay(profile, cursor, modality, activeBookings, rangeBlocks, currentNow)
                    : List.of();
            int total = daySlots.size();
            int available = 0;
            int occupied = 0;
            int blocked = 0;
            AvailableSlot dayNext = null;
            for (AvailableSlot s : daySlots) {
                if (s.available()) {
                    available++;
                    if (dayNext == null) dayNext = s;
                    if (firstNextAvailable == null) firstNextAvailable = s;
                } else if ("BLOCKED".equals(s.status())) {
                    blocked++;
                } else if ("OCCUPIED".equals(s.status())) {
                    occupied++;
                }
            }
            String dayStatus;
            if (cursor.isBefore(today)) {
                dayStatus = "PAST";
            } else if (!workingDay || total == 0) {
                dayStatus = "CLOSED";
            } else if (available == 0) {
                dayStatus = "FULL";
            } else if (occupied > 0 || blocked > 0) {
                dayStatus = "PARTIAL";
            } else {
                dayStatus = "AVAILABLE";
            }
            days.add(new CalendarDayAvailability(
                    cursor.toString(),
                    workingDay,
                    total,
                    available,
                    occupied,
                    blocked,
                    dayStatus,
                    dayNext != null ? dayNext.startIso() : null,
                    dayNext != null ? dayNext.label() : null
            ));
        }

        int travelBuffer = modality == ServiceModality.HOME_VISIT ? policyConfig.getHomeVisitTravelBufferMinutes() : 0;
        return new CalendarPeriodAvailabilityResponse(
                vetProfileId,
                from.toString(),
                to.toString(),
                modality.name(),
                profile.open24Hours(),
                DEFAULT_DURATION_MINUTES,
                travelBuffer,
                firstNextAvailable,
                days
        );
    }

    @Transactional
    public VetCalendarResponse getVetCalendar(Long vetAccountId, String fromStr, String toStr) {
        VetProfile profile = vetProfileRepository.findByAccountId(vetAccountId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));
        LocalDate today = LocalDate.now(clock.withZone(BRAZIL_ZONE));
        LocalDate from = parseLocalDateOrDefault(fromStr, today.withDayOfMonth(1));
        LocalDate to = parseLocalDateOrDefault(toStr, from.withDayOfMonth(from.lengthOfMonth()));
        if (to.isBefore(from)) {
            throw new BadRequestException("Data final não pode ser anterior à data inicial.");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_CALENDAR_RANGE_DAYS) {
            throw new BadRequestException("O período consultado no calendário pode ter no máximo " + MAX_CALENDAR_RANGE_DAYS + " dias.");
        }
        Instant rangeStart = from.atStartOfDay(BRAZIL_ZONE).toInstant();
        Instant rangeEnd = to.plusDays(1).atStartOfDay(BRAZIL_ZONE).toInstant();

        List<ServiceRequestItem> all = requestRepository.findByVetProfileId(profile.id()).stream()
                .map(this::reconcileAutomatedTransitions)
                .toList();

        List<ServiceRequestItem> inRange = all.stream()
                .filter(r -> {
                    Instant ref = r.scheduledAt() != null ? r.scheduledAt() : r.requestedAt();
                    return ref != null && !ref.isBefore(rangeStart) && ref.isBefore(rangeEnd);
                })
                .toList();

        SummaryLookupCache cache = new SummaryLookupCache();
        List<CareRequestSummary> summaries = inRange.stream()
                .map(r -> toSummary(r, vetAccountId, AccountRole.VETERINARIAN, cache))
                .toList();

        List<VetScheduleBlockResponse> blocks = scheduleBlockRepository.findOverlapping(profile.id(), rangeStart, rangeEnd)
                .stream()
                .map(VetScheduleBlockResponse::fromDomain)
                .toList();

        Map<String, Long> counters = new LinkedHashMap<>();
        counters.put("pending", inRange.stream().filter(r -> r.status() == ServiceRequestStatus.PENDING).count());
        counters.put("scheduled", inRange.stream().filter(r -> r.status() == ServiceRequestStatus.SCHEDULED || r.status() == ServiceRequestStatus.ACCEPTED).count());
        counters.put("confirmed", inRange.stream().filter(r -> r.status() == ServiceRequestStatus.CONFIRMED).count());
        counters.put("in_progress", inRange.stream().filter(r -> r.status() == ServiceRequestStatus.IN_PROGRESS).count());
        counters.put("completed", inRange.stream().filter(r -> r.status() == ServiceRequestStatus.COMPLETED).count());
        counters.put("cancelled_or_declined", inRange.stream().filter(r ->
                r.status() == ServiceRequestStatus.CANCELLED
                        || r.status() == ServiceRequestStatus.DECLINED
                        || r.status() == ServiceRequestStatus.REJECTED).count());
        counters.put("blocks", (long) blocks.size());

        return new VetCalendarResponse(
                profile.id(),
                from.toString(),
                to.toString(),
                profile.open24Hours(),
                profile.weeklySchedule() == null ? List.of() : profile.weeklySchedule(),
                summaries,
                blocks,
                counters
        );
    }

    @Transactional
    public TutorCalendarResponse getTutorCalendar(Long tutorAccountId, String fromStr, String toStr) {
        LocalDate today = LocalDate.now(clock.withZone(BRAZIL_ZONE));
        LocalDate from = parseLocalDateOrDefault(fromStr, today.withDayOfMonth(1));
        LocalDate to = parseLocalDateOrDefault(toStr, from.withDayOfMonth(from.lengthOfMonth()));
        if (to.isBefore(from)) {
            throw new BadRequestException("Data final não pode ser anterior à data inicial.");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_CALENDAR_RANGE_DAYS) {
            throw new BadRequestException("O período consultado no calendário pode ter no máximo " + MAX_CALENDAR_RANGE_DAYS + " dias.");
        }
        Instant rangeStart = from.atStartOfDay(BRAZIL_ZONE).toInstant();
        Instant rangeEnd = to.plusDays(1).atStartOfDay(BRAZIL_ZONE).toInstant();

        List<ServiceRequestItem> inRange = requestRepository.findByTutorAccountId(tutorAccountId).stream()
                .map(this::reconcileAutomatedTransitions)
                .filter(r -> {
                    Instant ref = r.scheduledAt() != null ? r.scheduledAt() : r.requestedAt();
                    return ref != null && !ref.isBefore(rangeStart) && ref.isBefore(rangeEnd);
                })
                .toList();

        SummaryLookupCache cache = new SummaryLookupCache();
        List<CareRequestSummary> summaries = inRange.stream()
                .map(r -> toSummary(r, tutorAccountId, AccountRole.TUTOR, cache))
                .toList();

        Map<String, Long> counters = new LinkedHashMap<>();
        counters.put("pending", inRange.stream().filter(r -> r.status() == ServiceRequestStatus.PENDING).count());
        counters.put("scheduled", inRange.stream().filter(r -> r.status() == ServiceRequestStatus.SCHEDULED || r.status() == ServiceRequestStatus.ACCEPTED).count());
        counters.put("confirmed", inRange.stream().filter(r -> r.status() == ServiceRequestStatus.CONFIRMED).count());
        counters.put("completed", inRange.stream().filter(r -> r.status() == ServiceRequestStatus.COMPLETED).count());

        return new TutorCalendarResponse(from.toString(), to.toString(), summaries, counters);
    }

    @Transactional
    public VetScheduleBlockResponse createScheduleBlock(Long vetAccountId, CreateScheduleBlockRequest payload) {
        VetProfile profile = vetProfileRepository.findByAccountId(vetAccountId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));
        if (payload == null || payload.startAt() == null || payload.startAt().isBlank()
                || payload.endAt() == null || payload.endAt().isBlank()) {
            throw new BadRequestException("Informe data/horário de início e término para o bloqueio.");
        }
        Instant startAt = parseIsoInstant(payload.startAt());
        Instant endAt = parseIsoInstant(payload.endAt());
        if (!endAt.isAfter(startAt)) {
            throw new BadRequestException("O horário de término do bloqueio deve ser posterior ao início.");
        }
        if (Duration.between(startAt, endAt).toDays() > 30) {
            throw new BadRequestException("Um bloqueio manual pode ter no máximo 30 dias contínuos.");
        }
        String reason = cleanOptional(payload.reason(), 240);
        if (reason.isBlank()) {
            reason = "Indisponível na agenda";
        }
        synchronized (vetLockFor(profile.id())) {
            VetScheduleBlock saved = scheduleBlockRepository.save(new VetScheduleBlock(
                    null,
                    profile.id(),
                    vetAccountId,
                    startAt,
                    endAt,
                    Boolean.TRUE.equals(payload.allDay()),
                    reason,
                    now()
            ));
            return VetScheduleBlockResponse.fromDomain(saved);
        }
    }

    public List<VetScheduleBlockResponse> listScheduleBlocks(Long vetAccountId, String fromStr, String toStr) {
        VetProfile profile = vetProfileRepository.findByAccountId(vetAccountId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));
        if (fromStr == null || fromStr.isBlank() || toStr == null || toStr.isBlank()) {
            return scheduleBlockRepository.findByVetProfileId(profile.id()).stream()
                    .map(VetScheduleBlockResponse::fromDomain)
                    .toList();
        }
        LocalDate from = parseLocalDateOrDefault(fromStr, LocalDate.now(clock.withZone(BRAZIL_ZONE)));
        LocalDate to = parseLocalDateOrDefault(toStr, from.plusDays(30));
        if (to.isBefore(from)) {
            throw new BadRequestException("Data final não pode ser anterior à data inicial.");
        }
        return scheduleBlockRepository.findOverlapping(
                        profile.id(),
                        from.atStartOfDay(BRAZIL_ZONE).toInstant(),
                        to.plusDays(1).atStartOfDay(BRAZIL_ZONE).toInstant())
                .stream()
                .map(VetScheduleBlockResponse::fromDomain)
                .toList();
    }

    @Transactional
    public void deleteScheduleBlock(Long vetAccountId, long blockId) {
        VetProfile profile = vetProfileRepository.findByAccountId(vetAccountId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));
        boolean deleted = scheduleBlockRepository.deleteByIdAndVetProfileId(blockId, profile.id());
        if (!deleted) {
            throw new NotFoundException("Bloqueio de agenda não encontrado ou não pertence ao seu perfil.");
        }
    }

    public List<ScheduleOccurrenceResponse> listOccurrencesForRequest(Long viewerAccountId, long requestId) {
        ServiceRequestItem req = requestRepository.findRequestById(requestId)
                .orElseThrow(() -> new NotFoundException("Atendimento não encontrado."));
        Long vetAccountId = resolveVetAccountId(req);
        boolean isTutor = req.tutorAccountId() != null && req.tutorAccountId().equals(viewerAccountId);
        boolean isVet = vetAccountId != null && vetAccountId.equals(viewerAccountId);
        if (!isTutor && !isVet) {
            throw new ForbiddenException("Acesso negado às ocorrências deste atendimento.");
        }
        return occurrenceRepository.findByServiceRequestId(requestId).stream()
                .map(ScheduleOccurrenceResponse::fromDomain)
                .toList();
    }

    private List<ServiceRequestItem> loadActiveSlotBookingsForVet(long vetProfileId) {
        return requestRepository.findByVetProfileIdAndStatuses(vetProfileId, ACTIVE_SLOT_STATES).stream()
                .map(this::reconcileAutomatedTransitions)
                .filter(item -> ACTIVE_SLOT_STATES.contains(item.status()))
                .toList();
    }

    private List<AvailableSlot> computeSlotsForDay(
            VetProfile profile,
            LocalDate date,
            ServiceModality modality,
            List<ServiceRequestItem> activeBookings,
            List<VetScheduleBlock> blocks,
            Instant currentNow) {
        int duration = DEFAULT_DURATION_MINUTES;
        LocalTime openStart;
        LocalTime openEnd;
        if (profile.open24Hours()) {
            openStart = LocalTime.of(0, 0);
            openEnd = LocalTime.of(23, 15);
        } else if (profile.weeklySchedule() != null && !profile.weeklySchedule().isEmpty()) {
            Optional<DaySchedule> match = profile.weeklySchedule().stream()
                    .filter(ds -> ds.dayOfWeek() == date.getDayOfWeek())
                    .findFirst();
            if (match.isEmpty() || !match.get().enabled()) {
                return List.of();
            }
            openStart = LocalTime.parse(match.get().startTime());
            openEnd = LocalTime.parse(match.get().endTime());
        } else {
            openStart = LocalTime.of(8, 0);
            openEnd = LocalTime.of(18, 0);
        }

        List<AvailableSlot> slots = new ArrayList<>();
        DateTimeFormatter hhmm = DateTimeFormatter.ofPattern("HH:mm");
        if (openStart.isBefore(openEnd)) {
            LocalTime cursor = openStart;
            while (!cursor.plusMinutes(duration).isAfter(openEnd)) {
                ZonedDateTime slotStartZdt = ZonedDateTime.of(date, cursor, BRAZIL_ZONE);
                Instant slotStart = slotStartZdt.toInstant();
                Instant slotEnd = slotStart.plusSeconds(duration * 60L);
                boolean inPast = slotStart.isBefore(currentNow.plusSeconds(300));
                boolean blocked = hasManualBlockConflict(blocks, slotStart, slotEnd);
                boolean occupied = !blocked && hasScheduleConflict(activeBookings, slotStart, duration, modality, null);
                String status;
                if (inPast) {
                    status = "PAST";
                } else if (blocked) {
                    status = "BLOCKED";
                } else if (occupied) {
                    status = "OCCUPIED";
                } else {
                    status = "AVAILABLE";
                }
                slots.add(new AvailableSlot(
                        slotStart.toString(),
                        slotEnd.toString(),
                        cursor.format(hhmm),
                        "AVAILABLE".equals(status),
                        status
                ));
                cursor = cursor.plusMinutes(duration);
                if (slots.size() >= 32) break;
            }
        }
        return slots;
    }

    private boolean isWorkingDay(VetProfile profile, LocalDate date) {
        if (profile.open24Hours() || profile.weeklySchedule() == null || profile.weeklySchedule().isEmpty()) {
            return true;
        }
        return profile.weeklySchedule().stream()
                .filter(ds -> ds.dayOfWeek() == date.getDayOfWeek())
                .findFirst()
                .map(DaySchedule::enabled)
                .orElse(false);
    }

    private static LocalDate parseLocalDateOrDefault(String dateStr, LocalDate fallback) {
        if (dateStr == null || dateStr.isBlank()) {
            return fallback;
        }
        try {
            return LocalDate.parse(dateStr.trim());
        } catch (Exception ex) {
            throw new BadRequestException("Data inválida (use YYYY-MM-DD).");
        }
    }

    public CareRequestDetailResponse createRequest(Long tutorAccountId, CreateCareRequest payload) {
        if (payload == null || payload.vetProfileId() == null) {
            throw new BadRequestException("Selecione um veterinário para enviar o chamado.");
        }
        // Hold per-vet lock OUTSIDE the JTA transaction so concurrent bookings for the same vet
        // serialize across committed DB state and never double-book the same time slot.
        synchronized (vetLockFor(payload.vetProfileId())) {
            return QuarkusTransaction.requiringNew().call(() -> createRequestTransactional(tutorAccountId, payload));
        }
    }

    private CareRequestDetailResponse createRequestTransactional(Long tutorAccountId, CreateCareRequest payload) {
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
        Instant currentNow = now();
        Instant scheduledAt = null;
        if (urgency == ServiceUrgency.SCHEDULED) {
            if (payload.scheduledAt() == null || payload.scheduledAt().isBlank()) {
                throw new BadRequestException("Informe a data e o horário desejados para atendimento agendado.");
            }
            scheduledAt = parseIsoInstant(payload.scheduledAt());
            if (scheduledAt.isBefore(currentNow.minusSeconds(60))) {
                throw new BadRequestException("Escolha uma data e horário futuros para o agendamento.");
            }
            validateAgainstVetSchedule(vetProfile, scheduledAt, duration);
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

        Instant now = now();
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
        } else if (urgency == ServiceUrgency.IMMEDIATE) {
            expiresAt = now.plus(Duration.ofHours(4));
        } else {
            Instant policyExp = now.plus(Duration.ofHours(policyConfig.getPendingScheduleExpirationHours()));
            expiresAt = (scheduledAt != null && scheduledAt.isBefore(policyExp)) ? scheduledAt : policyExp;
        }

        final Instant finalScheduledAt = scheduledAt;
        final String finalServiceRegion = serviceRegion;
        final String finalServiceAddress = serviceAddress;
        final String finalServiceAccessNotes = serviceAccessNotes;
        final Double finalServiceLat = serviceLat;
        final Double finalServiceLng = serviceLng;
        final String finalSpecialty = requestedSpecialty;
        final BigDecimal finalContractedPrice = contractedPrice;
        final Long finalPetId = resolvedPetId;

        ServiceRequestItem saved;
        synchronized (vetLockFor(vetProfile.id())) {
            if (finalScheduledAt != null) {
                List<ServiceRequestItem> activeBookings = loadActiveSlotBookingsForVet(vetProfile.id());
                Instant slotEnd = finalScheduledAt.plusSeconds(duration * 60L);
                List<VetScheduleBlock> blocks = scheduleBlockRepository.findOverlapping(
                        vetProfile.id(),
                        finalScheduledAt.minusSeconds(3600L),
                        slotEnd.plusSeconds(3600L));
                if (hasManualBlockConflict(blocks, finalScheduledAt, slotEnd)
                        || hasScheduleConflict(activeBookings, finalScheduledAt, duration, modality, null)) {
                    throw new ClientErrorException(
                            "Este horário acabou de ficar indisponível na agenda do veterinário. Escolha outro horário livre.",
                            Response.Status.CONFLICT);
                }
            }

            saved = requestRepository.save(new ServiceRequestItem(
                    null,
                    vetProfile.id(),
                    vetProfile.accountId(),
                    tutorAccountId,
                    finalPetId,
                    tutorAccount.fullName(),
                    petName,
                    petSpecies,
                    finalSpecialty,
                    finalSpecialty,
                    modality,
                    urgency,
                    insuranceName,
                    reason,
                    notes,
                    finalServiceRegion,
                    finalServiceAddress,
                    finalServiceAccessNotes,
                    finalServiceLat,
                    finalServiceLng,
                    searchLat,
                    searchLng,
                    finalScheduledAt,
                    duration,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    expiresAt,
                    null,
                    null,
                    finalContractedPrice,
                    null,
                    finalContractedPrice.doubleValue(),
                    ServiceRequestStatus.PENDING,
                    now,
                    0L
            ));
        }

        String scheduleText = finalScheduledAt != null
                ? " · Agendamento para " + formatBrazilDateTime(finalScheduledAt)
                : "";
        recordEvent(saved.id(), null, ServiceRequestStatus.PENDING, tutorAccountId, AccountRole.TUTOR.name(),
                tutorAccount.fullName(),
                "Chamado criado (" + modality.name() + ")" + scheduleText
                        + " · Valor contratado: " + ServiceRequestPriceAdjustmentService.formatBrl(finalContractedPrice));

        notificationService.notify(
                vetProfile.accountId(),
                NotificationType.NEW_REQUEST,
                saved.id(),
                finalScheduledAt != null ? "Nova solicitação de agendamento" : "Novo chamado recebido",
                tutorAccount.fullName() + " solicitou " + finalSpecialty + " para " + petName + scheduleText + "."
        );

        if (finalScheduledAt != null) {
            notificationService.notify(
                    tutorAccountId,
                    NotificationType.SCHEDULE_REQUESTED,
                    saved.id(),
                    "Solicitação de agendamento enviada",
                    "Sua solicitação com " + vetProfile.nome() + " para " + formatBrazilDateTime(finalScheduledAt)
                            + " foi enviada e aguarda decisão do veterinário."
            );
        }

        return buildDetailResponse(saved, tutorAccountId, AccountRole.TUTOR);
    }

    @Transactional
    public CareRequestDetailResponse acceptRequest(Long vetAccountId, long requestId, AcceptCareRequest payload) {
        ServiceRequestItem initial = requireVetRequest(vetAccountId, requestId);
        synchronized (vetLockFor(initial.vetProfileId())) {
            synchronized (lockFor(requestId)) {
                ServiceRequestItem req = expireIfOverdue(requireVetRequest(vetAccountId, requestId));
                VetProfile vetProfile = vetProfileRepository.findProfileById(req.vetProfileId())
                        .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));

                Instant confirmedSlot = req.scheduledAt();
                if (payload != null && payload.scheduledAt() != null && !payload.scheduledAt().isBlank()) {
                    confirmedSlot = parseIsoInstant(payload.scheduledAt());
                }

                boolean isScheduled = req.urgency() == ServiceUrgency.SCHEDULED || confirmedSlot != null;
                Instant currentNow = now();
                Instant declineDeadline = isScheduled ? policyConfig.computeDeclineDeadline(currentNow, confirmedSlot) : null;
                boolean immediateDefinitiveConfirm = isScheduled && (declineDeadline == null || !declineDeadline.isAfter(currentNow));

                ServiceRequestStatus targetStatus = !isScheduled
                        ? ServiceRequestStatus.ACCEPTED
                        : (immediateDefinitiveConfirm ? ServiceRequestStatus.CONFIRMED : ServiceRequestStatus.SCHEDULED);

                ensureTransitionAllowed(req, targetStatus);

                int duration = req.durationMinutes() != null ? req.durationMinutes() : DEFAULT_DURATION_MINUTES;
                if (confirmedSlot != null) {
                    validateAgainstVetSchedule(vetProfile, confirmedSlot, duration);
                    List<ServiceRequestItem> activeBookings = loadActiveSlotBookingsForVet(vetProfile.id());
                    Instant slotEnd = confirmedSlot.plusSeconds(duration * 60L);
                    List<VetScheduleBlock> blocks = scheduleBlockRepository.findOverlapping(
                            vetProfile.id(),
                            confirmedSlot.minusSeconds(3600L),
                            slotEnd.plusSeconds(3600L));
                    if (hasManualBlockConflict(blocks, confirmedSlot, slotEnd)
                            || hasScheduleConflict(activeBookings, confirmedSlot, duration, req.modality(), req.id())) {
                        throw new ClientErrorException("Conflito de agenda: já existe outro atendimento ou bloqueio nesse horário.", Response.Status.CONFLICT);
                    }
                }

                // Preserve contracted originalPrice snapshot — never overwrite with arbitrary client-supplied value
                BigDecimal approvedTotal = priceAdjustmentRepository.sumApprovedAmountByServiceRequestId(req.id());
                BigDecimal currentApprovedTotal = req.effectiveOriginalPrice().add(approvedTotal).setScale(2, RoundingMode.HALF_UP);
                Instant confirmedAt = (!isScheduled || immediateDefinitiveConfirm) ? currentNow : null;

                ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                        req.id(), req.vetProfileId(), vetProfile.accountId(), req.tutorAccountId(), req.petId(),
                        req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                        req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                        req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                        confirmedSlot, duration,
                        currentNow,
                        declineDeadline,
                        confirmedAt,
                        req.declinedAt(),
                        req.declineReason(),
                        req.startedAt(), req.completedAt(), req.cancelledAt(),
                        req.expiresAt(), null, null,
                        req.originalPrice(), req.finalPrice(), currentApprovedTotal.doubleValue(),
                        targetStatus, req.requestedAt(), req.version()
                ));

                String actorName = vetProfile.nome();
                String customNote = cleanOptional(payload != null ? payload.note() : null, 400);
                String deadlineText = declineDeadline != null
                        ? "Prazo de desistência até " + formatBrazilDateTime(declineDeadline) + "."
                        : "";
                String eventNote = customNote.isBlank()
                        ? (deadlineText.isBlank() ? "Chamado aceito pelo veterinário." : "Agendamento aceito. " + deadlineText)
                        : (deadlineText.isBlank() ? customNote : customNote + " · " + deadlineText);
                recordEvent(updated.id(), req.status(), targetStatus, vetAccountId, AccountRole.VETERINARIAN.name(),
                        actorName, eventNote);

                if (updated.modality() == ServiceModality.HOME_VISIT) {
                    travelService.initializeEstimateOnAccept(updated, vetProfile);
                }

                if (targetStatus == ServiceRequestStatus.CONFIRMED) {
                    notificationService.notify(
                            updated.tutorAccountId(),
                            NotificationType.SCHEDULE_CONFIRMED,
                            updated.id(),
                            "Agendamento confirmado definitivamente",
                            actorName + " confirmou o atendimento de " + updated.petName()
                                    + (confirmedSlot != null ? " em " + formatBrazilDateTime(confirmedSlot) : "") + "."
                    );
                    notificationService.notify(
                            vetAccountId,
                            NotificationType.SCHEDULE_CONFIRMED,
                            updated.id(),
                            "Agendamento confirmado na sua agenda",
                            "O atendimento de " + updated.petName() + " foi confirmado na sua agenda."
                    );
                } else if (targetStatus == ServiceRequestStatus.SCHEDULED) {
                    notificationService.notify(
                            updated.tutorAccountId(),
                            NotificationType.REQUEST_SCHEDULED,
                            updated.id(),
                            "Agendamento aceito pelo veterinário",
                            actorName + " aceitou o agendamento de " + updated.petName()
                                    + " para " + formatBrazilDateTime(confirmedSlot) + ". "
                                    + "Confirmação definitiva em " + formatBrazilDateTime(declineDeadline)
                                    + ". O chat já está liberado."
                    );
                    notificationService.notify(
                            vetAccountId,
                            NotificationType.REQUEST_SCHEDULED,
                            updated.id(),
                            "Horário reservado na sua agenda",
                            "Você aceitou o agendamento de " + updated.petName()
                                    + " para " + formatBrazilDateTime(confirmedSlot) + ". "
                                    + "Janela de desistência aberta até " + formatBrazilDateTime(declineDeadline) + "."
                    );
                } else {
                    notificationService.notify(
                            updated.tutorAccountId(),
                            NotificationType.REQUEST_ACCEPTED,
                            updated.id(),
                            "Chamado aceito",
                            actorName + " aceitou o atendimento de " + updated.petName() + ". O chat já está liberado."
                    );
                }

                return buildDetailResponse(updated, vetAccountId, AccountRole.VETERINARIAN);
            }
        }
    }

    @Transactional
    public CareRequestDetailResponse declineRequest(Long vetAccountId, long requestId, String reason) {
        synchronized (lockFor(requestId)) {
            ServiceRequestItem req = confirmIfDeadlinePassed(requireVetRequest(vetAccountId, requestId));
            String cleanedReason = cleanOptional(reason, 400);
            if (cleanedReason.isBlank()) {
                throw new BadRequestException("Informe a justificativa para desistir do agendamento.");
            }
            if (req.status() == ServiceRequestStatus.CONFIRMED) {
                throw new ClientErrorException(
                        "O prazo de desistência já encerrou e o agendamento foi confirmado definitivamente.",
                        Response.Status.CONFLICT);
            }
            if (req.status() != ServiceRequestStatus.SCHEDULED) {
                throw new ClientErrorException(
                        "A desistência dentro do prazo só é permitida para agendamentos aceitos aguardando confirmação definitiva.",
                        Response.Status.CONFLICT);
            }
            Instant currentNow = now();
            if (req.declineDeadline() != null && !currentNow.isBefore(req.declineDeadline())) {
                confirmIfDeadlinePassed(req);
                throw new ClientErrorException(
                        "O prazo de desistência já encerrou e o agendamento foi confirmado definitivamente.",
                        Response.Status.CONFLICT);
            }
            ensureTransitionAllowed(req, ServiceRequestStatus.DECLINED);

            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(),
                    req.acceptedAt(), req.declineDeadline(), req.confirmedAt(), currentNow, cleanedReason,
                    req.startedAt(), req.completedAt(), req.cancelledAt(),
                    req.expiresAt(), req.rejectionReason(), req.cancellationReason(),
                    req.originalPrice(), req.finalPrice(), req.estimatedValue(),
                    ServiceRequestStatus.DECLINED, req.requestedAt(), req.version()
            ));

            travelService.terminateIfActive(requestId);

            String vetName = resolveVetName(req.vetProfileId());
            recordEvent(updated.id(), req.status(), ServiceRequestStatus.DECLINED, vetAccountId, AccountRole.VETERINARIAN.name(),
                    vetName, "Veterinário desistiu dentro do prazo: " + cleanedReason);

            recordOccurrence(updated, vetAccountId, AccountRole.VETERINARIAN.name(),
                    ScheduleOccurrenceType.VET_DECLINED_AFTER_ACCEPT, cleanedReason, currentNow);

            notificationService.notify(
                    updated.tutorAccountId(),
                    NotificationType.SCHEDULE_DECLINED_BY_VET,
                    updated.id(),
                    "Veterinário desistiu do agendamento",
                    vetName + " precisou desistir do agendamento de " + updated.petName()
                            + (updated.scheduledAt() != null ? " (" + formatBrazilDateTime(updated.scheduledAt()) + ")" : "")
                            + ": " + cleanedReason + ". O horário foi liberado."
            );

            return buildDetailResponse(updated, vetAccountId, AccountRole.VETERINARIAN);
        }
    }

    @Transactional
    public CareRequestDetailResponse rejectRequest(Long vetAccountId, long requestId, String reason) {
        synchronized (lockFor(requestId)) {
            ServiceRequestItem req = expireIfOverdue(requireVetRequest(vetAccountId, requestId));
            ensureTransitionAllowed(req, ServiceRequestStatus.REJECTED);

            String cleanedReason = cleanOptional(reason, 400);
            if (req.urgency() == ServiceUrgency.SCHEDULED && cleanedReason.isBlank()) {
                throw new BadRequestException("Informe o motivo da recusa do agendamento.");
            }
            Instant currentNow = now();
            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(),
                    req.acceptedAt(), req.declineDeadline(), req.confirmedAt(), req.declinedAt(), req.declineReason(),
                    req.startedAt(), req.completedAt(), req.cancelledAt(), req.expiresAt(),
                    cleanedReason, req.cancellationReason(),
                    req.originalPrice(), req.finalPrice(), req.estimatedValue(),
                    ServiceRequestStatus.REJECTED, req.requestedAt(), req.version()
            ));

            String vetName = resolveVetName(req.vetProfileId());
            recordEvent(updated.id(), req.status(), ServiceRequestStatus.REJECTED, vetAccountId, AccountRole.VETERINARIAN.name(),
                    vetName, cleanedReason.isBlank() ? "Chamado recusado pelo veterinário." : cleanedReason);

            recordOccurrence(updated, vetAccountId, AccountRole.VETERINARIAN.name(),
                    ScheduleOccurrenceType.VET_INITIAL_REJECT, cleanedReason, currentNow);

            notificationService.notify(
                    updated.tutorAccountId(),
                    NotificationType.REQUEST_REJECTED,
                    updated.id(),
                    req.scheduledAt() != null ? "Agendamento recusado" : "Chamado recusado",
                    vetName + " não pôde aceitar o atendimento de " + updated.petName()
                            + (cleanedReason.isBlank() ? "." : ": " + cleanedReason)
            );

            return buildDetailResponse(updated, vetAccountId, AccountRole.VETERINARIAN);
        }
    }

    @Transactional
    public CareRequestDetailResponse cancelRequest(Long actorAccountId, long requestId, String reason) {
        synchronized (lockFor(requestId)) {
            ServiceRequestItem req = reconcileAutomatedTransitions(requestRepository.findRequestById(requestId)
                    .orElseThrow(() -> new NotFoundException("Chamado não encontrado.")));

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
            Instant currentNow = now();
            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), vetAccountId, req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(),
                    req.acceptedAt(), req.declineDeadline(), req.confirmedAt(), req.declinedAt(), req.declineReason(),
                    req.startedAt(), req.completedAt(), currentNow, req.expiresAt(),
                    req.rejectionReason(), cleanedReason,
                    req.originalPrice(), req.finalPrice(), req.estimatedValue(),
                    ServiceRequestStatus.CANCELLED, req.requestedAt(), req.version()
            ));

            travelService.terminateIfActive(requestId);

            AccountRole actorRole = isTutor ? AccountRole.TUTOR : AccountRole.VETERINARIAN;
            String actorName = accountRepository.findById(actorAccountId).map(VetAccount::fullName).orElse(actorRole.name());
            recordEvent(updated.id(), req.status(), ServiceRequestStatus.CANCELLED, actorAccountId, actorRole.name(),
                    actorName, cleanedReason.isBlank() ? "Atendimento cancelado." : cleanedReason);

            ScheduleOccurrenceType occType = classifyCancellationOccurrence(req, isTutor, currentNow);
            if (occType != null) {
                recordOccurrence(updated, actorAccountId, actorRole.name(), occType, cleanedReason, currentNow);
            }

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
            ServiceRequestItem req = confirmIfDeadlinePassed(requireVetRequest(vetAccountId, requestId));
            ensureTransitionAllowed(req, ServiceRequestStatus.IN_PROGRESS);

            Instant currentNow = now();
            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(),
                    req.acceptedAt(), req.declineDeadline(), req.confirmedAt() != null ? req.confirmedAt() : currentNow, req.declinedAt(), req.declineReason(),
                    currentNow, req.completedAt(), req.cancelledAt(), req.expiresAt(),
                    req.rejectionReason(), req.cancellationReason(),
                    req.originalPrice(), req.finalPrice(), req.estimatedValue(),
                    ServiceRequestStatus.IN_PROGRESS, req.requestedAt(), req.version()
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

            Instant currentNow = now();
            BigDecimal basePrice = req.effectiveOriginalPrice();
            BigDecimal approvedSum = priceAdjustmentRepository.sumApprovedAmountByServiceRequestId(requestId);
            BigDecimal finalPrice = basePrice.add(approvedSum).setScale(2, RoundingMode.HALF_UP);

            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(),
                    req.acceptedAt(), req.declineDeadline(), req.confirmedAt(), req.declinedAt(), req.declineReason(),
                    req.startedAt(), currentNow,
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
            ServiceRequestItem req = confirmIfDeadlinePassed(requireVetRequest(vetAccountId, requestId));
            ensureTransitionAllowed(req, ServiceRequestStatus.NO_SHOW);

            String cleanedReason = cleanOptional(reason, 400);
            Instant currentNow = now();
            ServiceRequestItem updated = saveWithOptimisticCheck(new ServiceRequestItem(
                    req.id(), req.vetProfileId(), req.vetAccountId(), req.tutorAccountId(), req.petId(),
                    req.tutorName(), req.petName(), req.petSpecies(), req.specialty(), req.serviceType(),
                    req.modality(), req.urgency(), req.insuranceName(), req.reason(), req.notes(),
                    req.serviceRegion(), req.serviceAddress(), req.serviceAccessNotes(), req.serviceLatitude(), req.serviceLongitude(), req.searchLatitude(), req.searchLongitude(),
                    req.scheduledAt(), req.durationMinutes(),
                    req.acceptedAt(), req.declineDeadline(), req.confirmedAt(), req.declinedAt(), req.declineReason(),
                    req.startedAt(), req.completedAt(), currentNow, req.expiresAt(),
                    req.rejectionReason(), cleanedReason,
                    req.originalPrice(), req.finalPrice(), req.estimatedValue(),
                    ServiceRequestStatus.NO_SHOW, req.requestedAt(), req.version()
            ));

            travelService.terminateIfActive(requestId);

            String vetName = resolveVetName(req.vetProfileId());
            recordEvent(updated.id(), req.status(), ServiceRequestStatus.NO_SHOW, vetAccountId, AccountRole.VETERINARIAN.name(),
                    vetName, cleanedReason.isBlank() ? "Ausência registrada." : cleanedReason);

            recordOccurrence(updated, updated.tutorAccountId(), AccountRole.TUTOR.name(),
                    ScheduleOccurrenceType.TUTOR_NO_SHOW, cleanedReason, currentNow);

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
    public int confirmDueScheduledAppointments() {
        Instant currentNow = now();
        List<ServiceRequestItem> due = requestRepository.findDueForConfirmation(currentNow);
        int count = 0;
        for (ServiceRequestItem candidate : due) {
            ServiceRequestItem result = confirmIfDeadlinePassed(candidate);
            if (result != null && result.status() == ServiceRequestStatus.CONFIRMED && candidate.status() == ServiceRequestStatus.SCHEDULED) {
                count++;
            }
        }
        return count;
    }

    @Transactional
    public int expireOverduePendingRequests() {
        Instant currentNow = now();
        List<ServiceRequestItem> overdue = requestRepository.findExpiredPending(currentNow);
        int count = 0;
        for (ServiceRequestItem candidate : overdue) {
            ServiceRequestItem result = expireIfOverdue(candidate);
            if (result != null && result.status() == ServiceRequestStatus.EXPIRED && candidate.status() == ServiceRequestStatus.PENDING) {
                count++;
            }
        }
        return count;
    }

    @Transactional
    public PagedCareRequestsResponse listTutorRequests(Long tutorAccountId, String bucket, String modalityFilter, int page, int size) {
        List<ServiceRequestItem> all = requestRepository.findByTutorAccountId(tutorAccountId).stream()
                .map(this::reconcileAutomatedTransitions)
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
                .map(this::reconcileAutomatedTransitions)
                .toList();
        return buildPagedResponse(all, vetAccountId, AccountRole.VETERINARIAN, bucket, modalityFilter, periodFilter, specialtyFilter, statusFilter, page, size);
    }

    @Transactional
    public CareRequestDetailResponse getRequestDetail(Long viewerAccountId, long requestId) {
        ServiceRequestItem req = reconcileAutomatedTransitions(requestRepository.findRequestById(requestId)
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

    private ServiceRequestItem reconcileAutomatedTransitions(ServiceRequestItem req) {
        if (req == null) {
            return null;
        }
        if (req.status() == ServiceRequestStatus.PENDING) {
            return expireIfOverdue(req);
        }
        if (req.status() == ServiceRequestStatus.SCHEDULED) {
            return confirmIfDeadlinePassed(req);
        }
        return req;
    }

    private ServiceRequestItem confirmIfDeadlinePassed(ServiceRequestItem req) {
        if (req == null || req.status() != ServiceRequestStatus.SCHEDULED || req.declineDeadline() == null) {
            return req;
        }
        Instant currentNow = now();
        if (currentNow.isBefore(req.declineDeadline())) {
            return req;
        }
        synchronized (lockFor(req.id())) {
            // Re-read latest state for idempotency across concurrent requests / instances
            ServiceRequestItem fresh = requestRepository.findRequestById(req.id()).orElse(req);
            if (fresh.status() != ServiceRequestStatus.SCHEDULED || fresh.declineDeadline() == null
                    || currentNow.isBefore(fresh.declineDeadline())) {
                return fresh;
            }
            ServiceRequestItem confirmed;
            try {
                confirmed = requestRepository.save(new ServiceRequestItem(
                        fresh.id(), fresh.vetProfileId(), fresh.vetAccountId(), fresh.tutorAccountId(), fresh.petId(),
                        fresh.tutorName(), fresh.petName(), fresh.petSpecies(), fresh.specialty(), fresh.serviceType(),
                        fresh.modality(), fresh.urgency(), fresh.insuranceName(), fresh.reason(), fresh.notes(),
                        fresh.serviceRegion(), fresh.serviceAddress(), fresh.serviceAccessNotes(), fresh.serviceLatitude(), fresh.serviceLongitude(), fresh.searchLatitude(), fresh.searchLongitude(),
                        fresh.scheduledAt(), fresh.durationMinutes(),
                        fresh.acceptedAt(), fresh.declineDeadline(), currentNow, fresh.declinedAt(), fresh.declineReason(),
                        fresh.startedAt(), fresh.completedAt(), fresh.cancelledAt(), fresh.expiresAt(),
                        fresh.rejectionReason(), fresh.cancellationReason(),
                        fresh.originalPrice(), fresh.finalPrice(), fresh.estimatedValue(),
                        ServiceRequestStatus.CONFIRMED, fresh.requestedAt(), fresh.version()
                ));
            } catch (OptimisticLockException ex) {
                return requestRepository.findRequestById(req.id()).orElse(fresh);
            }

            recordEvent(confirmed.id(), ServiceRequestStatus.SCHEDULED, ServiceRequestStatus.CONFIRMED, null, "SYSTEM",
                    "BuscaVet", "Prazo de desistência encerrado — agendamento confirmado definitivamente.");

            String vetName = resolveVetName(confirmed.vetProfileId());
            String whenText = confirmed.scheduledAt() != null ? " para " + formatBrazilDateTime(confirmed.scheduledAt()) : "";
            notificationService.notify(
                    confirmed.tutorAccountId(),
                    NotificationType.SCHEDULE_CONFIRMED,
                    confirmed.id(),
                    "Agendamento confirmado definitivamente",
                    "Seu agendamento com " + vetName + whenText + " (pet " + confirmed.petName() + ") está confirmado definitivamente."
            );
            Long vetAccId = resolveVetAccountId(confirmed);
            notificationService.notify(
                    vetAccId,
                    NotificationType.SCHEDULE_CONFIRMED,
                    confirmed.id(),
                    "Agendamento confirmado na agenda",
                    "O prazo de desistência encerrou e o agendamento de " + confirmed.petName() + whenText + " está confirmado definitivamente."
            );
            return confirmed;
        }
    }

    private ServiceRequestItem expireIfOverdue(ServiceRequestItem req) {
        if (req == null || req.status() != ServiceRequestStatus.PENDING || req.expiresAt() == null) {
            return req;
        }
        Instant currentNow = now();
        if (!currentNow.isAfter(req.expiresAt())) {
            return req;
        }
        synchronized (lockFor(req.id())) {
            ServiceRequestItem fresh = requestRepository.findRequestById(req.id()).orElse(req);
            if (fresh.status() != ServiceRequestStatus.PENDING || fresh.expiresAt() == null
                    || !currentNow.isAfter(fresh.expiresAt())) {
                return fresh;
            }
            ServiceRequestItem expired;
            try {
                expired = requestRepository.save(new ServiceRequestItem(
                        fresh.id(), fresh.vetProfileId(), fresh.vetAccountId(), fresh.tutorAccountId(), fresh.petId(),
                        fresh.tutorName(), fresh.petName(), fresh.petSpecies(), fresh.specialty(), fresh.serviceType(),
                        fresh.modality(), fresh.urgency(), fresh.insuranceName(), fresh.reason(), fresh.notes(),
                        fresh.serviceRegion(), fresh.serviceAddress(), fresh.serviceAccessNotes(), fresh.serviceLatitude(), fresh.serviceLongitude(), fresh.searchLatitude(), fresh.searchLongitude(),
                        fresh.scheduledAt(), fresh.durationMinutes(),
                        fresh.acceptedAt(), fresh.declineDeadline(), fresh.confirmedAt(), fresh.declinedAt(), fresh.declineReason(),
                        fresh.startedAt(), fresh.completedAt(), fresh.cancelledAt(), fresh.expiresAt(),
                        fresh.rejectionReason(), "Prazo de resposta expirado.",
                        fresh.originalPrice(), fresh.finalPrice(), fresh.estimatedValue(),
                        ServiceRequestStatus.EXPIRED, fresh.requestedAt(), fresh.version()
                ));
            } catch (OptimisticLockException ex) {
                return requestRepository.findRequestById(req.id()).orElse(fresh);
            }
            recordEvent(expired.id(), ServiceRequestStatus.PENDING, ServiceRequestStatus.EXPIRED, null, "SYSTEM",
                    "BuscaVet", "Solicitação expirada automaticamente sem resposta; horário liberado.");
            notificationService.notify(
                    expired.tutorAccountId(),
                    NotificationType.SCHEDULE_EXPIRED,
                    expired.id(),
                    "Solicitação expirada",
                    "Sua solicitação de atendimento para " + expired.petName()
                            + " expirou sem resposta do veterinário. Você pode escolher outro horário ou profissional."
            );
            return expired;
        }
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
        counters.put("upcoming", all.stream().filter(r ->
                r.status() == ServiceRequestStatus.ACCEPTED
                        || r.status() == ServiceRequestStatus.SCHEDULED
                        || r.status() == ServiceRequestStatus.CONFIRMED).count());
        counters.put("confirmed", all.stream().filter(r -> r.status() == ServiceRequestStatus.CONFIRMED).count());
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

        Instant currentNow = now();
        boolean canDecline = viewerRole == AccountRole.VETERINARIAN && req.isInDeclineWindow(currentNow);
        Long declineRemainingSeconds = req.isInDeclineWindow(currentNow)
                ? Math.max(0L, Duration.between(currentNow, req.declineDeadline()).getSeconds())
                : null;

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
                req.acceptedAt(),
                req.declineDeadline(),
                req.confirmedAt(),
                req.declinedAt(),
                req.declineReason(),
                canDecline,
                declineRemainingSeconds,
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

    private boolean hasScheduleConflict(
            List<ServiceRequestItem> existing,
            Instant proposedStart,
            int durationMinutes,
            ServiceModality proposedModality,
            Long ignoreRequestId) {
        if (proposedStart == null) return false;
        Instant currentNow = now();
        Instant proposedEnd = proposedStart.plusSeconds(durationMinutes * 60L);
        int travelBufferMin = policyConfig.getHomeVisitTravelBufferMinutes();
        for (ServiceRequestItem item : existing) {
            if (ignoreRequestId != null && ignoreRequestId.equals(item.id())) continue;
            if (item.scheduledAt() == null) continue;
            if (item.status() == ServiceRequestStatus.PENDING
                    && item.expiresAt() != null
                    && !currentNow.isBefore(item.expiresAt())) {
                continue;
            }
            int itemDur = item.durationMinutes() != null ? item.durationMinutes() : DEFAULT_DURATION_MINUTES;
            Instant itemStart = item.scheduledAt();
            Instant itemEnd = itemStart.plusSeconds(itemDur * 60L);
            boolean needsTravelBuffer = proposedModality == ServiceModality.HOME_VISIT
                    || item.modality() == ServiceModality.HOME_VISIT;
            long bufferSec = needsTravelBuffer ? travelBufferMin * 60L : 0L;
            if (proposedStart.isBefore(itemEnd.plusSeconds(bufferSec))
                    && proposedEnd.isAfter(itemStart.minusSeconds(bufferSec))) {
                return true;
            }
        }
        return false;
    }

    private boolean hasManualBlockConflict(List<VetScheduleBlock> blocks, Instant slotStart, Instant slotEnd) {
        if (blocks == null || blocks.isEmpty() || slotStart == null || slotEnd == null) {
            return false;
        }
        for (VetScheduleBlock b : blocks) {
            if (slotStart.isBefore(b.endAt()) && slotEnd.isAfter(b.startAt())) {
                return true;
            }
        }
        return false;
    }

    private void recordOccurrence(
            ServiceRequestItem req,
            Long actorAccountId,
            String actorRole,
            ScheduleOccurrenceType type,
            String reason,
            Instant occurredAt) {
        Long hoursBefore = null;
        if (req.scheduledAt() != null && occurredAt != null) {
            hoursBefore = Duration.between(occurredAt, req.scheduledAt()).toHours();
        }
        occurrenceRepository.save(new ScheduleOccurrence(
                null,
                req.id(),
                actorAccountId,
                actorRole,
                type,
                cleanOptional(reason, 400),
                hoursBefore,
                occurredAt
        ));
    }

    private ScheduleOccurrenceType classifyCancellationOccurrence(ServiceRequestItem req, boolean isTutor, Instant currentNow) {
        if (isTutor) {
            if (req.status() == ServiceRequestStatus.SCHEDULED) {
                return ScheduleOccurrenceType.TUTOR_CANCELLED_IN_WINDOW;
            }
            if (req.status() == ServiceRequestStatus.CONFIRMED || req.status() == ServiceRequestStatus.ACCEPTED) {
                if (req.scheduledAt() != null) {
                    long hours = Duration.between(currentNow, req.scheduledAt()).toHours();
                    if (hours <= policyConfig.getNearStartCancelThresholdHours()) {
                        return ScheduleOccurrenceType.TUTOR_CANCELLED_NEAR_START;
                    }
                }
                return ScheduleOccurrenceType.TUTOR_CANCELLED_CONFIRMED;
            }
            return null;
        } else {
            if (req.status() == ServiceRequestStatus.CONFIRMED || req.status() == ServiceRequestStatus.ACCEPTED
                    || req.status() == ServiceRequestStatus.IN_PROGRESS) {
                return ScheduleOccurrenceType.VET_CANCELLED_CONFIRMED;
            }
            return null;
        }
    }

    private static String formatBrazilDateTime(Instant instant) {
        if (instant == null) return "";
        return BR_DATETIME_FMT.format(instant.atZone(BRAZIL_ZONE));
    }

    private boolean matchesBucket(ServiceRequestItem r, String bucket) {
        if (bucket == null || bucket.isBlank() || "all".equalsIgnoreCase(bucket)) return true;
        return switch (bucket.trim().toLowerCase()) {
            case "pending", "requests" -> r.status() == ServiceRequestStatus.PENDING;
            case "upcoming", "scheduled" -> r.status() == ServiceRequestStatus.ACCEPTED
                    || r.status() == ServiceRequestStatus.SCHEDULED
                    || r.status() == ServiceRequestStatus.CONFIRMED;
            case "confirmed" -> r.status() == ServiceRequestStatus.CONFIRMED;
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
