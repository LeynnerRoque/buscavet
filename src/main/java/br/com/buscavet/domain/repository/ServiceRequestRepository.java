package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.ServiceRequestItem;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ServiceRequestRepository {
    Optional<ServiceRequestItem> findRequestById(Long id);
    List<ServiceRequestItem> findByVetProfileId(Long vetProfileId);
    List<ServiceRequestItem> findByTutorAccountId(Long tutorAccountId);
    Optional<ServiceRequestItem> findByIdAndVetProfileId(Long id, Long vetProfileId);
    Optional<ServiceRequestItem> findByIdAndTutorAccountId(Long id, Long tutorAccountId);
    List<ServiceRequestItem> findByVetProfileIdAndStatuses(Long vetProfileId, Collection<ServiceRequestStatus> statuses);
    List<ServiceRequestItem> findDueForConfirmation(Instant cutoff);
    List<ServiceRequestItem> findExpiredPending(Instant cutoff);
    ServiceRequestItem save(ServiceRequestItem item);
}
