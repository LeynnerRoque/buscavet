package br.com.buscavet.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterRequest(
            @JsonProperty("fullName") String fullName,
            @JsonProperty("email") String email,
            @JsonProperty("password") String password
    ) {}

    public record LoginRequest(
            @JsonProperty("email") String email,
            @JsonProperty("password") String password
    ) {}

    public record OidcLoginRequest(
            @JsonProperty("provider") String provider,
            @JsonProperty("email") String email,
            @JsonProperty("fullName") String fullName,
            @JsonProperty("subject") String subject
    ) {}

    public record AuthUserResponse(
            Long accountId,
            String fullName,
            String email,
            String provider,
            boolean hasVetProfile,
            Long vetProfileId
    ) {}

    public record AuthResponse(
            String token,
            AuthUserResponse user
    ) {}
}