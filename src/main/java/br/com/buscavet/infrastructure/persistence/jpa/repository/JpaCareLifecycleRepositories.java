package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.enums.NotificationType;
import br.com.buscavet.domain.model.enums.PriceAdjustmentStatus;
import br.com.buscavet.domain.model.templates.ReputationSummary;
import br.com.buscavet.domain.model.templates.ServiceChatMessage;
import br.com.buscavet.domain.model.templates.ServiceRequestEvent;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import br.com.buscavet.domain.model.templates.ServiceRequestPriceAdjustment;
import br.com.buscavet.domain.model.templates.ServiceReview;
import br.com.buscavet.domain.model.templates.ServiceTravelSession;
import br.com.buscavet.domain.model.enums.TravelStatus;
import br.com.buscavet.domain.model.templates.UserNotification;
import br.com.buscavet.domain.repository.ServiceChatRepository;
import br.com.buscavet.domain.repository.ServiceRequestEventRepository;
import br.com.buscavet.domain.repository.ServiceRequestPriceAdjustmentRepository;
import br.com.buscavet.domain.repository.ServiceReviewRepository;
import br.com.buscavet.domain.repository.ServiceTravelRepository;
import br.com.buscavet.domain.repository.UserNotificationRepository;
import br.com.buscavet.infrastructure.persistence.jpa.entities.ServiceChatMessageEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.ServiceRequestEventEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.ServiceRequestPriceAdjustmentEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.ServiceReviewEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.ServiceTravelSessionEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.UserNotificationEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import io.quarkus.panache.common.Page;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@ApplicationScoped
public class JpaCareLifecycleRepositories implements
        ServiceRequestEventRepository,
        ServiceTravelRepository,
        ServiceChatRepository,
        ServiceReviewRepository,
        UserNotificationRepository,
        ServiceRequestPriceAdjustmentRepository {

    private final EventPanacheRepo eventRepo;
    private final TravelPanacheRepo travelRepo;
    private final ChatPanacheRepo chatRepo;
    private final ReviewPanacheRepo reviewRepo;
    private final NotificationPanacheRepo notificationRepo;
    private final PriceAdjustmentPanacheRepo priceAdjustmentRepo;
    private final ObjectMapper objectMapper;

    @Inject
    public JpaCareLifecycleRepositories(
            EventPanacheRepo eventRepo,
            TravelPanacheRepo travelRepo,
            ChatPanacheRepo chatRepo,
            ReviewPanacheRepo reviewRepo,
            NotificationPanacheRepo notificationRepo,
            PriceAdjustmentPanacheRepo priceAdjustmentRepo,
            ObjectMapper objectMapper) {
        this.eventRepo = eventRepo;
        this.travelRepo = travelRepo;
        this.chatRepo = chatRepo;
        this.reviewRepo = reviewRepo;
        this.notificationRepo = notificationRepo;
        this.priceAdjustmentRepo = priceAdjustmentRepo;
        this.objectMapper = objectMapper;
    }

    // ---- Events ----
    @Override
    public List<ServiceRequestEvent> findEventsByRequestId(Long requestId) {
        return eventRepo.list("requestId = ?1 order by createdAt asc, id asc", requestId)
                .stream()
                .map(this::toEvent)
                .toList();
    }

    @Override
    public ServiceRequestEvent save(ServiceRequestEvent event) {
        ServiceRequestEventEntity e = new ServiceRequestEventEntity();
        e.requestId = event.requestId();
        e.previousStatus = event.previousStatus() == null ? null : event.previousStatus().name();
        e.newStatus = event.newStatus().name();
        e.actorAccountId = event.actorAccountId();
        e.actorRole = event.actorRole();
        e.actorName = event.actorName();
        e.note = event.note();
        e.createdAt = event.createdAt();
        eventRepo.persist(e);
        eventRepo.flush();
        return toEvent(e);
    }

    private ServiceRequestEvent toEvent(ServiceRequestEventEntity e) {
        return new ServiceRequestEvent(
                e.id,
                e.requestId,
                e.previousStatus == null ? null : ServiceRequestStatus.fromStringOrLegacy(e.previousStatus),
                ServiceRequestStatus.fromStringOrLegacy(e.newStatus),
                e.actorAccountId,
                e.actorRole,
                e.actorName,
                e.note,
                e.createdAt
        );
    }

    // ---- Travel ----
    @Override
    public Optional<ServiceTravelSession> findTravelByRequestId(Long requestId) {
        return travelRepo.find("requestId", requestId).firstResultOptional().map(this::toTravel);
    }

    @Override
    public ServiceTravelSession save(ServiceTravelSession session) {
        ServiceTravelSessionEntity e = session.id() != null
                ? Optional.ofNullable(travelRepo.findById(session.id())).orElseGet(ServiceTravelSessionEntity::new)
                : travelRepo.find("requestId", session.requestId()).firstResultOptional().orElseGet(ServiceTravelSessionEntity::new);
        e.requestId = session.requestId();
        e.vetProfileId = session.vetProfileId();
        e.vetAccountId = session.vetAccountId();
        e.status = session.status().name();
        e.sharingActive = session.sharingActive();
        e.originLat = session.originLat();
        e.originLng = session.originLng();
        e.destinationLat = session.destinationLat();
        e.destinationLng = session.destinationLng();
        e.currentLat = session.currentLat();
        e.currentLng = session.currentLng();
        e.estimatedDistanceKm = session.estimatedDistanceKm();
        e.estimatedDurationMinutes = session.estimatedDurationMinutes();
        e.etaAt = session.etaAt();
        e.estimationMethod = session.estimationMethod();
        e.approximate = session.approximate();
        e.startedAt = session.startedAt();
        e.arrivedAt = session.arrivedAt();
        e.lastUpdatedAt = session.lastUpdatedAt();
        e.endedAt = session.endedAt();
        travelRepo.persist(e);
        travelRepo.flush();
        return toTravel(e);
    }

    private ServiceTravelSession toTravel(ServiceTravelSessionEntity e) {
        TravelStatus parsedStatus;
        try {
            parsedStatus = e.status != null ? TravelStatus.valueOf(e.status) : TravelStatus.NOT_STARTED;
        } catch (IllegalArgumentException ex) {
            parsedStatus = TravelStatus.NOT_STARTED;
        }
        return new ServiceTravelSession(
                e.id,
                e.requestId,
                e.vetProfileId,
                e.vetAccountId,
                parsedStatus,
                e.sharingActive,
                e.originLat,
                e.originLng,
                e.destinationLat,
                e.destinationLng,
                e.currentLat,
                e.currentLng,
                e.estimatedDistanceKm,
                e.estimatedDurationMinutes,
                e.etaAt,
                e.estimationMethod,
                e.approximate,
                e.startedAt,
                e.arrivedAt,
                e.lastUpdatedAt,
                e.endedAt
        );
    }

    // ---- Chat ----
    @Override
    public List<ServiceChatMessage> findByRequestId(Long requestId, Long afterId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        List<ServiceChatMessageEntity> list = afterId != null && afterId > 0
                ? chatRepo.find("requestId = ?1 and id > ?2 order by id asc", requestId, afterId).page(Page.of(0, safeLimit)).list()
                : chatRepo.find("requestId = ?1 order by id asc", requestId).page(Page.of(0, safeLimit)).list();
        return list.stream().map(this::toMessage).toList();
    }

    @Override
    public Optional<ServiceChatMessage> findLatestMessage(Long requestId) {
        return chatRepo.find("requestId = ?1 order by id desc", requestId)
                .firstResultOptional()
                .map(this::toMessage);
    }

    @Override
    public long countUnreadForRecipient(Long requestId, Long recipientAccountId) {
        return chatRepo.count("requestId = ?1 and senderAccountId <> ?2 and readByRecipient = false", requestId, recipientAccountId);
    }

    @Override
    public int markReadForRecipient(Long requestId, Long recipientAccountId, Instant readAt) {
        return chatRepo.update(
                "readByRecipient = true, readAt = ?1 where requestId = ?2 and senderAccountId <> ?3 and readByRecipient = false",
                readAt,
                requestId,
                recipientAccountId
        );
    }

    @Override
    public ServiceChatMessage save(ServiceChatMessage message) {
        ServiceChatMessageEntity e = new ServiceChatMessageEntity();
        e.requestId = message.requestId();
        e.senderAccountId = message.senderAccountId();
        e.senderRole = message.senderRole();
        e.senderName = message.senderName();
        e.content = message.content();
        e.readByRecipient = message.readByRecipient();
        e.readAt = message.readAt();
        e.createdAt = message.createdAt();
        chatRepo.persist(e);
        chatRepo.flush();
        return toMessage(e);
    }

    private ServiceChatMessage toMessage(ServiceChatMessageEntity e) {
        return new ServiceChatMessage(
                e.id,
                e.requestId,
                e.senderAccountId,
                e.senderRole,
                e.senderName,
                e.content,
                e.readByRecipient,
                e.readAt,
                e.createdAt
        );
    }

    // ---- Reviews ----
    @Override
    public List<ServiceReview> findReviewsByRequestId(Long requestId) {
        return reviewRepo.list("requestId = ?1 order by createdAt asc", requestId)
                .stream()
                .map(this::toReview)
                .toList();
    }

    @Override
    public Optional<ServiceReview> findByRequestIdAndReviewerAccountId(Long requestId, Long reviewerAccountId) {
        return reviewRepo.find("requestId = ?1 and reviewerAccountId = ?2", requestId, reviewerAccountId)
                .firstResultOptional()
                .map(this::toReview);
    }

    @Override
    public List<ServiceReview> findByTargetAccountIdAndTargetRole(Long targetAccountId, String targetRole) {
        return reviewRepo.list("targetAccountId = ?1 and targetRole = ?2 order by createdAt desc", targetAccountId, targetRole)
                .stream()
                .map(this::toReview)
                .toList();
    }

    @Override
    public ReputationSummary summarizeByTarget(Long targetAccountId, String targetRole) {
        if (targetAccountId == null || targetRole == null) {
            return ReputationSummary.empty();
        }
        Object[] row = reviewRepo.getEntityManager()
                .createQuery(
                        "select count(r.id), avg(r.overallRating) from ServiceReviewEntity r " +
                        "where r.targetAccountId = :targetId and r.targetRole = :targetRole and r.moderationStatus <> 'REMOVED'",
                        Object[].class
                )
                .setParameter("targetId", targetAccountId)
                .setParameter("targetRole", targetRole)
                .getSingleResult();
        long count = row != null && row[0] != null ? ((Number) row[0]).longValue() : 0L;
        if (count <= 0L) {
            return ReputationSummary.empty();
        }
        double rawAvg = row[1] != null ? ((Number) row[1]).doubleValue() : 0.0;
        double rounded = Math.round(rawAvg * 10.0) / 10.0;
        return new ReputationSummary(rounded, count, Map.of(1, 0L, 2, 0L, 3, 0L, 4, 0L, 5, 0L));
    }

    @Override
    public ServiceReview save(ServiceReview review) {
        ServiceReviewEntity e = review.id() != null
                ? Optional.ofNullable(reviewRepo.findById(review.id())).orElseGet(ServiceReviewEntity::new)
                : new ServiceReviewEntity();
        e.requestId = review.requestId();
        e.reviewerAccountId = review.reviewerAccountId();
        e.reviewerRole = review.reviewerRole();
        e.reviewerName = review.reviewerName();
        e.targetAccountId = review.targetAccountId();
        e.targetRole = review.targetRole();
        e.overallRating = review.overallRating();
        e.criteriaJson = writeCriteria(review.criteriaRatings());
        e.comment = review.comment();
        e.moderationStatus = review.moderationStatus();
        e.createdAt = review.createdAt();
        e.updatedAt = review.updatedAt();
        reviewRepo.persist(e);
        reviewRepo.flush();
        return toReview(e);
    }

    private ServiceReview toReview(ServiceReviewEntity e) {
        return new ServiceReview(
                e.id,
                e.requestId,
                e.reviewerAccountId,
                e.reviewerRole,
                e.reviewerName,
                e.targetAccountId,
                e.targetRole,
                e.overallRating,
                readCriteria(e.criteriaJson),
                e.comment,
                e.moderationStatus,
                e.createdAt,
                e.updatedAt
        );
    }

    // ---- Notifications ----
    @Override
    public List<UserNotification> findByRecipient(Long recipientAccountId, boolean unreadOnly, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 50));
        String query = unreadOnly
                ? "recipientAccountId = ?1 and read = false order by createdAt desc, id desc"
                : "recipientAccountId = ?1 order by createdAt desc, id desc";
        return notificationRepo.find(query, recipientAccountId)
                .page(Page.of(safePage, safeSize))
                .list()
                .stream()
                .map(this::toNotification)
                .toList();
    }

    @Override
    public long countUnreadByRecipient(Long recipientAccountId) {
        return notificationRepo.count("recipientAccountId = ?1 and read = false", recipientAccountId);
    }

    @Override
    public Optional<UserNotification> findByIdAndRecipient(Long id, Long recipientAccountId) {
        return notificationRepo.find("id = ?1 and recipientAccountId = ?2", id, recipientAccountId)
                .firstResultOptional()
                .map(this::toNotification);
    }

    @Override
    public boolean existsRecentUnread(Long recipientAccountId, NotificationType type, Long referenceRequestId, Instant since) {
        if (referenceRequestId == null) {
            return notificationRepo.count(
                    "recipientAccountId = ?1 and type = ?2 and read = false and createdAt >= ?3",
                    recipientAccountId, type.name(), since) > 0;
        }
        return notificationRepo.count(
                "recipientAccountId = ?1 and type = ?2 and referenceRequestId = ?3 and read = false and createdAt >= ?4",
                recipientAccountId, type.name(), referenceRequestId, since) > 0;
    }

    @Override
    public int markAllReadByRecipient(Long recipientAccountId, Instant readAt) {
        return notificationRepo.update(
                "read = true, readAt = ?1 where recipientAccountId = ?2 and read = false",
                readAt,
                recipientAccountId
        );
    }

    @Override
    public int markReadByRecipientAndTypeAndRequest(Long recipientAccountId, NotificationType type, Long referenceRequestId, Instant readAt) {
        if (recipientAccountId == null || type == null || referenceRequestId == null) {
            return 0;
        }
        return notificationRepo.update(
                "read = true, readAt = ?1 where recipientAccountId = ?2 and type = ?3 and referenceRequestId = ?4 and read = false",
                readAt,
                recipientAccountId,
                type.name(),
                referenceRequestId
        );
    }

    @Override
    public UserNotification save(UserNotification notification) {
        UserNotificationEntity e = notification.id() != null
                ? Optional.ofNullable(notificationRepo.findById(notification.id())).orElseGet(UserNotificationEntity::new)
                : new UserNotificationEntity();
        e.recipientAccountId = notification.recipientAccountId();
        e.type = notification.type().name();
        e.referenceRequestId = notification.referenceRequestId();
        e.title = notification.title();
        e.message = notification.message();
        e.read = notification.read();
        e.readAt = notification.readAt();
        e.createdAt = notification.createdAt();
        notificationRepo.persist(e);
        notificationRepo.flush();
        return toNotification(e);
    }

    private UserNotification toNotification(UserNotificationEntity e) {
        return new UserNotification(
                e.id,
                e.recipientAccountId,
                NotificationType.valueOf(e.type),
                e.referenceRequestId,
                e.title,
                e.message,
                e.read,
                e.readAt,
                e.createdAt
        );
    }

    private String writeCriteria(Map<String, Integer> criteria) {
        if (criteria == null || criteria.isEmpty()) return "{}";
        try {
            return objectMapper.writeValueAsString(criteria);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private Map<String, Integer> readCriteria(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Integer>>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }

    // ---- Price Adjustments ----
    @Override
    public List<ServiceRequestPriceAdjustment> findByServiceRequestId(Long serviceRequestId) {
        return priceAdjustmentRepo.list("serviceRequestId = ?1 order by requestedAt asc, id asc", serviceRequestId)
                .stream()
                .map(this::toPriceAdjustment)
                .toList();
    }

    @Override
    public Optional<ServiceRequestPriceAdjustment> findByIdAndServiceRequestId(Long id, Long serviceRequestId) {
        return priceAdjustmentRepo.find("id = ?1 and serviceRequestId = ?2", id, serviceRequestId)
                .firstResultOptional()
                .map(this::toPriceAdjustment);
    }

    @Override
    public long countPendingByServiceRequestId(Long serviceRequestId) {
        return priceAdjustmentRepo.count(
                "serviceRequestId = ?1 and status = ?2",
                serviceRequestId,
                PriceAdjustmentStatus.PENDING.name()
        );
    }

    @Override
    public BigDecimal sumApprovedAmountByServiceRequestId(Long serviceRequestId) {
        return sumAmountByStatus(serviceRequestId, PriceAdjustmentStatus.APPROVED);
    }

    @Override
    public BigDecimal sumPendingAmountByServiceRequestId(Long serviceRequestId) {
        return sumAmountByStatus(serviceRequestId, PriceAdjustmentStatus.PENDING);
    }

    private BigDecimal sumAmountByStatus(Long serviceRequestId, PriceAdjustmentStatus status) {
        BigDecimal sum = priceAdjustmentRepo.getEntityManager()
                .createQuery(
                        "select coalesce(sum(a.amount), 0) from ServiceRequestPriceAdjustmentEntity a " +
                        "where a.serviceRequestId = :reqId and a.status = :status",
                        BigDecimal.class
                )
                .setParameter("reqId", serviceRequestId)
                .setParameter("status", status.name())
                .getSingleResult();
        return (sum == null ? BigDecimal.ZERO : sum).setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    public ServiceRequestPriceAdjustment save(ServiceRequestPriceAdjustment adjustment) {
        ServiceRequestPriceAdjustmentEntity e = adjustment.id() != null
                ? Optional.ofNullable(priceAdjustmentRepo.findById(adjustment.id())).orElseGet(ServiceRequestPriceAdjustmentEntity::new)
                : new ServiceRequestPriceAdjustmentEntity();
        e.serviceRequestId = adjustment.serviceRequestId();
        e.requestedByVetAccountId = adjustment.requestedByVetAccountId();
        e.amount = adjustment.amount().setScale(2, RoundingMode.HALF_UP);
        e.description = adjustment.description();
        e.justification = adjustment.justification();
        e.status = adjustment.status().name();
        e.requestedAt = adjustment.requestedAt();
        e.respondedAt = adjustment.respondedAt();
        e.respondedByAccountId = adjustment.respondedByAccountId();
        priceAdjustmentRepo.persist(e);
        priceAdjustmentRepo.flush();
        return toPriceAdjustment(e);
    }

    private ServiceRequestPriceAdjustment toPriceAdjustment(ServiceRequestPriceAdjustmentEntity e) {
        return new ServiceRequestPriceAdjustment(
                e.id,
                e.serviceRequestId,
                e.requestedByVetAccountId,
                e.amount == null ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) : e.amount.setScale(2, RoundingMode.HALF_UP),
                e.description,
                e.justification,
                PriceAdjustmentStatus.valueOf(e.status),
                e.requestedAt,
                e.respondedAt,
                e.respondedByAccountId,
                e.version == null ? 0L : e.version
        );
    }

    @ApplicationScoped
    public static class EventPanacheRepo implements PanacheRepository<ServiceRequestEventEntity> {}

    @ApplicationScoped
    public static class TravelPanacheRepo implements PanacheRepository<ServiceTravelSessionEntity> {}

    @ApplicationScoped
    public static class ChatPanacheRepo implements PanacheRepository<ServiceChatMessageEntity> {}

    @ApplicationScoped
    public static class ReviewPanacheRepo implements PanacheRepository<ServiceReviewEntity> {}

    @ApplicationScoped
    public static class NotificationPanacheRepo implements PanacheRepository<UserNotificationEntity> {}

    @ApplicationScoped
    public static class PriceAdjustmentPanacheRepo implements PanacheRepository<ServiceRequestPriceAdjustmentEntity> {}
}
