package br.com.buscavet.domain.model.templates;

import br.com.buscavet.domain.model.enums.ServiceModality;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import br.com.buscavet.domain.model.enums.ServiceUrgency;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

/**
 * Unified aggregate representing a veterinary care lifecycle while explicitly distinguishing:
 * 1) Chamado (request metadata, pet, specialty, reason, decision)
 * 2) Agendamento (modality, urgency, scheduled/confirmed slot, masked vs full address)
 * 3) Atendimento (execution timestamps, contracted original price, final closed price, optimistic lock version)
 */
public record ServiceRequestItem(
        Long id,
        Long vetProfileId,
        Long vetAccountId,
        Long tutorAccountId,
        Long petId,
        String tutorName,
        String petName,
        String petSpecies,
        String specialty,
        String serviceType,
        ServiceModality modality,
        ServiceUrgency urgency,
        String insuranceName,
        String reason,
        String notes,
        String serviceRegion,
        String serviceAddress,
        String serviceAccessNotes,
        Double serviceLatitude,
        Double serviceLongitude,
        Double searchLatitude,
        Double searchLongitude,
        Instant scheduledAt,
        Integer durationMinutes,
        Instant confirmedAt,
        Instant startedAt,
        Instant completedAt,
        Instant cancelledAt,
        Instant expiresAt,
        String rejectionReason,
        String cancellationReason,
        BigDecimal originalPrice,
        BigDecimal finalPrice,
        Double estimatedValue,
        ServiceRequestStatus status,
        Instant requestedAt,
        long version
) {
    public ServiceRequestItem {
        originalPrice = originalPrice == null ? null : originalPrice.setScale(2, RoundingMode.HALF_UP);
        finalPrice = finalPrice == null ? null : finalPrice.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Effective contracted base price (uses immutable originalPrice snapshot; falls back to legacy estimatedValue only for pre-existing records).
     */
    public BigDecimal effectiveOriginalPrice() {
        if (originalPrice != null) {
            return originalPrice;
        }
        if (estimatedValue != null && Double.isFinite(estimatedValue) && estimatedValue >= 0.0) {
            return BigDecimal.valueOf(estimatedValue).setScale(2, RoundingMode.HALF_UP);
        }
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * True only when a veterinarian actually accepted this request (excludes PENDING, REJECTED, EXPIRED,
     * and requests cancelled before any veterinarian accepted them).
     */
    public boolean hasConfirmedVetAcceptance() {
        if (status == null || !status.allowsChatRead()) {
            return false;
        }
        if (status == ServiceRequestStatus.CANCELLED && confirmedAt == null) {
            return false;
        }
        return true;
    }

    /**
     * True only while the accepted appointment is actively open for live messaging (ACCEPTED, SCHEDULED, IN_PROGRESS).
     */
    public boolean hasActiveChat() {
        return hasConfirmedVetAcceptance() && status.allowsChatSend();
    }

    public ServiceRequestItem(
            Long id,
            Long vetProfileId,
            String tutorName,
            String petName,
            String petSpecies,
            String serviceType,
            String insuranceName,
            String notes,
            String status,
            Instant requestedAt
    ) {
        this(
                id,
                vetProfileId,
                null,
                null,
                null,
                tutorName,
                petName,
                petSpecies,
                serviceType,
                serviceType,
                ServiceModality.CLINIC,
                ServiceUrgency.IMMEDIATE,
                insuranceName,
                serviceType,
                notes,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                45,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                ServiceRequestStatus.fromStringOrLegacy(status),
                requestedAt,
                0L
        );
    }
}
