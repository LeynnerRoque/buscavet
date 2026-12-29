package br.com.buscavet.application.dto;

import br.com.buscavet.domain.model.templates.DaySchedule;
import br.com.buscavet.domain.model.templates.ReputationSummary;
import br.com.buscavet.domain.model.templates.ScheduleOccurrence;
import br.com.buscavet.domain.model.templates.ServiceChatMessage;
import br.com.buscavet.domain.model.templates.ServiceRequestEvent;
import br.com.buscavet.domain.model.templates.ServiceRequestPriceAdjustment;
import br.com.buscavet.domain.model.templates.ServiceReview;
import br.com.buscavet.domain.model.templates.ServiceTravelSession;
import br.com.buscavet.domain.model.templates.UserNotification;
import br.com.buscavet.domain.model.templates.VetScheduleBlock;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class CareLifecycleDtos {
        private CareLifecycleDtos() {
        }

        // ---- Requests & Scheduling ----
        public record CreateCareRequest(
                        Long vetProfileId,
                        Long petId,
                        String petName,
                        String petSpecies,
                        String specialty,
                        String modality,
                        String urgency,
                        String scheduledAt,
                        Integer durationMinutes,
                        String reason,
                        String notes,
                        String insuranceName,
                        String serviceRegion,
                        String serviceAddress,
                        String serviceAccessNotes,
                        Double serviceLatitude,
                        Double serviceLongitude,
                        Double searchLatitude,
                        Double searchLongitude,
                        Integer expiresInSeconds) {
        }

        public record AcceptCareRequest(
                        String scheduledAt,
                        Double estimatedValue,
                        String note) {
        }

        public record ReasonPayload(
                        String reason) {
        }

        public record CompleteCareRequest(
                        Double estimatedValue,
                        String note) {
        }

        public record AvailableSlot(
                        String startIso,
                        String endIso,
                        String label,
                        boolean available,
                        String status) {
                public AvailableSlot(String startIso, String endIso, String label, boolean available) {
                        this(startIso, endIso, label, available, available ? "AVAILABLE" : "OCCUPIED");
                }
        }

        public record AvailabilityResponse(
                        Long vetProfileId,
                        String date,
                        boolean open24Hours,
                        int durationMinutes,
                        List<AvailableSlot> slots) {
        }

        public record CalendarDayAvailability(
                        String date,
                        boolean workingDay,
                        int totalSlots,
                        int availableSlots,
                        int occupiedSlots,
                        int blockedSlots,
                        String dayStatus,
                        String nextAvailableSlotIso,
                        String nextAvailableLabel) {
        }

        public record CalendarPeriodAvailabilityResponse(
                        Long vetProfileId,
                        String fromDate,
                        String toDate,
                        String modality,
                        boolean open24Hours,
                        int slotDurationMinutes,
                        int travelBufferMinutes,
                        AvailableSlot nextAvailable,
                        List<CalendarDayAvailability> days) {
        }

        public record CreateScheduleBlockRequest(
                        String startAt,
                        String endAt,
                        Boolean allDay,
                        String reason) {
        }

        public record VetScheduleBlockResponse(
                        Long id,
                        Long vetProfileId,
                        Instant startAt,
                        Instant endAt,
                        boolean allDay,
                        String reason,
                        Instant createdAt) {
                public static VetScheduleBlockResponse fromDomain(VetScheduleBlock b) {
                        return new VetScheduleBlockResponse(
                                        b.id(),
                                        b.vetProfileId(),
                                        b.startAt(),
                                        b.endAt(),
                                        b.allDay(),
                                        b.reason(),
                                        b.createdAt());
                }
        }

        public record ScheduleOccurrenceResponse(
                        Long id,
                        Long serviceRequestId,
                        Long actorAccountId,
                        String actorRole,
                        String occurrenceType,
                        String reason,
                        Long hoursBeforeAppointment,
                        Instant occurredAt) {
                public static ScheduleOccurrenceResponse fromDomain(ScheduleOccurrence o) {
                        return new ScheduleOccurrenceResponse(
                                        o.id(),
                                        o.serviceRequestId(),
                                        o.actorAccountId(),
                                        o.actorRole(),
                                        o.occurrenceType().name(),
                                        o.reason(),
                                        o.hoursBeforeAppointment(),
                                        o.occurredAt());
                }
        }

        public record VetCalendarResponse(
                        Long vetProfileId,
                        String fromDate,
                        String toDate,
                        boolean open24Hours,
                        List<DaySchedule> weeklySchedule,
                        List<CareRequestSummary> appointments,
                        List<VetScheduleBlockResponse> blocks,
                        Map<String, Long> counters) {
        }

        public record TutorCalendarResponse(
                        String fromDate,
                        String toDate,
                        List<CareRequestSummary> appointments,
                        Map<String, Long> counters) {
        }

        public record CareEventResponse(
                        Long id,
                        String previousStatus,
                        String newStatus,
                        String actorRole,
                        String actorName,
                        String note,
                        Instant createdAt) {
                public static CareEventResponse fromDomain(ServiceRequestEvent e) {
                        return new CareEventResponse(
                                        e.id(),
                                        e.previousStatus() == null ? null : e.previousStatus().name(),
                                        e.newStatus().name(),
                                        e.actorRole(),
                                        e.actorName(),
                                        e.note(),
                                        e.createdAt());
                }
        }

        public record CareRequestSummary(
                        Long id,
                        Long vetProfileId,
                        Long vetAccountId,
                        String vetName,
                        String vetCrmv,
                        String vetCity,
                        String vetPhotoUrl,
                        Double vetAverageRating,
                        Long vetReviewCount,
                        Double vetLatitude,
                        Double vetLongitude,
                        Long tutorAccountId,
                        String tutorName,
                        String tutorPhotoUrl,
                        Double tutorAverageRating,
                        Long tutorReviewCount,
                        Long petId,
                        String petName,
                        String petSpecies,
                        String petPhotoUrl,
                        String specialty,
                        String modality,
                        String urgency,
                        String status,
                        String reason,
                        String notes,
                        String insuranceName,
                        String serviceRegion,
                        String serviceAddress,
                        String serviceAccessNotes,
                        boolean addressRevealed,
                        Double serviceLatitude,
                        Double serviceLongitude,
                        Double searchLatitude,
                        Double searchLongitude,
                        Double approxDistanceKm,
                        Instant scheduledAt,
                        Integer durationMinutes,
                        Instant acceptedAt,
                        Instant declineDeadline,
                        Instant confirmedAt,
                        Instant declinedAt,
                        String declineReason,
                        boolean canDecline,
                        Long declineRemainingSeconds,
                        Instant startedAt,
                        Instant completedAt,
                        Instant cancelledAt,
                        Instant expiresAt,
                        String rejectionReason,
                        String cancellationReason,
                        BigDecimal originalPrice,
                        BigDecimal approvedAdjustmentsTotal,
                        BigDecimal pendingAdjustmentsTotal,
                        BigDecimal currentApprovedTotal,
                        BigDecimal finalPrice,
                        long pendingAdjustmentsCount,
                        Double estimatedValue,
                        Instant requestedAt,
                        long unreadMessages,
                        String lastMessagePreview,
                        Instant lastMessageAt,
                        boolean canChat,
                        boolean canSendChat,
                        boolean canReview,
                        boolean viewerHasReviewed) {
        }

        public record CareRequestDetailResponse(
                        CareRequestSummary request,
                        List<CareEventResponse> events,
                        TravelSessionResponse travel,
                        List<ReviewResponse> reviews,
                        List<PriceAdjustmentResponse> priceAdjustments) {
        }

        // ---- Price Adjustments ----
        public record CreatePriceAdjustmentRequest(
                        BigDecimal amount,
                        String description,
                        String justification) {
        }

        public record PriceAdjustmentResponse(
                        Long id,
                        Long serviceRequestId,
                        Long requestedByVetAccountId,
                        String requestedByVetName,
                        BigDecimal amount,
                        String description,
                        String justification,
                        String status,
                        Instant requestedAt,
                        Instant respondedAt,
                        Long respondedByAccountId,
                        String respondedByName,
                        BigDecimal currentApprovedTotal) {
                public static PriceAdjustmentResponse fromDomain(
                                ServiceRequestPriceAdjustment a,
                                String vetName,
                                String responderName,
                                BigDecimal currentApprovedTotal) {
                        return new PriceAdjustmentResponse(
                                        a.id(),
                                        a.serviceRequestId(),
                                        a.requestedByVetAccountId(),
                                        vetName,
                                        a.amount(),
                                        a.description(),
                                        a.justification(),
                                        a.status().name(),
                                        a.requestedAt(),
                                        a.respondedAt(),
                                        a.respondedByAccountId(),
                                        responderName,
                                        currentApprovedTotal);
                }
        }

        public record PriceAdjustmentsResponse(
                        Long serviceRequestId,
                        BigDecimal originalPrice,
                        BigDecimal approvedAdjustmentsTotal,
                        BigDecimal pendingAdjustmentsTotal,
                        BigDecimal currentApprovedTotal,
                        BigDecimal finalPrice,
                        long pendingCount,
                        List<PriceAdjustmentResponse> items) {
        }

        public record PagedCareRequestsResponse(
                        List<CareRequestSummary> items,
                        int page,
                        int size,
                        long totalItems,
                        int totalPages,
                        Map<String, Long> counters,
                        double estimatedEarnings) {
        }

        // ---- Travel ----
        public record StartTravelRequest(
                        Double currentLat,
                        Double currentLng,
                        boolean shareLocation) {
        }

        public record UpdateTravelLocationRequest(
                        Double latitude,
                        Double longitude) {
        }

        public record UpdateTravelEtaRequest(
                        Integer etaMinutes,
                        String etaAtIso) {
        }

        public record TravelSessionResponse(
                        Long id,
                        Long requestId,
                        String status,
                        boolean sharingActive,
                        Double originLat,
                        Double originLng,
                        Double destinationLat,
                        Double destinationLng,
                        Double currentLat,
                        Double currentLng,
                        Double estimatedDistanceKm,
                        Integer estimatedDurationMinutes,
                        Instant etaAt,
                        String estimationMethod,
                        boolean approximate,
                        Instant startedAt,
                        Instant arrivedAt,
                        Instant lastUpdatedAt,
                        Instant endedAt) {
                public static TravelSessionResponse fromDomain(ServiceTravelSession s, boolean exposeCurrentCoords) {
                        return new TravelSessionResponse(
                                        s.id(),
                                        s.requestId(),
                                        s.status().name(),
                                        s.sharingActive(),
                                        s.originLat(),
                                        s.originLng(),
                                        s.destinationLat(),
                                        s.destinationLng(),
                                        exposeCurrentCoords && s.sharingActive() ? s.currentLat() : null,
                                        exposeCurrentCoords && s.sharingActive() ? s.currentLng() : null,
                                        s.estimatedDistanceKm(),
                                        s.estimatedDurationMinutes(),
                                        s.etaAt(),
                                        s.estimationMethod(),
                                        s.approximate(),
                                        s.startedAt(),
                                        s.arrivedAt(),
                                        s.lastUpdatedAt(),
                                        s.endedAt());
                }
        }

        // ---- Chat ----
        public record SendChatMessageRequest(
                        String content) {
        }

        public record ChatMessageResponse(
                        Long id,
                        Long requestId,
                        Long senderAccountId,
                        String senderRole,
                        String senderName,
                        String content,
                        boolean mine,
                        boolean readByRecipient,
                        Instant readAt,
                        Instant createdAt) {
                public static ChatMessageResponse fromDomain(ServiceChatMessage m, Long viewerAccountId) {
                        return new ChatMessageResponse(
                                        m.id(),
                                        m.requestId(),
                                        m.senderAccountId(),
                                        m.senderRole(),
                                        m.senderName(),
                                        m.content(),
                                        viewerAccountId != null && viewerAccountId.equals(m.senderAccountId()),
                                        m.readByRecipient(),
                                        m.readAt(),
                                        m.createdAt());
                }
        }

        public record ChatMessagesPageResponse(
                        Long requestId,
                        boolean canSend,
                        long unreadCount,
                        List<ChatMessageResponse> messages) {
        }

        // ---- Reviews ----
        public record CreateReviewRequest(
                        Integer overallRating,
                        Map<String, Integer> criteriaRatings,
                        String comment) {
        }

        public record ReviewResponse(
                        Long id,
                        Long requestId,
                        String petName,
                        String reviewerRole,
                        String reviewerName,
                        String targetRole,
                        int overallRating,
                        String ratingLabel,
                        Map<String, Integer> criteriaRatings,
                        String comment,
                        String moderationStatus,
                        Instant createdAt,
                        Instant updatedAt) {
                public static String ratingLabelFor(int rating) {
                        return switch (rating) {
                                case 1 -> "Muito ruim";
                                case 2 -> "Ruim";
                                case 3 -> "Regular";
                                case 4 -> "Bom";
                                case 5 -> "Excelente";
                                default -> "Regular";
                        };
                }

                public static ReviewResponse fromDomain(ServiceReview r) {
                        return fromDomain(r, null);
                }

                public static ReviewResponse fromDomain(ServiceReview r, String petName) {
                        return new ReviewResponse(
                                        r.id(),
                                        r.requestId(),
                                        petName,
                                        r.reviewerRole(),
                                        r.reviewerName(),
                                        r.targetRole(),
                                        r.overallRating(),
                                        ratingLabelFor(r.overallRating()),
                                        r.criteriaRatings(),
                                        "FLAGGED".equals(r.moderationStatus()) ? "" : r.comment(),
                                        r.moderationStatus(),
                                        r.createdAt(),
                                        r.updatedAt());
                }
        }

        public record ReputationResponse(
                        double averageRating,
                        long reviewCount,
                        Map<Integer, Long> distribution,
                        List<ReviewResponse> reviews) {
                public static ReputationResponse of(ReputationSummary summary, List<ServiceReview> reviews) {
                        return ofResponses(summary, reviews.stream().map(ReviewResponse::fromDomain).toList());
                }

                public static ReputationResponse ofResponses(ReputationSummary summary, List<ReviewResponse> reviews) {
                        return new ReputationResponse(
                                        summary.averageRating(),
                                        summary.reviewCount(),
                                        summary.distribution(),
                                        reviews);
                }
        }

        // ---- Notifications ----
        public record NotificationResponse(
                        Long id,
                        String type,
                        Long referenceRequestId,
                        String title,
                        String message,
                        boolean read,
                        Instant readAt,
                        Instant createdAt) {
                public static NotificationResponse fromDomain(UserNotification n) {
                        return new NotificationResponse(
                                        n.id(),
                                        n.type().name(),
                                        n.referenceRequestId(),
                                        n.title(),
                                        n.message(),
                                        n.read(),
                                        n.readAt(),
                                        n.createdAt());
                }
        }

        public record NotificationsPageResponse(
                        List<NotificationResponse> items,
                        long unreadCount,
                        int page,
                        int size) {
        }
}
