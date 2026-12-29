package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.ScheduleOccurrence;

import java.util.List;

public interface ScheduleOccurrenceRepository {
    ScheduleOccurrence save(ScheduleOccurrence occurrence);
    List<ScheduleOccurrence> findByServiceRequestId(Long serviceRequestId);
    List<ScheduleOccurrence> findByActorAccountId(Long actorAccountId);
}
