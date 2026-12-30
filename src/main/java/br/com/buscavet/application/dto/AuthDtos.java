package br.com.buscavet.application.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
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

    /**
     * Public REST payload for POST /api/auth/oidc/exchange.
     * Deliberately accepts ONLY cryptographic proof (idToken) + flow metadata (provider, nonce, state, role).
     * Any raw email/subject fields sent by a client are ignored and never trusted.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OidcExchangeRequest(
            @JsonProperty("provider") String provider,
            @JsonProperty("idToken") String idToken,
            @JsonProperty("nonce") String nonce,
            @JsonProperty("state") String state,
            @JsonProperty("role") String role
    ) {}

    /**
     * Internal DTO used exclusively after cryptographic OIDC verification (JWKS or Quarkus OIDC web-app callback).
     */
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

    public record ForgotPasswordRequest(
            @JsonProperty("email") String email
    ) {}

    public record ValidateResetTokenRequest(
            @JsonProperty("token") String token
    ) {}

    public record ResetPasswordRequest(
            @JsonProperty("token") String token,
            @JsonProperty("newPassword") String newPassword
    ) {}

    public record GenericAuthMessageResponse(
            String message
    ) {}

    public record ValidateResetTokenResponse(
            boolean valid
    ) {}
}
