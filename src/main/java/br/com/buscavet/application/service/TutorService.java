package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.TutorDtos.PetResponse;
import br.com.buscavet.application.dto.TutorDtos.PetUpsertRequest;
import br.com.buscavet.application.dto.TutorDtos.TutorProfileResponse;
import br.com.buscavet.application.dto.TutorDtos.UpdateTutorProfileRequest;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.templates.Pet;
import br.com.buscavet.domain.model.enums.PetSex;
import br.com.buscavet.domain.model.enums.PetSize;
import br.com.buscavet.domain.model.enums.PetSpecies;
import br.com.buscavet.domain.model.templates.TutorProfile;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.repository.PetRepository;
import br.com.buscavet.domain.repository.TutorProfileRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

@ApplicationScoped
@Slf4j
public class TutorService {
    private final AuthService authService;
    private final VetAccountRepository accountRepository;
    private final TutorProfileRepository tutorProfileRepository;
    private final PetRepository petRepository;

    @Inject
    public TutorService(
            AuthService authService,
            VetAccountRepository accountRepository,
            TutorProfileRepository tutorProfileRepository,
            PetRepository petRepository) {
        this.authService = authService;
        this.accountRepository = accountRepository;
        this.tutorProfileRepository = tutorProfileRepository;
        this.petRepository = petRepository;
    }

    @Transactional
    public TutorProfileResponse getMyProfile(Long accountId) {
        VetAccount account = authService.requireRole(accountId, AccountRole.TUTOR);
        TutorProfile profile = ensureProfile(account);
        long petCount = petRepository.countByTutorAccountId(account.id());
        return TutorProfileResponse.fromDomain(profile, petCount);
    }

    @Transactional
    public TutorProfileResponse updateMyProfile(Long accountId, UpdateTutorProfileRequest request) {
        VetAccount account = authService.requireRole(accountId, AccountRole.TUTOR);
        if (request == null || isBlank(request.fullName())) {
            throw new BadRequestException("Nome completo é obrigatório");
        }
        String fullName = requireMaxLength(request.fullName(), 180, "Nome completo");
        String phone = cleanOptional(request.phone(), 50, "Telefone/WhatsApp");
        String city = cleanOptional(request.city(), 120, "Cidade");
        String photoUrl = PhotoUrlValidator.validate(request.photoUrl());

        TutorProfile existing = ensureProfile(account);
        Instant now = Instant.now();
        boolean nextMarketing = request.marketingConsent() != null
                ? request.marketingConsent()
                : existing.marketingConsent();
        Instant nextMarketingAt = request.marketingConsent() != null && request.marketingConsent() != existing.marketingConsent()
                ? now
                : existing.marketingConsentUpdatedAt();

        TutorProfile saved = tutorProfileRepository.save(new TutorProfile(
                existing.id(),
                account.id(),
                fullName,
                account.email(),
                phone,
                city,
                photoUrl,
                existing.privacyNoticeAcceptedAt(),
                nextMarketing,
                nextMarketingAt,
                existing.createdAt(),
                now
        ));

        accountRepository.save(new VetAccount(
                account.id(),
                account.email(),
                fullName,
                account.passwordHash(),
                account.provider(),
                account.providerSubject(),
                photoUrl,
                account.roles(),
                account.privacyNoticeAcceptedAt(),
                nextMarketing,
                nextMarketingAt,
                account.createdAt()
        ));

        long petCount = petRepository.countByTutorAccountId(account.id());
        log.info("TUTOR_PROFILE_UPDATED accountId={}", account.id());
        return TutorProfileResponse.fromDomain(saved, petCount);
    }

    public List<PetResponse> listMyPets(Long accountId) {
        VetAccount account = authService.requireRole(accountId, AccountRole.TUTOR);
        return petRepository.findByTutorAccountId(account.id()).stream()
                .map(PetResponse::fromDomain)
                .toList();
    }

    public PetResponse getMyPet(Long accountId, long petId) {
        VetAccount account = authService.requireRole(accountId, AccountRole.TUTOR);
        Pet pet = petRepository.findByIdAndTutorAccountId(petId, account.id())
                .orElseThrow(() -> new NotFoundException("Animal não encontrado"));
        return PetResponse.fromDomain(pet);
    }

