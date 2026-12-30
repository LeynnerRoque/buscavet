package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.templates.VetAccount;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

public interface VetAccountRepository {
    Optional<VetAccount> findById(Long id);
    Optional<VetAccount> findByEmail(String email);
    Optional<VetAccount> findByProviderAndSubject(String provider, String subject);
    VetAccount save(VetAccount account);

    /**
     * Atomically replaces passwordHash and increments credentialsVersion in a single SQL UPDATE,
     * immune to concurrent profile/role lost updates. Returns 1 if an eligible EMAIL account was updated.
     */
    int updatePasswordAndIncrementCredentialsVersion(Long accountId, String newPasswordHash);

    /**
     * Updates non-credential profile metadata on vet_accounts without touching passwordHash or credentialsVersion.
     */
    int updateAccountProfileMetadata(
            Long accountId,
            String fullName,
            String photoUrl,
            boolean marketingConsent,
            Instant marketingConsentUpdatedAt
    );

    /**
     * Updates photoUrl on vet_accounts without touching passwordHash or credentialsVersion.
     */
    int updateAccountPhotoUrl(Long accountId, String photoUrl);

    /**
     * Updates roles and privacy/marketing consent without touching passwordHash or credentialsVersion.
     */
    int updateAccountRolesAndConsent(
            Long accountId,
            Set<AccountRole> roles,
            Instant privacyNoticeAcceptedAt,
            boolean marketingConsent,
            Instant marketingConsentUpdatedAt
    );
}