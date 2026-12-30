package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.AuthDtos.AuthResponse;
import br.com.buscavet.application.dto.AuthDtos.AuthUserResponse;
import br.com.buscavet.application.dto.AuthDtos.EnableRoleRequest;
import br.com.buscavet.application.dto.AuthDtos.LoginRequest;
import br.com.buscavet.application.dto.AuthDtos.OidcExchangeRequest;
import br.com.buscavet.application.dto.AuthDtos.OidcLoginRequest;
import br.com.buscavet.application.dto.AuthDtos.RegisterRequest;
import br.com.buscavet.application.exception.RateLimitExceededException;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.templates.RateLimitDecision;
import br.com.buscavet.domain.model.templates.TutorProfile;
import br.com.buscavet.domain.model.templates.VerifiedOidcIdentity;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.model.templates.VetProfile;
import br.com.buscavet.domain.port.LoginRateLimiter;
import br.com.buscavet.domain.port.OidcIdTokenVerifier;
import br.com.buscavet.domain.repository.PetRepository;
import br.com.buscavet.domain.repository.TutorProfileRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.quarkus.elytron.security.common.BcryptUtil;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@ApplicationScoped
@Slf4j
public class AuthService {
    private static final Pattern SIMPLE_EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    public static final int MIN_PASSWORD_LENGTH = 6;
    public static final int MAX_PASSWORD_LENGTH = 128;
    private static final Set<String> WEAK_PASSWORD_BLOCKLIST = Set.of(
            // Numeric & keyboard sequences (6–12 chars)
            "123456", "1234567", "12345678", "123456789",
            "1234567890", "12345678901", "123456789012",
            "qwerty", "qwerty1", "qwerty12", "qwerty123", "qwerty1234", "qwerty12345",
            "abc123", "123abc", "abc1234", "abcd1234", "abcdef1", "abcdef12", "abcdef123", "abcdef1234",
            "1q2w3e", "1q2w3e4r", "q1w2e3", "q1w2e3r4", "a1b2c3", "a1b2c3d4",
            // Portuguese common passwords (6–12 chars)
            "senha1", "senha12", "senha123", "senha1234", "senha12345", "senha123456",
            "mudar1", "mudar12", "mudar123", "mudar1234",
            "teste1", "teste12", "teste123", "teste1234",
            "brasil1", "brasil12", "brasil123",
            "acesso1", "acesso12", "acesso123",
            "usuario1", "usuario12",
            // English common passwords (6–12 chars)
            "password", "password1", "password12", "password123", "password1234",
            "pass12", "pass123", "pass1234", "pass12345",
            "admin1", "admin12", "admin123", "admin1234", "admin12345",
            "welcome1", "welcome12", "letmein1", "iloveyou1", "iloveyou12",
            "test12", "test123", "test1234",
            "user12", "user123", "user1234",
            // Brand-trivial passwords
            "buscavet1", "buscavet12", "buscavet123", "buscavet2026"
    );

    private final VetAccountRepository accountRepository;
    private final VetProfileRepository profileRepository;
    private final TutorProfileRepository tutorProfileRepository;
    private final PetRepository petRepository;
    private final SessionTokenService tokenService;
    private final LoginRateLimiter loginRateLimiter;
    private final OidcIdTokenVerifier oidcIdTokenVerifier;
    private volatile int maxRegistrationsPerWindow;
    private final long registerRateWindowSeconds;
    private final Cache<String, Deque<Instant>> registerRateBuckets;

    @Inject
    public AuthService(
            VetAccountRepository accountRepository,
            VetProfileRepository profileRepository,
            TutorProfileRepository tutorProfileRepository,
            PetRepository petRepository,
            SessionTokenService tokenService,
            LoginRateLimiter loginRateLimiter,
            OidcIdTokenVerifier oidcIdTokenVerifier,
            @ConfigProperty(name = "buscavet.auth.register-rate-limit.max-per-window", defaultValue = "10") int maxRegistrationsPerWindow,
            @ConfigProperty(name = "buscavet.auth.register-rate-limit.window-seconds", defaultValue = "900") long registerRateWindowSeconds,
            @ConfigProperty(name = "buscavet.auth.register-rate-limit.max-buckets", defaultValue = "10000") long registerRateMaxBuckets) {
        this.accountRepository = accountRepository;
        this.profileRepository = profileRepository;
        this.tutorProfileRepository = tutorProfileRepository;
        this.petRepository = petRepository;
        this.tokenService = tokenService;
        this.loginRateLimiter = loginRateLimiter;
        this.oidcIdTokenVerifier = oidcIdTokenVerifier;
        this.maxRegistrationsPerWindow = Math.max(1, maxRegistrationsPerWindow);
        this.registerRateWindowSeconds = Math.max(1L, registerRateWindowSeconds);
        this.registerRateBuckets = Caffeine.newBuilder()
                .maximumSize(Math.max(100L, registerRateMaxBuckets))
                .expireAfterAccess(Duration.ofSeconds(Math.max(60L, this.registerRateWindowSeconds * 2)))
                .build();
    }

