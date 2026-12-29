package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.VetScheduleBlock;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface VetScheduleBlockRepository {
    List<VetScheduleBlock> findOverlapping(Long vetProfileId, Instant rangeStart, Instant rangeEnd);
    List<VetScheduleBlock> findByVetProfileId(Long vetProfileId);
    Optional<VetScheduleBlock> findByIdAndVetProfileId(Long id, Long vetProfileId);
    VetScheduleBlock save(VetScheduleBlock block);
    boolean deleteByIdAndVetProfileId(Long id, Long vetProfileId);
}
