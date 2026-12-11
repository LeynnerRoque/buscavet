package br.com.buscavet.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterRequest(
            @JsonProperty("fullName") String fullName,
            @JsonProperty("email") String email,
            @JsonProperty("password") String password
    ) {
        @Override
        public String toString() {
            return "RegisterRequest[fullNameLen=" + (fullName == null ? 0 : fullName.length())
                    + ", emailPresent=" + (email != null && !email.isBlank())
                    + ", password=[REDACTED]]";
        }
    }

    public record LoginRequest(
            @JsonProperty("email") String email,
            @JsonProperty("password") String password
    ) {
        @Override
        public String toString() {
            return "LoginRequest[emailPresent=" + (email != null && !email.isBlank())
                    + ", password=[REDACTED]]";
        }
    }

    public record AuthUserResponse(
            Long accountId,
            String fullName,
            String email,
            String provider,
            boolean hasVetProfile,
            Long vetProfileId
    ) {}

    /**
     * Resposta pública de autenticação: não expõe o token JWT ao JavaScript (sessão mantida em cookie HttpOnly).
     */
    public record AuthResponse(
            boolean authenticated,
            AuthUserResponse user
    ) {}

    /**
     * Resultado interno do AuthService contendo o token assinado apenas para emissão do cookie HttpOnly pelo AuthResource.
     */
    public record IssuedSession(
            String token,
            AuthUserResponse user
    ) {
        @Override
        public String toString() {
            return "IssuedSession[token=[REDACTED], accountId=" + (user != null ? user.accountId() : null) + "]";
        }
    }
}
