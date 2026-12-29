package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.enums.ScheduleOccurrenceType;
import br.com.buscavet.domain.model.templates.ScheduleOccurrence;
import br.com.buscavet.domain.model.templates.VetScheduleBlock;
import br.com.buscavet.domain.repository.ScheduleOccurrenceRepository;
import br.com.buscavet.domain.repository.VetScheduleBlockRepository;
import br.com.buscavet.infrastructure.persistence.jpa.entities.ScheduleOccurrenceEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.VetScheduleBlockEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class JpaScheduleRepositories implements VetScheduleBlockRepository, ScheduleOccurrenceRepository {

    private final BlockPanacheRepo blockRepo;
    private final OccurrencePanacheRepo occurrenceRepo;

    @Inject
    public JpaScheduleRepositories(BlockPanacheRepo blockRepo, OccurrencePanacheRepo occurrenceRepo) {
        this.blockRepo = blockRepo;
        this.occurrenceRepo = occurrenceRepo;
    }

    @Override
    public List<VetScheduleBlock> findOverlapping(Long vetProfileId, Instant rangeStart, Instant rangeEnd) {
        return blockRepo.list(
                        "vetProfileId = ?1 and startAt < ?2 and endAt > ?3 order by startAt asc",
                        vetProfileId, rangeEnd, rangeStart
                ).stream()
                .map(this::toBlock)
                .toList();
    }

    @Override
    public List<VetScheduleBlock> findByVetProfileId(Long vetProfileId) {
        return blockRepo.list("vetProfileId = ?1 order by startAt asc", vetProfileId)
                .stream()
                .map(this::toBlock)
                .toList();
    }

    @Override
    public Optional<VetScheduleBlock> findByIdAndVetProfileId(Long id, Long vetProfileId) {
        return blockRepo.find("id = ?1 and vetProfileId = ?2", id, vetProfileId)
                .firstResultOptional()
                .map(this::toBlock);
    }

    @Override
    public VetScheduleBlock save(VetScheduleBlock block) {
        VetScheduleBlockEntity entity = block.id() != null
                ? Optional.ofNullable(blockRepo.findById(block.id())).orElseGet(VetScheduleBlockEntity::new)
                : new VetScheduleBlockEntity();
        entity.vetProfileId = block.vetProfileId();
        entity.vetAccountId = block.vetAccountId();
        entity.startAt = block.startAt();
        entity.endAt = block.endAt();
        entity.allDay = block.allDay();
        entity.reason = block.reason();
        entity.createdAt = block.createdAt();
        blockRepo.persist(entity);
        blockRepo.flush();
        return toBlock(entity);
    }

    @Override
    public boolean deleteByIdAndVetProfileId(Long id, Long vetProfileId) {
        return blockRepo.delete("id = ?1 and vetProfileId = ?2", id, vetProfileId) > 0;
    }

    @Override
    public ScheduleOccurrence save(ScheduleOccurrence occurrence) {
        ScheduleOccurrenceEntity entity = new ScheduleOccurrenceEntity();
        entity.serviceRequestId = occurrence.serviceRequestId();
        entity.actorAccountId = occurrence.actorAccountId();
        entity.actorRole = occurrence.actorRole();
        entity.occurrenceType = occurrence.occurrenceType().name();
        entity.reason = occurrence.reason();
        entity.hoursBeforeAppointment = occurrence.hoursBeforeAppointment();
        entity.occurredAt = occurrence.occurredAt();
        occurrenceRepo.persist(entity);
        occurrenceRepo.flush();
        return toOccurrence(entity);
    }

    @Override
    public List<ScheduleOccurrence> findByServiceRequestId(Long serviceRequestId) {
        return occurrenceRepo.list("serviceRequestId = ?1 order by occurredAt desc, id desc", serviceRequestId)
                .stream()
                .map(this::toOccurrence)
                .toList();
    }

    @Override
    public List<ScheduleOccurrence> findByActorAccountId(Long actorAccountId) {
        return occurrenceRepo.list("actorAccountId = ?1 order by occurredAt desc, id desc", actorAccountId)
                .stream()
                .map(this::toOccurrence)
                .toList();
    }

    private VetScheduleBlock toBlock(VetScheduleBlockEntity e) {
        return new VetScheduleBlock(
                e.id,
                e.vetProfileId,
                e.vetAccountId,
                e.startAt,
                e.endAt,
                e.allDay,
                e.reason,
                e.createdAt
        );
    }

    private ScheduleOccurrence toOccurrence(ScheduleOccurrenceEntity e) {
        return new ScheduleOccurrence(
                e.id,
                e.serviceRequestId,
                e.actorAccountId,
                e.actorRole,
                ScheduleOccurrenceType.valueOf(e.occurrenceType),
                e.reason,
                e.hoursBeforeAppointment,
                e.occurredAt
        );
    }

    @ApplicationScoped
    public static class BlockPanacheRepo implements PanacheRepository<VetScheduleBlockEntity> {
    }

    @ApplicationScoped
    public static class OccurrencePanacheRepo implements PanacheRepository<ScheduleOccurrenceEntity> {
    }
}
