package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.DaySchedule;
import br.com.buscavet.domain.model.ServiceRequestItem;
import br.com.buscavet.domain.model.VetAccount;
import br.com.buscavet.domain.model.VetProfile;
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

import java.util.List;
import java.util.Optional;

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
            entity.createdAt = account.createdAt();
            accountRepo.persist(entity);
            accountRepo.flush();
            return toAccount(entity);
        } catch (Exception e) {
            throw new IllegalStateException("Erro ao persistir VetAccount para email=" + account.email(), e);
        }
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
                : profileRepo.find("accountId", profile.accountId()).firstResultOptional().orElseGet(VetProfileEntity::new);
        entity.accountId = profile.accountId();
        entity.nome = profile.nome();
        entity.crmv = profile.crmv();
        entity.email = profile.email();
        entity.telefone = profile.telefone();
        entity.cidade = profile.cidade();
        entity.especialidadesJson = writeJson(profile.especialidades());
        entity.acceptsInsurance = profile.acceptsInsurance();
        entity.insurancesJson = writeJson(profile.insurances());
        entity.homeService = profile.homeService();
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
    public List<ServiceRequestItem> findByVetProfileId(Long vetProfileId) {
        return requestRepo.list("vetProfileId = ?1 order by requestedAt desc", vetProfileId)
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
    public ServiceRequestItem save(ServiceRequestItem item) {
        ServiceRequestEntity entity = item.id() != null
                ? Optional.ofNullable(requestRepo.findById(item.id())).orElseGet(ServiceRequestEntity::new)
                : new ServiceRequestEntity();
        entity.vetProfileId = item.vetProfileId();
        entity.tutorName = item.tutorName();
        entity.petName = item.petName();
        entity.petSpecies = item.petSpecies();
        entity.serviceType = item.serviceType();
        entity.insuranceName = item.insuranceName();
        entity.notes = item.notes();
        entity.status = item.status();
        entity.requestedAt = item.requestedAt();
        requestRepo.persist(entity);
        return toRequest(entity);
    }

    @Override
    public long deleteByVetProfileId(Long vetProfileId) {
        if (vetProfileId == null) {
            return 0L;
        }
        return requestRepo.delete("vetProfileId", vetProfileId);
    }

    private VetAccount toAccount(VetAccountEntity e) {
        return new VetAccount(e.id, e.email, e.fullName, e.passwordHash, e.provider, e.providerSubject, e.createdAt);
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
                readJson(e.especialidadesJson, new TypeReference<List<String>>() {}, List.of()),
                e.acceptsInsurance,
                readJson(e.insurancesJson, new TypeReference<List<String>>() {}, List.of()),
                e.homeService,
                e.open24Hours,
                readJson(e.weeklyScheduleJson, new TypeReference<List<DaySchedule>>() {}, List.of()),
                e.latitude,
                e.longitude,
                e.updatedAt
        );
    }

    private ServiceRequestItem toRequest(ServiceRequestEntity e) {
        return new ServiceRequestItem(
                e.id, e.vetProfileId, e.tutorName, e.petName, e.petSpecies,
                e.serviceType, e.insuranceName, e.notes, e.status, e.requestedAt
        );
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
    public static class AccountPanacheRepo implements PanacheRepository<VetAccountEntity> {}

    @ApplicationScoped
    public static class ProfilePanacheRepo implements PanacheRepository<VetProfileEntity> {}

    @ApplicationScoped
    public static class RequestPanacheRepo implements PanacheRepository<ServiceRequestEntity> {}
}