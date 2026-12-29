package br.com.buscavet.domain.model.enums;

import java.util.EnumSet;
import java.util.Set;

/**
 * Explicit lifecycle state machine for a veterinary service request / scheduled appointment.
 *
 * Flow summary:
 * - Immediate care: PENDING -> ACCEPTED -> IN_PROGRESS -> COMPLETED (or REJECTED/CANCELLED/EXPIRED/NO_SHOW)
 * - Scheduled appointment:
 *     PENDING -> SCHEDULED (vet accepted, decline window active)
 *     SCHEDULED -> DECLINED (vet withdrew within declineDeadline)
 *     SCHEDULED -> CONFIRMED (automatic confirmation once now >= declineDeadline)
 *     SCHEDULED / CONFIRMED -> IN_PROGRESS -> COMPLETED (or CANCELLED / NO_SHOW)
 */
public enum ServiceRequestStatus {
    PENDING,
    ACCEPTED,
    SCHEDULED,
    CONFIRMED,
    DECLINED,
    IN_PROGRESS,
    COMPLETED,
    REJECTED,
    CANCELLED,
    EXPIRED,
    NO_SHOW;

    public Set<ServiceRequestStatus> allowedNextStates() {
        return switch (this) {
            case PENDING -> EnumSet.of(ACCEPTED, SCHEDULED, CONFIRMED, REJECTED, CANCELLED, EXPIRED);
            case ACCEPTED -> EnumSet.of(SCHEDULED, CONFIRMED, IN_PROGRESS, CANCELLED, NO_SHOW);
            case SCHEDULED -> EnumSet.of(CONFIRMED, DECLINED, IN_PROGRESS, CANCELLED, NO_SHOW);
            case CONFIRMED -> EnumSet.of(IN_PROGRESS, CANCELLED, NO_SHOW);
            case IN_PROGRESS -> EnumSet.of(COMPLETED, CANCELLED);
            case COMPLETED, REJECTED, DECLINED, CANCELLED, EXPIRED, NO_SHOW -> EnumSet.noneOf(ServiceRequestStatus.class);
        };
    }

    public boolean canTransitionTo(ServiceRequestStatus target) {
        return target != null && allowedNextStates().contains(target);
    }

    public boolean isTerminal() {
        return allowedNextStates().isEmpty();
    }

    public boolean isActiveScheduleSlot() {
        return this == ACCEPTED || this == SCHEDULED || this == CONFIRMED || this == IN_PROGRESS;
    }

    public boolean revealsFullAddress() {
        return this == ACCEPTED || this == SCHEDULED || this == CONFIRMED || this == IN_PROGRESS || this == COMPLETED || this == NO_SHOW;
    }

    public boolean allowsChatRead() {
        return this != PENDING && this != REJECTED && this != EXPIRED;
    }

    public boolean allowsChatSend() {
        return this == ACCEPTED || this == SCHEDULED || this == CONFIRMED || this == IN_PROGRESS;
    }

    public boolean allowsTravelTracking() {
        return this == ACCEPTED || this == SCHEDULED || this == CONFIRMED || this == IN_PROGRESS;
    }

    public boolean allowsPriceAdjustments() {
        return this == ACCEPTED || this == SCHEDULED || this == CONFIRMED || this == IN_PROGRESS;
    }

    public static ServiceRequestStatus fromStringOrLegacy(String raw) {
        if (raw == null || raw.isBlank()) {
            return PENDING;
        }
        String normalized = raw.trim().toUpperCase();
        return switch (normalized) {
            case "PENDENTE", "PENDING" -> PENDING;
            case "ACEITO", "ACCEPTED" -> ACCEPTED;
            case "AGENDADO", "SCHEDULED" -> SCHEDULED;
            case "CONFIRMADO", "CONFIRMED" -> CONFIRMED;
            case "DESISTIDO", "DECLINED" -> DECLINED;
            case "EM_ANDAMENTO", "IN_PROGRESS" -> IN_PROGRESS;
            case "CONCLUIDO", "COMPLETED" -> COMPLETED;
            case "RECUSADO", "REJECTED" -> REJECTED;
            case "CANCELADO", "CANCELLED" -> CANCELLED;
            case "EXPIRADO", "EXPIRED" -> EXPIRED;
            case "AUSENCIA", "NO_SHOW" -> NO_SHOW;
            default -> throw new IllegalArgumentException("Status de atendimento inválido: " + raw);
        };
    }
}
