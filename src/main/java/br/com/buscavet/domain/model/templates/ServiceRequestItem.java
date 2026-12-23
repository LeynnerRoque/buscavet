package br.com.buscavet.domain.model.templates;

import br.com.buscavet.domain.model.enums.ServiceModality;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import br.com.buscavet.domain.model.enums.ServiceUrgency;

import java.time.Instant;

/**
 * Unified aggregate representing a veterinary care lifecycle while explicitly distinguishing:
 * 1) Chamado (request metadata, pet, specialty, reason, decision)
 * 2) Agendamento (modality, urgency, scheduled/confirmed slot, masked vs full address)
 * 3) Atendimento (execution timestamps, estimated value, optimistic lock version)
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
        Double estimatedValue,
        ServiceRequestStatus status,
        Instant requestedAt,
        long version
) {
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
                180.0,
                ServiceRequestStatus.fromStringOrLegacy(status),
                requestedAt,
                0L
        );
    }
}
