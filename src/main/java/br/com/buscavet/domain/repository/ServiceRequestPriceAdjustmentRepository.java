package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.ServiceRequestPriceAdjustment;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface ServiceRequestPriceAdjustmentRepository {
    List<ServiceRequestPriceAdjustment> findByServiceRequestId(Long serviceRequestId);

    Optional<ServiceRequestPriceAdjustment> findByIdAndServiceRequestId(Long id, Long serviceRequestId);

    long countPendingByServiceRequestId(Long serviceRequestId);

    BigDecimal sumApprovedAmountByServiceRequestId(Long serviceRequestId);

    BigDecimal sumPendingAmountByServiceRequestId(Long serviceRequestId);

    ServiceRequestPriceAdjustment save(ServiceRequestPriceAdjustment adjustment);
}
