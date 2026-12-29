package br.com.buscavet.application.service;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.time.Instant;

/**
 * Single centralized configuration and calculator for appointment scheduling policies:
 * - Post-acceptance decline windows (4h / 8h / 12h based on appointment lead time)
 * - Home-visit travel buffer minutes around scheduled visits
 * - Pending request response expiration hours
 * - Near-start cancellation threshold for occurrence classification
 */
@ApplicationScoped
public class SchedulePolicyConfig {

    private final long shortLeadThresholdHours;
    private final long mediumLeadThresholdHours;
    private final long shortDeclineWindowHours;
    private final long mediumDeclineWindowHours;
    private final long longDeclineWindowHours;
    private final int homeVisitTravelBufferMinutes;
    private final long pendingScheduleExpirationHours;
    private final long nearStartCancelThresholdHours;

    @Inject
    public SchedulePolicyConfig(
            @ConfigProperty(name = "buscavet.schedule.lead-threshold.short-hours", defaultValue = "24") long shortLeadThresholdHours,
            @ConfigProperty(name = "buscavet.schedule.lead-threshold.medium-hours", defaultValue = "72") long mediumLeadThresholdHours,
            @ConfigProperty(name = "buscavet.schedule.decline-window.short-hours", defaultValue = "4") long shortDeclineWindowHours,
            @ConfigProperty(name = "buscavet.schedule.decline-window.medium-hours", defaultValue = "8") long mediumDeclineWindowHours,
            @ConfigProperty(name = "buscavet.schedule.decline-window.long-hours", defaultValue = "12") long longDeclineWindowHours,
            @ConfigProperty(name = "buscavet.schedule.home-visit-travel-buffer-minutes", defaultValue = "30") int homeVisitTravelBufferMinutes,
            @ConfigProperty(name = "buscavet.schedule.pending-expiration-hours", defaultValue = "24") long pendingScheduleExpirationHours,
            @ConfigProperty(name = "buscavet.schedule.near-start-cancel-threshold-hours", defaultValue = "6") long nearStartCancelThresholdHours) {
        this.shortLeadThresholdHours = Math.max(1L, shortLeadThresholdHours);
        this.mediumLeadThresholdHours = Math.max(this.shortLeadThresholdHours + 1L, mediumLeadThresholdHours);
        this.shortDeclineWindowHours = Math.max(1L, shortDeclineWindowHours);
        this.mediumDeclineWindowHours = Math.max(1L, mediumDeclineWindowHours);
        this.longDeclineWindowHours = Math.max(1L, longDeclineWindowHours);
        this.homeVisitTravelBufferMinutes = Math.max(0, homeVisitTravelBufferMinutes);
        this.pendingScheduleExpirationHours = Math.max(1L, pendingScheduleExpirationHours);
        this.nearStartCancelThresholdHours = Math.max(1L, nearStartCancelThresholdHours);
    }

    /**
     * Computes the server-authoritative decline deadline based on lead time between acceptance and scheduled start:
     * - leadTime <= 24h (next day): 4 hours
     * - 24h < leadTime <= 72h (2 to 3 days): 8 hours
     * - leadTime > 72h (more than 3 days): 12 hours
     * Never extends beyond the scheduled appointment start itself.
     */
    public Instant computeDeclineDeadline(Instant acceptedAt, Instant scheduledAt) {
        if (acceptedAt == null || scheduledAt == null) {
            return null;
        }
        if (!scheduledAt.isAfter(acceptedAt)) {
            return acceptedAt;
        }
        Duration leadTime = Duration.between(acceptedAt, scheduledAt);
        long windowHours = declineWindowHoursForLeadTime(leadTime);
        Instant candidate = acceptedAt.plus(Duration.ofHours(windowHours));
        return candidate.isAfter(scheduledAt) ? scheduledAt : candidate;
    }

    public long declineWindowHoursForLeadTime(Duration leadTime) {
        if (leadTime == null || leadTime.isNegative() || leadTime.isZero()) {
            return shortDeclineWindowHours;
        }
        long leadSeconds = leadTime.getSeconds();
        if (leadSeconds <= shortLeadThresholdHours * 3600L) {
            return shortDeclineWindowHours;
        }
        if (leadSeconds <= mediumLeadThresholdHours * 3600L) {
            return mediumDeclineWindowHours;
        }
        return longDeclineWindowHours;
    }

    public int getHomeVisitTravelBufferMinutes() {
        return homeVisitTravelBufferMinutes;
    }

    public long getPendingScheduleExpirationHours() {
        return pendingScheduleExpirationHours;
    }

    public long getNearStartCancelThresholdHours() {
        return nearStartCancelThresholdHours;
    }
}
