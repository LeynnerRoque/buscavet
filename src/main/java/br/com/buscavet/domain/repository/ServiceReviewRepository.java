package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.ReputationSummary;
import br.com.buscavet.domain.model.templates.ServiceReview;

import java.util.List;
import java.util.Optional;

public interface ServiceReviewRepository {
    List<ServiceReview> findReviewsByRequestId(Long requestId);
    Optional<ServiceReview> findByRequestIdAndReviewerAccountId(Long requestId, Long reviewerAccountId);
    List<ServiceReview> findByTargetAccountIdAndTargetRole(Long targetAccountId, String targetRole);
    ReputationSummary summarizeByTarget(Long targetAccountId, String targetRole);
    ServiceReview save(ServiceReview review);
}
