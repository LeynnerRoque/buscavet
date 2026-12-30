package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.templates.DaySchedule;
import br.com.buscavet.domain.model.enums.ServiceModality;
import br.com.buscavet.domain.model.templates.ServiceRequestItem;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import br.com.buscavet.domain.model.enums.ServiceUrgency;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.model.templates.VetProfile;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import br.com.buscavet.infrastructure.persistence.jpa.entities.ServiceRequestEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.VetAccountEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.VetProfileEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@ApplicationScoped
public class JpaVetRepositories implements VetAccountRepository, VetProfileRepository, ServiceRequestRepository {
    private final AccountPanacheRepo accountRepo;
    private final ProfilePanacheRepo profileRepo;
    private final RequestPanacheRepo requestRepo;
    private final ObjectMapper objectMapper;

    @Inject
    public JpaVetRepositories(
            AccountPanacheRepo accountRepo,
            ProfilePanacheRepo profileRepo,
            RequestPanacheRepo requestRepo,
            ObjectMapper objectMapper) {
        this.accountRepo = accountRepo;
        this.profileRepo = profileRepo;
        this.requestRepo = requestRepo;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<VetAccount> findById(Long id) {
        return Optional.ofNullable(accountRepo.findById(id)).map(this::toAccount);
    }

    @Override
    public Optional<VetAccount> findByEmail(String email) {
        return accountRepo.find("lower(email)", email.toLowerCase()).firstResultOptional().map(this::toAccount);
    }

    @Override
    public Optional<VetAccount> findByProviderAndSubject(String provider, String subject) {
        return accountRepo.find("provider = ?1 and providerSubject = ?2", provider, subject)
                .firstResultOptional()
                .map(this::toAccount);
    }

    @Override
    public VetAccount save(VetAccount account) {
        try {
            VetAccountEntity entity = account.id() != null
                    ? Optional.ofNullable(accountRepo.findById(account.id())).orElseGet(VetAccountEntity::new)
                    : new VetAccountEntity();
            entity.email = account.email();
            entity.fullName = account.fullName();
            entity.passwordHash = account.passwordHash();
            entity.provider = account.provider();
            entity.providerSubject = account.providerSubject();
            entity.photoUrl = account.photoUrl();
            entity.roles = AccountRole.serializeRoles(account.roles());
            entity.privacyNoticeAcceptedAt = account.privacyNoticeAcceptedAt();
            entity.marketingConsent = account.marketingConsent();
            entity.marketingConsentUpdatedAt = account.marketingConsentUpdatedAt();
            entity.createdAt = account.createdAt();
            long incomingVersion = account.credentialsVersion() <= 0L ? 1L : account.credentialsVersion();
            if (account.id() != null && entity.id != null) {
                entity.credentialsVersion = Math.max(entity.credentialsVersion, incomingVersion);
            } else {
                entity.credentialsVersion = incomingVersion;
            }
            accountRepo.persist(entity);
            accountRepo.flush();
            return toAccount(entity);
        } catch (Exception e) {
            throw new IllegalStateException("Erro ao persistir conta de usuário", e);
        }
    }

    @Override
    public int updatePasswordAndIncrementCredentialsVersion(Long accountId, String newPasswordHash) {
        if (accountId == null || newPasswordHash == null || newPasswordHash.isBlank()) {
            return 0;
        }
        int updated = accountRepo.update(
                "passwordHash = ?1, credentialsVersion = credentialsVersion + 1 where id = ?2 and upper(provider) = 'EMAIL' and passwordHash is not null",
                newPasswordHash,
                accountId
        );
        if (updated > 0) {
            VetAccountEntity managed = accountRepo.findById(accountId);
            if (managed != null) {
                accountRepo.getEntityManager().refresh(managed);
            }
        }
        return updated;
    }

    @Override
    public int updateAccountProfileMetadata(
            Long accountId,
            String fullName,
            String photoUrl,
            boolean marketingConsent,
            Instant marketingConsentUpdatedAt
    ) {
        if (accountId == null) {
            return 0;
        }
        int updated = accountRepo.update(
                "fullName = ?1, photoUrl = ?2, marketingConsent = ?3, marketingConsentUpdatedAt = ?4 where id = ?5",
                fullName,
                photoUrl,
                marketingConsent,
                marketingConsentUpdatedAt,
                accountId
        );
        if (updated > 0) {
            VetAccountEntity managed = accountRepo.findById(accountId);
            if (managed != null) {
                accountRepo.getEntityManager().refresh(managed);
            }
        }
        return updated;
    }

    @Override
    public int updateAccountPhotoUrl(Long accountId, String photoUrl) {
        if (accountId == null) {
            return 0;
        }
        int updated = accountRepo.update("photoUrl = ?1 where id = ?2", photoUrl, accountId);
        if (updated > 0) {
            VetAccountEntity managed = accountRepo.findById(accountId);
            if (managed != null) {
                accountRepo.getEntityManager().refresh(managed);
            }
        }
        return updated;
    }

    @Override
    public int updateAccountRolesAndConsent(
            Long accountId,
            Set<AccountRole> roles,
            Instant privacyNoticeAcceptedAt,
            boolean marketingConsent,
            Instant marketingConsentUpdatedAt
    ) {
        if (accountId == null) {
            return 0;
        }
        int updated = accountRepo.update(
                "roles = ?1, privacyNoticeAcceptedAt = ?2, marketingConsent = ?3, marketingConsentUpdatedAt = ?4 where id = ?5",
                AccountRole.serializeRoles(roles),
                privacyNoticeAcceptedAt,
                marketingConsent,
                marketingConsentUpdatedAt,
                accountId
        );
        if (updated > 0) {
            VetAccountEntity managed = accountRepo.findById(accountId);
            if (managed != null) {
                accountRepo.getEntityManager().refresh(managed);
            }
        }
        return updated;
    }

    @Override
    public List<VetProfile> findAll() {
        return profileRepo.listAll().stream().map(this::toProfile).toList();
    }

    @Override
    public Optional<VetProfile> findProfileById(Long id) {
        return Optional.ofNullable(profileRepo.findById(id)).map(this::toProfile);
    }

    @Override
    public Optional<VetProfile> findByAccountId(Long accountId) {
        return profileRepo.find("accountId", accountId).firstResultOptional().map(this::toProfile);
    }

    @Override
    public VetProfile save(VetProfile profile) {
        VetProfileEntity entity = profile.id() != null
                ? Optional.ofNullable(profileRepo.findById(profile.id())).orElseGet(VetProfileEntity::new)
                : profileRepo.find("accountId", profile.accountId()).firstResultOptional()
                        .orElseGet(VetProfileEntity::new);
        entity.accountId = profile.accountId();
        entity.nome = profile.nome();
        entity.crmv = profile.crmv();
        entity.email = profile.email();
        entity.telefone = profile.telefone();
        entity.cidade = profile.cidade();
        entity.photoUrl = profile.photoUrl();
        entity.especialidadesJson = writeJson(profile.especialidades());
        entity.acceptsInsurance = profile.acceptsInsurance();
        entity.insurancesJson = writeJson(profile.insurances());
        entity.homeService = profile.homeService();
        entity.clinicPrice = profile.clinicPrice();
        entity.homeVisitPrice = profile.homeVisitPrice();
        entity.open24Hours = profile.open24Hours();
        entity.weeklyScheduleJson = writeJson(profile.weeklySchedule());
        entity.latitude = profile.latitude();
        entity.longitude = profile.longitude();
        entity.updatedAt = profile.updatedAt();
        profileRepo.persist(entity);
        return toProfile(entity);
    }

    @Override
    public boolean deleteById(Long id) {
        return profileRepo.deleteById(id);
    }

    @Override
    public boolean deleteByAccountId(Long accountId) {
        return profileRepo.delete("accountId", accountId) > 0;
    }

    @Override
    public Optional<ServiceRequestItem> findRequestById(Long id) {
        return Optional.ofNullable(requestRepo.findById(id)).map(this::toRequest);
    }

    @Override
    public List<ServiceRequestItem> findByVetProfileId(Long vetProfileId) {
        return requestRepo.list("vetProfileId = ?1 order by requestedAt desc, id desc", vetProfileId)
                .stream()
                .map(this::toRequest)
                .toList();
    }

    @Override
    public List<ServiceRequestItem> findByTutorAccountId(Long tutorAccountId) {
        return requestRepo.list("tutorAccountId = ?1 order by requestedAt desc, id desc", tutorAccountId)
                .stream()
                .map(this::toRequest)
                .toList();
    }

    @Override
    public Optional<ServiceRequestItem> findByIdAndVetProfileId(Long id, Long vetProfileId) {
        return requestRepo.find("id = ?1 and vetProfileId = ?2", id, vetProfileId)
                .firstResultOptional()
                .map(this::toRequest);
    }

    @Override
    public Optional<ServiceRequestItem> findByIdAndTutorAccountId(Long id, Long tutorAccountId) {
        return requestRepo.find("id = ?1 and tutorAccountId = ?2", id, tutorAccountId)
                .firstResultOptional()
                .map(this::toRequest);
    }

    @Override
    public List<ServiceRequestItem> findByVetProfileIdAndStatuses(Long vetProfileId,
            Collection<ServiceRequestStatus> statuses) {
        if (statuses == null || statuses.isEmpty()) {
            return List.of();
        }
        List<String> names = statuses.stream().map(Enum::name).toList();
        return requestRepo
                .list("vetProfileId = ?1 and status in ?2 order by scheduledAt asc, requestedAt desc", vetProfileId,
                        names)
                .stream()
                .map(this::toRequest)
                .toList();
    }

    @Override
    public List<ServiceRequestItem> findDueForConfirmation(Instant cutoff) {
        return requestRepo
                .list("status = ?1 and declineDeadline is not null and declineDeadline <= ?2 order by declineDeadline asc",
                        ServiceRequestStatus.SCHEDULED.name(), cutoff)
                .stream()
                .map(this::toRequest)
                .toList();
    }

    @Override
    public List<ServiceRequestItem> findExpiredPending(Instant cutoff) {
        return requestRepo
                .list("status = ?1 and expiresAt is not null and expiresAt <= ?2 order by expiresAt asc",
                        ServiceRequestStatus.PENDING.name(), cutoff)
                .stream()
                .map(this::toRequest)
                .toList();
    }

    @Override
    public ServiceRequestItem save(ServiceRequestItem item) {
        ServiceRequestEntity entity = item.id() != null
                ? Optional.ofNullable(requestRepo.findById(item.id())).orElseGet(ServiceRequestEntity::new)
                : new ServiceRequestEntity();
        entity.vetProfileId = item.vetProfileId();
        entity.vetAccountId = item.vetAccountId();
        entity.tutorAccountId = item.tutorAccountId();
        entity.petId = item.petId();
        entity.tutorName = item.tutorName();
        entity.petName = item.petName();
        entity.petSpecies = item.petSpecies();
        entity.specialty = item.specialty();
        entity.serviceType = item.serviceType();
        entity.modality = item.modality() == null ? ServiceModality.CLINIC.name() : item.modality().name();
        entity.urgency = item.urgency() == null ? ServiceUrgency.IMMEDIATE.name() : item.urgency().name();
        entity.insuranceName = item.insuranceName();
        entity.reason = item.reason();
        entity.notes = item.notes();
        entity.serviceRegion = item.serviceRegion();
        entity.serviceAddress = item.serviceAddress();
        entity.serviceAccessNotes = item.serviceAccessNotes();
        entity.serviceLatitude = item.serviceLatitude();
        entity.serviceLongitude = item.serviceLongitude();
        entity.searchLatitude = item.searchLatitude();
        entity.searchLongitude = item.searchLongitude();
        entity.scheduledAt = item.scheduledAt();
        entity.durationMinutes = item.durationMinutes() == null ? 45 : item.durationMinutes();
        entity.acceptedAt = item.acceptedAt();
        entity.declineDeadline = item.declineDeadline();
        entity.confirmedAt = item.confirmedAt();
        entity.declinedAt = item.declinedAt();
        entity.declineReason = item.declineReason();
        entity.startedAt = item.startedAt();
        entity.completedAt = item.completedAt();
        entity.cancelledAt = item.cancelledAt();
        entity.expiresAt = item.expiresAt();
        entity.rejectionReason = item.rejectionReason();
        entity.cancellationReason = item.cancellationReason();
        entity.originalPrice = item.originalPrice();
        entity.finalPrice = item.finalPrice();
        entity.estimatedValue = item.estimatedValue();
        entity.status = item.status() == null ? ServiceRequestStatus.PENDING.name() : item.status().name();
        entity.requestedAt = item.requestedAt();
        requestRepo.persist(entity);
        requestRepo.flush();
        return toRequest(entity);
    }

    private VetAccount toAccount(VetAccountEntity e) {
        return new VetAccount(
                e.id,
                e.email,
                e.fullName,
                e.passwordHash,
                e.provider,
                e.providerSubject,
                e.photoUrl,
                AccountRole.parseRoles(e.roles),
                e.privacyNoticeAcceptedAt,
                Boolean.TRUE.equals(e.marketingConsent),
                e.marketingConsentUpdatedAt,
                e.createdAt,
                e.credentialsVersion <= 0L ? 1L : e.credentialsVersion);
    }

    private VetProfile toProfile(VetProfileEntity e) {
        return new VetProfile(
                e.id,
                e.accountId,
                e.nome,
                e.crmv,
                e.email,
                e.telefone,
                e.cidade,
                e.photoUrl,
                readJson(e.especialidadesJson, new TypeReference<List<String>>() {
                }, List.of()),
                e.acceptsInsurance,
                readJson(e.insurancesJson, new TypeReference<List<String>>() {
                }, List.of()),
                e.homeService,
                e.clinicPrice,
                e.homeVisitPrice,
                e.open24Hours,
                readJson(e.weeklyScheduleJson, new TypeReference<List<DaySchedule>>() {
                }, List.of()),
                e.latitude,
                e.longitude,
                e.updatedAt);
    }

    private ServiceRequestItem toRequest(ServiceRequestEntity e) {
        return new ServiceRequestItem(
                e.id,
                e.vetProfileId,
                e.vetAccountId,
                e.tutorAccountId,
                e.petId,
                e.tutorName,
                e.petName,
                e.petSpecies,
                e.specialty != null ? e.specialty : e.serviceType,
                e.serviceType,
                ServiceModality.fromString(e.modality),
                ServiceUrgency.fromString(e.urgency),
                e.insuranceName,
                e.reason,
                e.notes,
                e.serviceRegion,
                e.serviceAddress,
                e.serviceAccessNotes,
                e.serviceLatitude,
                e.serviceLongitude,
                e.searchLatitude,
                e.searchLongitude,
                e.scheduledAt,
                e.durationMinutes != null ? e.durationMinutes : 45,
                e.acceptedAt,
                e.declineDeadline,
                e.confirmedAt,
                e.declinedAt,
                e.declineReason,
                e.startedAt,
                e.completedAt,
                e.cancelledAt,
                e.expiresAt,
                e.rejectionReason,
                e.cancellationReason,
                e.originalPrice,
                e.finalPrice,
                e.estimatedValue,
                ServiceRequestStatus.fromStringOrLegacy(e.status),
                e.requestedAt,
                e.version == null ? 0L : e.version);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize JSON field", ex);
        }
    }

    private <T> T readJson(String json, TypeReference<T> ref, T fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            return objectMapper.readValue(json, ref);
        } catch (Exception ex) {
            return fallback;
        }
    }

    @ApplicationScoped
    public static class AccountPanacheRepo implements PanacheRepository<VetAccountEntity> {
    }

    @ApplicationScoped
    public static class ProfilePanacheRepo implements PanacheRepository<VetProfileEntity> {
    }

    @ApplicationScoped
    public static class RequestPanacheRepo implements PanacheRepository<ServiceRequestEntity> {
    }
}