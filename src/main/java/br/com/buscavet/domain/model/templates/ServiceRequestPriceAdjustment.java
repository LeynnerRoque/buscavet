package br.com.buscavet.domain.model.templates;

import br.com.buscavet.domain.model.enums.PriceAdjustmentStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record ServiceRequestPriceAdjustment(
        Long id,
        Long serviceRequestId,
        Long requestedByVetAccountId,
        BigDecimal amount,
        String description,
        String justification,
        PriceAdjustmentStatus status,
        Instant requestedAt,
        Instant respondedAt,
        Long respondedByAccountId,
        long version
) {}
