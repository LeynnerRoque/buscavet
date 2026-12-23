package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.ServiceRequestEvent;

import java.util.List;

public interface ServiceRequestEventRepository {
    List<ServiceRequestEvent> findEventsByRequestId(Long requestId);
    ServiceRequestEvent save(ServiceRequestEvent event);
}