    public void setMaxRegistrationsPerWindowForTest(int max) {
        this.maxRegistrationsPerWindow = Math.max(1, max);
    }

    public void resetRegisterRateLimit() {
        registerRateBuckets.invalidateAll();
        registerRateBuckets.cleanUp();
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        return register(request, "internal");
    }

    @Transactional
    public AuthResponse register(RegisterRequest request, String clientOrigin) {
        enforceRegisterRateLimit(clientOrigin);
        if (request == null || isBlank(request.email()) || isBlank(request.password()) || isBlank(request.fullName())) {
            throw new BadRequestException("Nome completo, e-mail e senha são obrigatórios");
        }
        String fullName = request.fullName().trim();
        if (fullName.length() > 180) {
            throw new BadRequestException("Nome completo deve ter no máximo 180 caracteres");
        }
        String normalizedEmail = normalizeEmail(request.email());
        if (normalizedEmail.length() > 180 || !SIMPLE_EMAIL.matcher(normalizedEmail).matches()) {
            throw new BadRequestException("Informe um endereço de e-mail válido");
        }
        validatePasswordStrength(request.password());

        AccountRole targetRole = AccountRole.fromStringOrDefault(request.role(), AccountRole.VETERINARIAN);
        if (request.role() != null && !request.role().isBlank()
                && AccountRole.fromStringOrDefault(request.role(), null) == null) {
            throw new BadRequestException("Tipo de conta inválido");
        }

        if (targetRole == AccountRole.TUTOR && !Boolean.TRUE.equals(request.privacyNoticeAccepted())) {
            throw new BadRequestException(
                    "É necessário confirmar ciência do Aviso de Privacidade para criar sua conta");
        }

        String phone = cleanOptional(request.phone(), 50, "Telefone");
        String city = cleanOptional(request.city(), 120, "Cidade");

        if (accountRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new BadRequestException("Não foi possível concluir o cadastro com este e-mail");
        }

        Instant now = Instant.now();
        Instant privacyAcceptedAt = Boolean.TRUE.equals(request.privacyNoticeAccepted()) ? now : null;
        boolean marketingConsent = Boolean.TRUE.equals(request.marketingConsent());

        VetAccount saved = accountRepository.save(new VetAccount(
                null,
                normalizedEmail,
                fullName,
                BcryptUtil.bcryptHash(request.password().toCharArray()),
                "EMAIL",
                normalizedEmail,
                null,
                Set.of(targetRole),
                privacyAcceptedAt,
                marketingConsent,
                now,
                now));

        if (targetRole == AccountRole.TUTOR) {
            tutorProfileRepository.save(new TutorProfile(
                    null,
                    saved.id(),
                    fullName,
                    normalizedEmail,
                    phone,
                    city,
                    null,
                    privacyAcceptedAt,
                    marketingConsent,
                    now,
                    now,
                    now));
        }

        log.info("AUTH_REGISTER_SUCCESS accountId={} provider=EMAIL role={}", saved.id(), targetRole.name());
        return buildAuthResponse(saved);
    }

