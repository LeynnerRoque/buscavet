package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.ServiceRequestItem;

import java.util.List;
import java.util.Optional;

public interface ServiceRequestRepository {
    List<ServiceRequestItem> findByVetProfileId(Long vetProfileId);
    Optional<ServiceRequestItem> findByIdAndVetProfileId(Long id, Long vetProfileId);
    ServiceRequestItem save(ServiceRequestItem item);
    long deleteByVetProfileId(Long vetProfileId);
}
