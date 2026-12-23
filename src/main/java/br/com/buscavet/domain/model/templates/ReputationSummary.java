package br.com.buscavet.domain.model.templates;

import java.util.Map;

public record ReputationSummary(
        double averageRating,
        long reviewCount,
        Map<Integer, Long> distribution
) {
    public static ReputationSummary empty() {
        return new ReputationSummary(0.0, 0L, Map.of(1, 0L, 2, 0L, 3, 0L, 4, 0L, 5, 0L));
    }
}
