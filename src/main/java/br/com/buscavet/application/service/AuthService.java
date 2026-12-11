package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.AuthDtos.AuthUserResponse;
import br.com.buscavet.application.dto.AuthDtos.IssuedSession;
import br.com.buscavet.application.dto.AuthDtos.LoginRequest;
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
import org.jboss.logging.Logger;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

@ApplicationScoped
public class AuthService {
    private static final Logger LOG = Logger.getLogger(AuthService.class);
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]{1,64}@[^\\s@]{1,180}\\.[^\\s@]{2,63}$");
    private static final int MIN_PASSWORD_LENGTH = 10;
    private static final int MAX_PASSWORD_BYTES = 72;
    private static final int MAX_NAME_LENGTH = 180;
    private static final int MAX_EMAIL_LENGTH = 180;
    private static final int BCRYPT_COST = 12;

    // Hash dummy pré-computado para mitigar timing attack em login de e-mail inexistente
    private static final String DUMMY_BCRYPT_HASH =
            "$2a$12$CwTycUXWue0Thq9StjUM0uJ8uW7rC0r1a6P6pP9k8bK1iP6xS8z6e";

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
    public IssuedSession register(RegisterRequest request) {
        if (request == null || isBlank(request.email()) || isBlank(request.password()) || isBlank(request.fullName())) {
            LOG.warn("AUTH_REGISTER_REJECTED reason=incomplete_fields");
            throw new BadRequestException("Nome completo, e-mail e senha são obrigatórios");
        }

        String fullName = request.fullName().trim();
        String normalizedEmail = normalizeEmail(request.email());
        String password = request.password();

        if (fullName.length() > MAX_NAME_LENGTH) {
            throw new BadRequestException("Nome completo deve ter no máximo 180 caracteres");
        }
        if (normalizedEmail.length() > MAX_EMAIL_LENGTH || !EMAIL_PATTERN.matcher(normalizedEmail).matches()) {
            throw new BadRequestException("Informe um e-mail válido");
        }
        if (password.length() < MIN_PASSWORD_LENGTH) {
            throw new BadRequestException("A senha deve ter pelo menos " + MIN_PASSWORD_LENGTH + " caracteres");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new BadRequestException("A senha deve ter no máximo 72 bytes");
        }

        // Resposta neutra para evitar enumeração de e-mails cadastrados (BV-SEC-015)
        if (accountRepository.findByEmail(normalizedEmail).isPresent()) {
            LOG.info("AUTH_REGISTER_CONFLICT reason=email_already_present");
            throw new BadRequestException("Não foi possível concluir o cadastro com os dados informados");
        }

        String passwordHash = BcryptUtil.bcryptHash(password, BCRYPT_COST);
        VetAccount saved = accountRepository.save(new VetAccount(
                null,
                normalizedEmail,
                fullName,
                passwordHash,
                "EMAIL",
                normalizedEmail,
                Instant.now()
        ));
        LOG.infof("AUTH_REGISTER_SUCCESS accountId=%d provider=EMAIL", saved.id());
        return buildSession(saved);
    }

    @Transactional
    public IssuedSession login(LoginRequest request) {
        if (request == null || isBlank(request.email()) || isBlank(request.password())) {
            throw new BadRequestException("E-mail e senha são obrigatórios");
        }
        String normalizedEmail = normalizeEmail(request.email());
        String password = request.password();
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new NotAuthorizedException("E-mail ou senha inválidos");
        }

        Optional<VetAccount> accountOpt = accountRepository.findByEmail(normalizedEmail);
        if (accountOpt.isEmpty()) {
            // Equaliza tempo de verificação BCrypt para mitigar enumeração por timing
            BcryptUtil.matches(password, DUMMY_BCRYPT_HASH);
            LOG.info("AUTH_LOGIN_FAILED reason=invalid_credentials");
            throw new NotAuthorizedException("E-mail ou senha inválidos");
        }

        VetAccount account = accountOpt.get();
        if (account.passwordHash() == null || !BcryptUtil.matches(password, account.passwordHash())) {
            LOG.infof("AUTH_LOGIN_FAILED accountId=%d reason=invalid_credentials", account.id());
            throw new NotAuthorizedException("E-mail ou senha inválidos");
        }

        LOG.infof("AUTH_LOGIN_SUCCESS accountId=%d provider=%s", account.id(), account.provider());
        return buildSession(account);
    }

    /**
     * Autenticação federada estritamente após validação criptográfica OIDC no Quarkus (BV-SEC-001 / BV-SEC-007).
     * Exige email_verified=true e bloqueia vínculo silencioso com conta pré-existente de outro provedor (anti pre-account takeover).
     */
    @Transactional
    public IssuedSession loginWithVerifiedOidc(
            String providerRaw,
            String emailRaw,
            String fullNameRaw,
            String subjectRaw,
            boolean emailVerified) {
        if (isBlank(providerRaw) || isBlank(emailRaw) || isBlank(subjectRaw)) {
            throw new BadRequestException("Identidade OIDC incompleta");
        }
        if (!emailVerified) {
            LOG.warnf("AUTH_OIDC_REJECTED provider=%s reason=email_not_verified", providerRaw);
            throw new NotAuthorizedException("O provedor externo não confirmou a verificação do e-mail");
        }

        String provider = providerRaw.trim().toUpperCase(Locale.ROOT);
        if (!provider.equals("GOOGLE") && !provider.equals("MICROSOFT")) {
            throw new BadRequestException("Provedor OIDC não suportado");
        }

        String normalizedEmail = normalizeEmail(emailRaw);
        String subject = subjectRaw.trim();
        String fullName = isBlank(fullNameRaw) ? normalizedEmail.split("@")[0] : fullNameRaw.trim();
        if (fullName.length() > MAX_NAME_LENGTH) {
            fullName = fullName.substring(0, MAX_NAME_LENGTH);
        }

        Optional<VetAccount> byProviderSubject = accountRepository.findByProviderAndSubject(provider, subject);
        if (byProviderSubject.isPresent()) {
            VetAccount account = byProviderSubject.get();
            LOG.infof("AUTH_OIDC_LOGIN_SUCCESS accountId=%d provider=%s", account.id(), provider);
            return buildSession(account);
        }

        // Proteção contra Pre-Account Takeover: não vincula automaticamente conta já existente com outro provedor
        Optional<VetAccount> byEmail = accountRepository.findByEmail(normalizedEmail);
        if (byEmail.isPresent()) {
            VetAccount existing = byEmail.get();
            LOG.warnf("AUTH_OIDC_PROVIDER_CONFLICT accountId=%d existingProvider=%s requestedProvider=%s",
                    existing.id(), existing.provider(), provider);
            throw new NotAuthorizedException("Já existe uma conta cadastrada com outro método de autenticação");
        }

        VetAccount created = accountRepository.save(new VetAccount(
                null,
                normalizedEmail,
                fullName,
                null,
                provider,
                subject,
                Instant.now()
        ));
        LOG.infof("AUTH_OIDC_REGISTER_SUCCESS accountId=%d provider=%s", created.id(), provider);
        return buildSession(created);
    }

    public AuthUserResponse getCurrentUser(Long accountId) {
        if (accountId == null) {
            throw new NotAuthorizedException("Sessão inválida ou expirada");
        }
        VetAccount account = accountRepository.findById(accountId)
                .orElseThrow(() -> new NotAuthorizedException("Sessão inválida ou expirada"));
        return toUserResponse(account);
    }

    private IssuedSession buildSession(VetAccount account) {
        String token = tokenService.issueToken(account.id(), "VET");
        return new IssuedSession(token, toUserResponse(account));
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
