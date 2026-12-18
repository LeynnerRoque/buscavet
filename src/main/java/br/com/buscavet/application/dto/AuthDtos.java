package br.com.buscavet.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;

public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterRequest(
            @JsonProperty("fullName") String fullName,
            @JsonProperty("email") String email,
            @JsonProperty("password") String password,
            @JsonProperty("role") String role,
            @JsonProperty("phone") String phone,
            @JsonProperty("city") String city,
            @JsonProperty("privacyNoticeAccepted") Boolean privacyNoticeAccepted,
            @JsonProperty("marketingConsent") Boolean marketingConsent
    ) {
        public RegisterRequest(String fullName, String email, String password) {
            this(fullName, email, password, null, null, null, null, null);
        }
    }

    public record LoginRequest(
            @JsonProperty("email") String email,
            @JsonProperty("password") String password,
            @JsonProperty("role") String role
    ) {
        public LoginRequest(String email, String password) {
            this(email, password, null);
        }
    }

    public record OidcLoginRequest(
            @JsonProperty("provider") String provider,
            @JsonProperty("email") String email,
            @JsonProperty("fullName") String fullName,
            @JsonProperty("subject") String subject,
            @JsonProperty("role") String role,
            @JsonProperty("pictureUrl") String pictureUrl
    ) {
        public OidcLoginRequest(String provider, String email, String fullName, String subject) {
            this(provider, email, fullName, subject, null, null);
        }

        public OidcLoginRequest(String provider, String email, String fullName, String subject, String role) {
            this(provider, email, fullName, subject, role, null);
        }
    }

    public record EnableRoleRequest(
            @JsonProperty("role") String role,
            @JsonProperty("privacyNoticeAccepted") Boolean privacyNoticeAccepted,
            @JsonProperty("marketingConsent") Boolean marketingConsent
    ) {}

    public record AuthUserResponse(
            Long accountId,
            String fullName,
            String email,
            String provider,
            String photoUrl,
            List<String> roles,
            String primaryRole,
            boolean hasVetProfile,
            Long vetProfileId,
            boolean hasTutorProfile,
            long petCount,
            Instant privacyNoticeAcceptedAt,
            boolean marketingConsent
    ) {}

    public record AuthResponse(
            String token,
            AuthUserResponse user
    ) {}
}
