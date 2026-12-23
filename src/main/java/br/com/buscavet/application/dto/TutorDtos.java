package br.com.buscavet.application.dto;

import br.com.buscavet.domain.model.templates.Pet;
import br.com.buscavet.domain.model.templates.TutorProfile;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.time.LocalDate;

public final class TutorDtos {
    private TutorDtos() {}

    public record TutorProfileResponse(
            Long id,
            Long accountId,
            String fullName,
            String email,
            String phone,
            String city,
            String photoUrl,
            Instant privacyNoticeAcceptedAt,
            boolean marketingConsent,
            Instant marketingConsentUpdatedAt,
            long petCount,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static TutorProfileResponse fromDomain(TutorProfile profile, long petCount) {
            return new TutorProfileResponse(
                    profile.id(),
                    profile.accountId(),
                    profile.fullName(),
                    profile.email(),
                    profile.phone(),
                    profile.city(),
                    profile.photoUrl(),
                    profile.privacyNoticeAcceptedAt(),
                    profile.marketingConsent(),
                    profile.marketingConsentUpdatedAt(),
                    petCount,
                    profile.createdAt(),
                    profile.updatedAt()
            );
        }
    }

    public record UpdateTutorProfileRequest(
            @JsonProperty("fullName") String fullName,
            @JsonProperty("phone") String phone,
            @JsonProperty("city") String city,
            @JsonProperty("photoUrl") String photoUrl,
            @JsonProperty("marketingConsent") Boolean marketingConsent
    ) {}

    public record PetResponse(
            Long id,
            String name,
            String species,
            String breed,
            String sex,
            LocalDate birthDate,
            String approximateAge,
            String size,
            String photoUrl,
            String notes,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static PetResponse fromDomain(Pet pet) {
            return new PetResponse(
                    pet.id(),
                    pet.name(),
                    pet.species().name(),
                    pet.breed(),
                    pet.sex() != null ? pet.sex().name() : null,
                    pet.birthDate(),
                    pet.approximateAge(),
                    pet.size() != null ? pet.size().name() : null,
                    pet.photoUrl(),
                    pet.notes(),
                    pet.createdAt(),
                    pet.updatedAt()
            );
        }
    }

    public record PetUpsertRequest(
            @JsonProperty("name") String name,
            @JsonProperty("species") String species,
            @JsonProperty("breed") String breed,
            @JsonProperty("sex") String sex,
            @JsonProperty("birthDate") String birthDate,
            @JsonProperty("approximateAge") String approximateAge,
            @JsonProperty("size") String size,
            @JsonProperty("photoUrl") String photoUrl,
            @JsonProperty("notes") String notes
    ) {}
}
