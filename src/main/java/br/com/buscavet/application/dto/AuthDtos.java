package br.com.buscavet.application.dto;

public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterRequest(
            String fullName,
            String email,
            String password
    ) {}

    public record LoginRequest(
            String email,
            String password
    ) {}

    public record OidcLoginRequest(
            String provider,
            String email,
            String fullName,
            String subject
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