    private void enforceRegisterRateLimit(String clientOrigin) {
        String key = (clientOrigin == null || clientOrigin.isBlank()) ? "unknown" : clientOrigin.trim().toLowerCase(Locale.ROOT);
        Instant now = Instant.now();
        Deque<Instant> timestamps = registerRateBuckets.get(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            Instant cutoff = now.minusSeconds(registerRateWindowSeconds);
            while (!timestamps.isEmpty() && !timestamps.peekFirst().isAfter(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRegistrationsPerWindow) {
                Instant oldest = timestamps.peekFirst();
                long retryAfter = oldest == null
                        ? registerRateWindowSeconds
                        : Math.max(1L, registerRateWindowSeconds - Duration.between(oldest, now).getSeconds());
                log.warn("AUTH_REGISTER_RATE_LIMITED origin={} retryAfterSeconds={}", key, retryAfter);
                throw new RateLimitExceededException(
                        "Muitas tentativas de cadastro a partir desta origem. Aguarde antes de tentar novamente.",
                        retryAfter);
            }
            timestamps.addLast(now);
        }
    }

    public static void validatePasswordStrength(String password) {
        if (password.length() < MIN_PASSWORD_LENGTH) {
            throw new BadRequestException("A senha deve ter pelo menos " + MIN_PASSWORD_LENGTH + " caracteres.");
        }
        if (password.length() > MAX_PASSWORD_LENGTH) {
            throw new BadRequestException("A senha deve ter no máximo " + MAX_PASSWORD_LENGTH + " caracteres.");
        }
        boolean hasLetter = false;
        boolean hasDigit = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isLetter(c)) hasLetter = true;
            if (Character.isDigit(c)) hasDigit = true;
        }
        if (!hasLetter || !hasDigit) {
            throw new BadRequestException("A senha deve conter pelo menos uma letra e um número.");
        }
        if (password.chars().distinct().count() < 4) {
            throw new BadRequestException("Escolha uma senha mais forte, evitando caracteres repetidos.");
        }
        if (WEAK_PASSWORD_BLOCKLIST.contains(password.trim().toLowerCase(Locale.ROOT))) {
            throw new BadRequestException("Esta senha é muito comum. Escolha uma senha mais segura.");
        }
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        return login(request, "unknown");
    }

    @Transactional
    public AuthResponse login(LoginRequest request, String clientOrigin) {
        if (request == null || isBlank(request.email()) || isBlank(request.password())) {
            throw new BadRequestException("E-mail e senha são obrigatórios");
        }
        AccountRole requestedRole = AccountRole.fromStringOrDefault(request.role(), null);
        if (requestedRole == null) {
            throw new BadRequestException("Selecione o tipo de conta (Tutor ou Veterinário) para entrar.");
        }
        String normalizedEmail = normalizeEmail(request.email());

        // Avalia rate limit antes de consultar a conta para evitar enumeração de
        // usuários
        RateLimitDecision preCheck = loginRateLimiter.checkAllowed(normalizedEmail, clientOrigin);
        if (!preCheck.allowed()) {
            throw new RateLimitExceededException(
                    "Muitas tentativas de acesso. Aguarde antes de tentar novamente.",
                    preCheck.retryAfterSeconds());
        }

        Optional<VetAccount> accountOpt = accountRepository.findByEmail(normalizedEmail);
        if (accountOpt.isEmpty()
                || accountOpt.get().passwordHash() == null
                || !BcryptUtil.matches(request.password().toCharArray(), accountOpt.get().passwordHash())) {
            RateLimitDecision postFailure = loginRateLimiter.recordFailure(normalizedEmail, clientOrigin);
            if (!postFailure.allowed()) {
                throw new RateLimitExceededException(
                        "Muitas tentativas de acesso. Aguarde antes de tentar novamente.",
                        postFailure.retryAfterSeconds());
            }
            log.warn("AUTH_LOGIN_FAILED reason=invalid_credentials");
            throw new NotAuthorizedException("E-mail ou senha inválidos.",
                    Response.status(Response.Status.UNAUTHORIZED).build());
        }

        VetAccount account = accountOpt.get();
        if (!account.hasRole(requestedRole)) {
            log.warn("AUTH_LOGIN_FAILED accountId={} reason=role_mismatch requestedRole={} accountRoles={}",
                    account.id(), requestedRole.name(), account.roles());
            String message = requestedRole == AccountRole.VETERINARIAN
                    ? "Esta conta está cadastrada apenas como Tutor e não tem acesso ao Portal do Veterinário. Selecione 'Sou Tutor' para entrar."
                    : "Esta conta está cadastrada apenas como Veterinário e não tem acesso à Área do Tutor. Selecione 'Sou Veterinário' para entrar.";
            throw new ForbiddenException(message);
        }

        loginRateLimiter.recordSuccess(normalizedEmail, clientOrigin);
        log.info("AUTH_LOGIN_SUCCESS accountId={} provider={} requestedRole={}",
                account.id(), account.provider(), requestedRole.name());
        return buildAuthResponse(account);
    }

    /**
     * Public OIDC exchange entry point: verifies cryptographic ID Token via JWKS
     * before trusting any claim or issuing a session.
     */
    @Transactional
    public AuthResponse exchangeOidcIdToken(OidcExchangeRequest request) {
        if (request == null || isBlank(request.provider()) || isBlank(request.idToken())) {
            throw new NotAuthorizedException("ID Token OIDC válido é obrigatório.",
                    Response.status(Response.Status.UNAUTHORIZED).build());
        }
        VerifiedOidcIdentity verified = oidcIdTokenVerifier.verify(
                request.provider(),
                request.idToken(),
                request.nonce());
        return loginWithOidc(new OidcLoginRequest(
                verified.provider(),
                verified.email(),
                verified.fullName(),
                verified.subject(),
                request.role(),
                verified.pictureUrl()));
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
        if (isBlank(request.subject())) {
            throw new BadRequestException("Identificador do provedor OIDC (subject) é obrigatório");
        }
        String subject = request.subject().trim();
        String fullName = isBlank(request.fullName()) ? normalizedEmail.split("@")[0] : request.fullName().trim();
        String importedPicture = PhotoUrlValidator.sanitizeExternalPictureUrl(request.pictureUrl());
        AccountRole requestedRole = AccountRole.fromStringOrDefault(request.role(), AccountRole.VETERINARIAN);

        // Regra de segurança: nunca vincular provedor diferente ou conta local por
        // senha apenas por igualdade de e-mail
        Optional<VetAccount> byProviderSubject = accountRepository.findByProviderAndSubject(provider, subject);
        VetAccount account;
        if (byProviderSubject.isPresent()) {
            VetAccount existing = byProviderSubject.get();
            if (!existing.hasRole(requestedRole)) {
                log.warn(
                        "AUTH_OIDC_FAILED accountId={} provider={} reason=role_mismatch requestedRole={} accountRoles={}",
                        existing.id(), provider, requestedRole.name(), existing.roles());
                String message = requestedRole == AccountRole.VETERINARIAN
                        ? "Esta conta está cadastrada apenas como Tutor e não tem acesso ao Portal do Veterinário. Selecione 'Sou Tutor' para entrar."
                        : "Esta conta está cadastrada apenas como Veterinário e não tem acesso à Área do Tutor. Selecione 'Sou Veterinário' para entrar.";
                throw new ForbiddenException(message);
            }
            // Importa foto do provedor (ex.: Gmail) apenas se a conta ainda não tiver foto
            // personalizada
            if (isBlank(existing.photoUrl()) && importedPicture != null) {
                account = accountRepository.save(new VetAccount(
                        existing.id(),
                        existing.email(),
                        existing.fullName(),
                        existing.passwordHash(),
                        existing.provider(),
                        existing.providerSubject(),
                        importedPicture,
                        existing.roles(),
                        existing.privacyNoticeAcceptedAt(),
                        existing.marketingConsent(),
                        existing.marketingConsentUpdatedAt(),
                        existing.createdAt(),
                        existing.credentialsVersion()));
                syncImportedPhotoToProfiles(account, importedPicture);
            } else {
                account = existing;
            }
        } else {
            Optional<VetAccount> existingByEmail = accountRepository.findByEmail(normalizedEmail);
            if (existingByEmail.isPresent()) {
                VetAccount existing = existingByEmail.get();
                boolean isLegacySameProvider = provider.equalsIgnoreCase(existing.provider())
                        && existing.passwordHash() == null
                        && (isBlank(existing.providerSubject())
                                || existing.providerSubject().equalsIgnoreCase(normalizedEmail));
                if (!isLegacySameProvider) {
                    log.warn(
                            "AUTH_OIDC_CONFLICT accountId={} provider={} existingProvider={} hasSubject={} reason=email_already_registered_with_different_identity",
                            existing.id(), provider, existing.provider(), !isBlank(existing.providerSubject()));
                    throw new BadRequestException(
                            "Já existe uma conta cadastrada com este e-mail usando outro método de acesso. Entre pelo método original.");
                }
                if (!existing.hasRole(requestedRole)) {
                    log.warn(
                            "AUTH_OIDC_FAILED accountId={} provider={} reason=role_mismatch requestedRole={} accountRoles={}",
                            existing.id(), provider, requestedRole.name(), existing.roles());
                    String message = requestedRole == AccountRole.VETERINARIAN
                            ? "Esta conta está cadastrada apenas como Tutor e não tem acesso ao Portal do Veterinário. Selecione 'Sou Tutor' para entrar."
                            : "Esta conta está cadastrada apenas como Veterinário e não tem acesso à Área do Tutor. Selecione 'Sou Veterinário' para entrar.";
                    throw new ForbiddenException(message);
                }
                String resolvedPhoto = isBlank(existing.photoUrl()) ? importedPicture : existing.photoUrl();
                account = accountRepository.save(new VetAccount(
                        existing.id(),
                        existing.email(),
                        existing.fullName(),
                        existing.passwordHash(),
                        existing.provider(),
                        subject,
                        resolvedPhoto,
                        existing.roles(),
                        existing.privacyNoticeAcceptedAt(),
                        existing.marketingConsent(),
                        existing.marketingConsentUpdatedAt(),
                        existing.createdAt(),
                        existing.credentialsVersion()));
                if (isBlank(existing.photoUrl()) && importedPicture != null) {
                    syncImportedPhotoToProfiles(account, importedPicture);
                }
                log.info("AUTH_OIDC_SUBJECT_SYNCED accountId={} provider={}", account.id(), provider);
                return buildAuthResponse(account);
            }
            Instant now = Instant.now();
            account = accountRepository.save(new VetAccount(
                    null,
                    normalizedEmail,
                    fullName,
                    null,
                    provider,
                    subject,
                    importedPicture,
                    Set.of(requestedRole),
                    now,
                    false,
                    now,
                    now));
            if (requestedRole == AccountRole.TUTOR) {
                tutorProfileRepository.save(new TutorProfile(
                        null,
                        account.id(),
                        fullName,
                        normalizedEmail,
                        null,
                        null,
                        importedPicture,
                        now,
                        false,
                        now,
                        now,
                        now));
            }
            log.info("AUTH_OIDC_REGISTER_SUCCESS accountId={} provider={} role={}", account.id(), provider,
                    requestedRole.name());
        }

        return buildAuthResponse(account);
    }

    @Transactional
    public AuthUserResponse enableRole(Long accountId, EnableRoleRequest request) {
        VetAccount account = requireAccount(accountId);
        if (request == null || isBlank(request.role())) {
            throw new BadRequestException("Papel é obrigatório");
        }
        AccountRole roleToAdd = AccountRole.fromStringOrDefault(request.role(), null);
        if (roleToAdd == null) {
            throw new BadRequestException("Tipo de conta inválido");
        }
        if (roleToAdd == AccountRole.TUTOR && account.privacyNoticeAcceptedAt() == null
                && !Boolean.TRUE.equals(request.privacyNoticeAccepted())) {
            throw new BadRequestException("É necessário confirmar ciência do Aviso de Privacidade");
        }

        Instant now = Instant.now();
        Set<AccountRole> updatedRoles = new LinkedHashSet<>(account.roles());
        updatedRoles.add(roleToAdd);
        Instant privacyAt = account.privacyNoticeAcceptedAt() != null
                ? account.privacyNoticeAcceptedAt()
                : (Boolean.TRUE.equals(request.privacyNoticeAccepted()) ? now : null);
        boolean marketing = request.marketingConsent() != null ? request.marketingConsent()
                : account.marketingConsent();

        Set<AccountRole> immutableRoles = Set.copyOf(updatedRoles);
        Instant nextMarketingAt = request.marketingConsent() != null ? now : account.marketingConsentUpdatedAt();
        accountRepository.updateAccountRolesAndConsent(
                account.id(),
                immutableRoles,
                privacyAt,
                marketing,
                nextMarketingAt
        );
        VetAccount saved = requireAccount(account.id());

        if (roleToAdd == AccountRole.TUTOR && tutorProfileRepository.findByAccountId(saved.id()).isEmpty()) {
            tutorProfileRepository.save(new TutorProfile(
                    null,
                    saved.id(),
                    saved.fullName(),
                    saved.email(),
                    null,
                    null,
                    saved.photoUrl(),
                    privacyAt,
                    marketing,
                    now,
                    now,
                    now));
        }

        log.info("AUTH_ROLE_ENABLED accountId={} role={}", saved.id(), roleToAdd.name());
        return toAuthUserResponse(saved);
    }

    public AuthUserResponse getCurrentUser(Long accountId) {
        return toAuthUserResponse(requireAccount(accountId));
    }

    public VetAccount requireAccount(Long accountId) {
        if (accountId == null) {
            throw new NotAuthorizedException("Sessão inválida ou expirada");
        }
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new NotAuthorizedException("Conta não encontrada"));
    }

    public VetAccount requireRole(Long accountId, AccountRole requiredRole) {
        VetAccount account = requireAccount(accountId);
        if (!account.hasRole(requiredRole)) {
            throw new ForbiddenException("Acesso não autorizado para este perfil de conta");
        }
        return account;
    }

    public long getCredentialsVersion(Long accountId) {
        if (accountId == null) {
            return -1L;
        }
        return accountRepository.findById(accountId)
                .map(VetAccount::credentialsVersion)
                .orElse(-1L);
    }

    private AuthResponse buildAuthResponse(VetAccount account) {
        String token = tokenService.issueToken(account.id(), account.email(), account.credentialsVersion());
        return new AuthResponse(token, toAuthUserResponse(account));
    }

    private AuthUserResponse toAuthUserResponse(VetAccount account) {
        Optional<VetProfile> vetProfile = profileRepository.findByAccountId(account.id());
        Optional<TutorProfile> tutorProfile = tutorProfileRepository.findByAccountId(account.id());
        long petCount = account.hasRole(AccountRole.TUTOR) ? petRepository.countByTutorAccountId(account.id()) : 0L;
        List<String> roleNames = account.roles().stream().map(Enum::name).sorted().toList();
        String resolvedPhoto = account.photoUrl();
        if (isBlank(resolvedPhoto) && tutorProfile.isPresent()) {
            resolvedPhoto = tutorProfile.get().photoUrl();
        }
        if (isBlank(resolvedPhoto) && vetProfile.isPresent()) {
            resolvedPhoto = vetProfile.get().photoUrl();
        }
        return new AuthUserResponse(
                account.id(),
                account.fullName(),
                account.email(),
                account.provider(),
                resolvedPhoto,
                roleNames,
                account.primaryRole().name(),
                vetProfile.isPresent(),
                vetProfile.map(VetProfile::id).orElse(null),
                tutorProfile.isPresent(),
                petCount,
                account.privacyNoticeAcceptedAt(),
                account.marketingConsent());
    }

    private void syncImportedPhotoToProfiles(VetAccount account, String importedPicture) {
        tutorProfileRepository.findByAccountId(account.id()).ifPresent(tp -> {
            if (isBlank(tp.photoUrl())) {
                tutorProfileRepository.save(new TutorProfile(
                        tp.id(), tp.accountId(), tp.fullName(), tp.email(), tp.phone(), tp.city(),
                        importedPicture, tp.privacyNoticeAcceptedAt(), tp.marketingConsent(),
                        tp.marketingConsentUpdatedAt(), tp.createdAt(), Instant.now()));
            }
        });
        profileRepository.findByAccountId(account.id()).ifPresent(vp -> {
            if (isBlank(vp.photoUrl())) {
                profileRepository.save(new VetProfile(
                        vp.id(), vp.accountId(), vp.nome(), vp.crmv(), vp.email(), vp.telefone(), vp.cidade(),
                        importedPicture, vp.especialidades(), vp.acceptsInsurance(), vp.insurances(),
                        vp.homeService(), vp.clinicPrice(), vp.homeVisitPrice(),
                        vp.open24Hours(), vp.weeklySchedule(), vp.latitude(), vp.longitude(),
                        Instant.now()));
            }
        });
    }

    private String cleanOptional(String value, int maxLength, String fieldName) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BadRequestException(fieldName + " deve ter no máximo " + maxLength + " caracteres");
        }
        return trimmed;
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}