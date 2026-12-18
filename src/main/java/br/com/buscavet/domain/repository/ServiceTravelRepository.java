package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.ServiceTravelSession;

import java.util.Optional;

public interface ServiceTravelRepository {
    Optional<ServiceTravelSession> findTravelByRequestId(Long requestId);
    ServiceTravelSession save(ServiceTravelSession session);
}
