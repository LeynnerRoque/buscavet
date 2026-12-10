package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.AuthDtos.AuthResponse;
import br.com.buscavet.application.dto.AuthDtos.AuthUserResponse;
import br.com.buscavet.application.dto.AuthDtos.LoginRequest;
import br.com.buscavet.application.dto.AuthDtos.OidcLoginRequest;
import br.com.buscavet.application.dto.AuthDtos.RegisterRequest;
import br.com.buscavet.domain.model.VetAccount;
import br.com.buscavet.domain.model.VetProfile;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import io.quarkus.elytron.security.common.BcryptUtil;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotAuthorizedException;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

@ApplicationScoped
@Slf4j
public class AuthService {
    private final VetAccountRepository accountRepository;
    private final VetProfileRepository profileRepository;
    private final SessionTokenService tokenService;

    @Inject
    public AuthService(
            VetAccountRepository accountRepository,
            VetProfileRepository profileRepository,
            SessionTokenService tokenService) {
        this.accountRepository = accountRepository;
        this.profileRepository = profileRepository;
        this.tokenService = tokenService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        if (request == null || isBlank(request.email()) || isBlank(request.password()) || isBlank(request.fullName())) {
            log.warn("Falha ao registrar nova conta: dados incompletos - {}", request);
            throw new BadRequestException("Nome completo, e-mail e senha são obrigatórios");
        }
        String normalizedEmail = normalizeEmail(request.email());
        if (request.password().length() < 6) {
            log.warn("Falha ao registrar nova conta: senha muito curta - {}", normalizedEmail);
            throw new BadRequestException("A senha deve ter pelo menos 6 caracteres");
        }
        if (accountRepository.findByEmail(normalizedEmail).isPresent()) {
            log.info("Falha ao registrar nova conta: e-mail já cadastrado - {}", normalizedEmail);
            throw new BadRequestException("Já existe uma conta cadastrada com este e-mail");
        }

        VetAccount saved = accountRepository.save(new VetAccount(
                null,
                normalizedEmail,
                request.fullName().trim(),
                BcryptUtil.bcryptHash(request.password().toCharArray()),
                "EMAIL",
                normalizedEmail,
                Instant.now()
        ));
        log.info("Nova conta registrada com sucesso para o e-mail: {}", saved);
        return buildAuthResponse(saved);
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        if (request == null || isBlank(request.email()) || isBlank(request.password())) {
            throw new BadRequestException("E-mail e senha são obrigatórios");
        }
        String normalizedEmail = normalizeEmail(request.email());
        VetAccount account = accountRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new NotAuthorizedException("E-mail ou senha inválidos"));

        if (account.passwordHash() == null || !BcryptUtil.matches(request.password().toCharArray(), account.passwordHash())) {
            log.warn("Falha de login para o e-mail: {}", normalizedEmail);
            throw new NotAuthorizedException("E-mail ou senha inválidos");
        }
        log.info("Login bem-sucedido para o e-mail: {}", normalizedEmail);
        return buildAuthResponse(account);
    }

    @Transactional
    public AuthResponse loginWithOidc(OidcLoginRequest request) {
        if (request == null || isBlank(request.provider()) || isBlank(request.email())) {
            throw new BadRequestException("Provedor OIDC e e-mail são obrigatórios");
        }
        String provider = request.provider().trim().toUpperCase(Locale.ROOT);
        if (!provider.equals("GOOGLE") && !provider.equals("MICROSOFT")) {
            throw new BadRequestException("Provedor OIDC não suportado: " + request.provider());
        }
        String normalizedEmail = normalizeEmail(request.email());
        String subject = isBlank(request.subject()) ? normalizedEmail : request.subject().trim();
        String fullName = isBlank(request.fullName()) ? normalizedEmail.split("@")[0] : request.fullName().trim();

        Optional<VetAccount> existing = accountRepository.findByProviderAndSubject(provider, subject)
                .or(() -> accountRepository.findByEmail(normalizedEmail));

        VetAccount account = existing.orElseGet(() -> accountRepository.save(new VetAccount(
                null,
                normalizedEmail,
                fullName,
                null,
                provider,
                subject,
                Instant.now()
        )));

        return buildAuthResponse(account);
    }

    public AuthUserResponse getCurrentUser(Long accountId) {
        if (accountId == null) {
            throw new NotAuthorizedException("Sessão inválida ou expirada");
        }
        VetAccount account = accountRepository.findById(accountId)
                .orElseThrow(() -> new NotAuthorizedException("Conta não encontrada"));
        return toUserResponse(account);
    }

    private AuthResponse buildAuthResponse(VetAccount account) {
        String token = tokenService.issueToken(account.id(), account.email());
        return new AuthResponse(token, toUserResponse(account));
    }

    private AuthUserResponse toUserResponse(VetAccount account) {
        Optional<VetProfile> profile = profileRepository.findByAccountId(account.id());
        return new AuthUserResponse(
                account.id(),
                account.fullName(),
                account.email(),
                account.provider(),
                profile.isPresent(),
                profile.map(VetProfile::id).orElse(null)
        );
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}