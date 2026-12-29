package br.com.buscavet.infrastructure.scheduler;

import br.com.buscavet.application.service.ServiceRequestLifecycleService;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;

/**
 * Periodic persistent scheduler that:
 * 1) Automatically promotes accepted scheduled appointments to CONFIRMED once declineDeadline is reached.
 * 2) Automatically expires unanswered PENDING requests past expiresAt and frees their reserved slots.
 *
 * Idempotent and multi-instance safe (backed by database state checks and JPA @Version optimistic locking).
 */
@ApplicationScoped
@Slf4j
public class ScheduleConfirmationJob {

    private final ServiceRequestLifecycleService lifecycleService;

    @Inject
    public ScheduleConfirmationJob(ServiceRequestLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    @Scheduled(every = "${buscavet.schedule.confirmation-poll-every:30s}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    public void processDueSchedules() {
        try {
            int confirmed = lifecycleService.confirmDueScheduledAppointments();
            int expired = lifecycleService.expireOverduePendingRequests();
            if (confirmed > 0 || expired > 0) {
                log.info("SCHEDULE_JOB_PROCESSED confirmed={} expired={}", confirmed, expired);
            }
        } catch (Exception ex) {
            log.warn("SCHEDULE_JOB_ERROR errorType={}", ex.getClass().getSimpleName());
        }
    }
}
