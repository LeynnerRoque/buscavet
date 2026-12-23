package br.com.buscavet.domain.model.templates;

import java.time.Instant;
import java.util.Map;

public record ServiceReview(
        Long id,
        Long requestId,
        Long reviewerAccountId,
        String reviewerRole,
        String reviewerName,
        Long targetAccountId,
        String targetRole,
        int overallRating,
        Map<String, Integer> criteriaRatings,
        String comment,
        String moderationStatus,
        Instant createdAt,
        Instant updatedAt
) {}