    @Transactional
    public PetResponse createMyPet(Long accountId, PetUpsertRequest request) {
        VetAccount account = authService.requireRole(accountId, AccountRole.TUTOR);
        ensureProfile(account);
        ValidatedPet validated = validatePet(request);
        Instant now = Instant.now();

        Pet saved = petRepository.save(new Pet(
                null,
                account.id(),
                validated.name(),
                validated.species(),
                validated.breed(),
                validated.sex(),
                validated.birthDate(),
                validated.approximateAge(),
                validated.size(),
                validated.photoUrl(),
                validated.notes(),
                now,
                now
        ));
        log.info("TUTOR_PET_CREATED accountId={} petId={} species={}", account.id(), saved.id(), saved.species());
        return PetResponse.fromDomain(saved);
    }

    @Transactional
    public PetResponse updateMyPet(Long accountId, long petId, PetUpsertRequest request) {
        VetAccount account = authService.requireRole(accountId, AccountRole.TUTOR);
        Pet existing = petRepository.findByIdAndTutorAccountId(petId, account.id())
                .orElseThrow(() -> new NotFoundException("Animal não encontrado"));
        ValidatedPet validated = validatePet(request);

        Pet saved = petRepository.save(new Pet(
                existing.id(),
                account.id(),
                validated.name(),
                validated.species(),
                validated.breed(),
                validated.sex(),
                validated.birthDate(),
                validated.approximateAge(),
                validated.size(),
                validated.photoUrl(),
                validated.notes(),
                existing.createdAt(),
                Instant.now()
        ));
        log.info("TUTOR_PET_UPDATED accountId={} petId={}", account.id(), saved.id());
        return PetResponse.fromDomain(saved);
    }

    @Transactional
    public void deleteMyPet(Long accountId, long petId) {
        VetAccount account = authService.requireRole(accountId, AccountRole.TUTOR);
        boolean removed = petRepository.deleteByIdAndTutorAccountId(petId, account.id());
        if (!removed) {
            throw new NotFoundException("Animal não encontrado");
        }
        log.info("TUTOR_PET_DELETED accountId={} petId={}", account.id(), petId);
    }

    private TutorProfile ensureProfile(VetAccount account) {
        return tutorProfileRepository.findByAccountId(account.id()).orElseGet(() -> {
            Instant now = Instant.now();
            return tutorProfileRepository.save(new TutorProfile(
                    null,
                    account.id(),
                    account.fullName(),
                    account.email(),
                    null,
                    null,
                    account.photoUrl(),
                    account.privacyNoticeAcceptedAt(),
                    account.marketingConsent(),
                    account.marketingConsentUpdatedAt(),
                    now,
                    now
            ));
        });
    }

    private ValidatedPet validatePet(PetUpsertRequest request) {
        if (request == null || isBlank(request.name())) {
            throw new BadRequestException("O nome do animal é obrigatório");
        }
        String name = requireMaxLength(request.name(), 120, "Nome do animal");
        PetSpecies species;
        PetSex sex;
        PetSize size;
        try {
            species = PetSpecies.parseRequired(request.species());
            sex = PetSex.parseOptional(request.sex());
            size = PetSize.parseOptional(request.size());
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException(ex.getMessage());
        }

        String breed = cleanOptional(request.breed(), 120, "Raça");
        LocalDate birthDate = parseBirthDate(request.birthDate());
        String approximateAge = cleanOptional(request.approximateAge(), 60, "Idade aproximada");
        String photoUrl = PhotoUrlValidator.validate(request.photoUrl());
        String notes = cleanOptional(request.notes(), 600, "Observações");

        return new ValidatedPet(name, species, breed, sex, birthDate, approximateAge, size, photoUrl, notes);
    }

    private LocalDate parseBirthDate(String raw) {
        if (isBlank(raw)) {
            return null;
        }
        try {
            LocalDate parsed = LocalDate.parse(raw.trim());
            if (parsed.isAfter(LocalDate.now())) {
                throw new BadRequestException("A data de nascimento não pode ser futura");
            }
            if (parsed.isBefore(LocalDate.of(1950, 1, 1))) {
                throw new BadRequestException("Informe uma data de nascimento válida");
            }
            return parsed;
        } catch (DateTimeParseException ex) {
            throw new BadRequestException("Data de nascimento inválida (use o formato AAAA-MM-DD)");
        }
    }

    private String requireMaxLength(String value, int max, String label) {
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw new BadRequestException(label + " deve ter no máximo " + max + " caracteres");
        }
        return trimmed;
    }

    private String cleanOptional(String value, int max, String label) {
        if (isBlank(value)) {
            return null;
        }
        return requireMaxLength(value, max, label);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record ValidatedPet(
            String name,
            PetSpecies species,
            String breed,
            PetSex sex,
            LocalDate birthDate,
            String approximateAge,
            PetSize size,
            String photoUrl,
            String notes
    ) {}
}
