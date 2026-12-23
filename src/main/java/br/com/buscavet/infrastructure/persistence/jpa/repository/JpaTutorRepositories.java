package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.templates.Pet;
import br.com.buscavet.domain.model.enums.PetSex;
import br.com.buscavet.domain.model.enums.PetSize;
import br.com.buscavet.domain.model.enums.PetSpecies;
import br.com.buscavet.domain.model.templates.TutorProfile;
import br.com.buscavet.domain.repository.PetRepository;
import br.com.buscavet.domain.repository.TutorProfileRepository;
import br.com.buscavet.infrastructure.persistence.jpa.entities.PetEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.TutorProfileEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class JpaTutorRepositories implements TutorProfileRepository, PetRepository {
    private final TutorProfilePanacheRepo tutorProfileRepo;
    private final PetPanacheRepo petRepo;

    @Inject
    public JpaTutorRepositories(TutorProfilePanacheRepo tutorProfileRepo, PetPanacheRepo petRepo) {
        this.tutorProfileRepo = tutorProfileRepo;
        this.petRepo = petRepo;
    }

    @Override
    public Optional<TutorProfile> findByAccountId(Long accountId) {
        return tutorProfileRepo.find("accountId", accountId)
                .firstResultOptional()
                .map(this::toTutorProfile);
    }

    @Override
    public TutorProfile save(TutorProfile profile) {
        TutorProfileEntity entity = profile.id() != null
                ? Optional.ofNullable(tutorProfileRepo.findById(profile.id())).orElseGet(TutorProfileEntity::new)
                : tutorProfileRepo.find("accountId", profile.accountId()).firstResultOptional().orElseGet(TutorProfileEntity::new);
        entity.accountId = profile.accountId();
        entity.fullName = profile.fullName();
        entity.email = profile.email();
        entity.phone = profile.phone();
        entity.city = profile.city();
        entity.photoUrl = profile.photoUrl();
        entity.privacyNoticeAcceptedAt = profile.privacyNoticeAcceptedAt();
        entity.marketingConsent = profile.marketingConsent();
        entity.marketingConsentUpdatedAt = profile.marketingConsentUpdatedAt();
        entity.createdAt = entity.createdAt != null ? entity.createdAt : profile.createdAt();
        entity.updatedAt = profile.updatedAt();
        tutorProfileRepo.persist(entity);
        tutorProfileRepo.flush();
        return toTutorProfile(entity);
    }

    @Override
    public List<Pet> findByTutorAccountId(Long tutorAccountId) {
        return petRepo.list("tutorAccountId = ?1 order by createdAt desc, id desc", tutorAccountId)
                .stream()
                .map(this::toPet)
                .toList();
    }

    @Override
    public long countByTutorAccountId(Long tutorAccountId) {
        return petRepo.count("tutorAccountId", tutorAccountId);
    }

    @Override
    public Optional<Pet> findByIdAndTutorAccountId(Long id, Long tutorAccountId) {
        return petRepo.find("id = ?1 and tutorAccountId = ?2", id, tutorAccountId)
                .firstResultOptional()
                .map(this::toPet);
    }

    @Override
    public Pet save(Pet pet) {
        PetEntity entity = pet.id() != null
                ? petRepo.find("id = ?1 and tutorAccountId = ?2", pet.id(), pet.tutorAccountId())
                        .firstResultOptional()
                        .orElseThrow(() -> new IllegalStateException("Pet não pertence à conta autenticada"))
                : new PetEntity();
        entity.tutorAccountId = pet.tutorAccountId();
        entity.name = pet.name();
        entity.species = pet.species().name();
        entity.breed = pet.breed();
        entity.sex = pet.sex() != null ? pet.sex().name() : null;
        entity.birthDate = pet.birthDate();
        entity.approximateAge = pet.approximateAge();
        entity.size = pet.size() != null ? pet.size().name() : null;
        entity.photoUrl = pet.photoUrl();
        entity.notes = pet.notes();
        entity.createdAt = entity.createdAt != null ? entity.createdAt : pet.createdAt();
        entity.updatedAt = pet.updatedAt();
        petRepo.persist(entity);
        petRepo.flush();
        return toPet(entity);
    }

    @Override
    public boolean deleteByIdAndTutorAccountId(Long id, Long tutorAccountId) {
        return petRepo.delete("id = ?1 and tutorAccountId = ?2", id, tutorAccountId) > 0;
    }

    private TutorProfile toTutorProfile(TutorProfileEntity e) {
        return new TutorProfile(
                e.id,
                e.accountId,
                e.fullName,
                e.email,
                e.phone,
                e.city,
                e.photoUrl,
                e.privacyNoticeAcceptedAt,
                e.marketingConsent,
                e.marketingConsentUpdatedAt,
                e.createdAt,
                e.updatedAt
        );
    }

    private Pet toPet(PetEntity e) {
        return new Pet(
                e.id,
                e.tutorAccountId,
                e.name,
                PetSpecies.parseRequired(e.species),
                e.breed,
                PetSex.parseOptional(e.sex),
                e.birthDate,
                e.approximateAge,
                PetSize.parseOptional(e.size),
                e.photoUrl,
                e.notes,
                e.createdAt,
                e.updatedAt
        );
    }

    @ApplicationScoped
    public static class TutorProfilePanacheRepo implements PanacheRepository<TutorProfileEntity> {}

    @ApplicationScoped
    public static class PetPanacheRepo implements PanacheRepository<PetEntity> {}
}
