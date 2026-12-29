package br.com.casadasmolduras.service;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.exception.ForbiddenRequestException;
import br.com.casadasmolduras.exception.TooManyAttemptsException;
import br.com.casadasmolduras.model.LoginRequest;
import br.com.casadasmolduras.model.LoginResult;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.SessionRepository;
import br.com.casadasmolduras.repository.TwoFactorRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.AttemptLimiter;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.security.SessionTokens;
import br.com.casadasmolduras.security.Totp;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

public class AuthenticationService {
    public static final Duration SESSION_DURATION = Duration.ofHours(8);
    public static final Duration ADMIN_IDLE_LIMIT = Duration.ofMinutes(30);
    public static final Duration CUSTOMER_IDLE_LIMIT = Duration.ofHours(2);
    public static final Duration CHALLENGE_DURATION = Duration.ofMinutes(5);
    public static final int CHALLENGE_ATTEMPTS = 5;
    public static final int CODE_ATTEMPTS = 10;
    private static final int MAX_CHALLENGES = 10_000;
    private final UserRepository users;
    private final SessionRepository sessions;
    private final TwoFactorRepository twoFactor;
    private final PasswordHasher hasher;
    private final Clock clock;
    private final String dummyHash;
    private final Map<String, Challenge> challenges = new ConcurrentHashMap<>();

    private final AttemptLimiter codeAttempts;

    private record Challenge(RegisteredUser user, String passwordHash, Instant expiresAt, int attempts) {}

    public AuthenticationService(UserRepository users, SessionRepository sessions, PasswordHasher hasher, Clock clock) {
        this(users, sessions, new TwoFactorRepository(), hasher, clock);
    }

    public AuthenticationService(
            UserRepository users,
            SessionRepository sessions,
            TwoFactorRepository twoFactor,
            PasswordHasher hasher,
            Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.twoFactor = twoFactor;
        this.hasher = hasher;
        this.clock = clock;
        this.codeAttempts = new AttemptLimiter(CODE_ATTEMPTS, Duration.ofMinutes(15), clock);
        this.dummyHash = hasher.hash(SessionTokens.create());
    }

    public LoginResult login(LoginRequest request, String previousToken) throws SQLException {
        var credentials = users.findCredentialsByEmail(request.email());
        String hash = credentials.map(c -> c.passwordHash()).orElse(dummyHash);
        boolean validPassword = hasher.verify(request.password(), hash);
        if (!validPassword || credentials.isEmpty() || !credentials.get().active()) {
            throw new AuthenticationException();
        }
        if (credentials.get().twoFactor())
            return challenge(credentials.get().user(), credentials.get().passwordHash());
        return session(credentials.get().user(), previousToken);
    }

    public LoginResult verifyTwoFactor(String challenge, String code, String previousToken) throws SQLException {
        if (!SessionTokens.isValid(challenge)) throw expired();
        String key = SessionTokens.hash(challenge);
        Challenge pending = challenges.get(key);
        if (pending == null || !pending.expiresAt().isAfter(clock.instant())) {
            challenges.remove(key);
            throw expired();
        }
        long userId = pending.user().id();
        Duration wait = codeAttempts.acquire(Long.toString(userId));
        if (wait.isPositive()) throw new TooManyAttemptsException(wait);
        var credentials = users.findCredentialsByEmail(pending.user().email());
        if (credentials.isEmpty()
                || !credentials.get().active()
                || !credentials.get().passwordHash().equals(pending.passwordHash())) {
            challenges.remove(key);
            throw expired();
        }
        var status = twoFactor.status(userId);
        OptionalLong step = status.filter(TwoFactorRepository.Status::enabled)
                .map(s -> Totp.matchingStep(s.secret(), code, clock.instant()))
                .orElse(OptionalLong.empty());
        if (step.isEmpty() || !twoFactor.useStep(userId, step.getAsLong())) {
            Challenge next = challenges.computeIfPresent(
                    key,
                    (ignored, current) -> current.attempts() + 1 >= CHALLENGE_ATTEMPTS
                            ? null
                            : new Challenge(
                                    current.user(),
                                    current.passwordHash(),
                                    current.expiresAt(),
                                    current.attempts() + 1));
            throw new ApiException(
                    401,
                    "INVALID_TWO_FACTOR_CODE",
                    next == null
                            ? "Código incorreto. Entre com email e senha de novo."
                            : "Código incorreto ou já usado. Confira o aplicativo e digite o código que aparece agora.");
        }
        if (challenges.remove(key) == null) throw expired();
        codeAttempts.clear(Long.toString(userId));
        return session(pending.user(), previousToken);
    }

    public RegisteredUser currentUser(String token) throws SQLException {
        if (!SessionTokens.isValid(token)) throw new AuthenticationException();
        return sessions.findActiveUser(SessionTokens.hash(token), ADMIN_IDLE_LIMIT, CUSTOMER_IDLE_LIMIT)
                .orElseThrow(AuthenticationException::new);
    }

    public void logout(String token, String csrfToken) throws SQLException {
        currentUser(token);
        if (!SessionTokens.validCsrf(token, csrfToken)) throw new ForbiddenRequestException();
        sessions.revoke(SessionTokens.hash(token));
    }

    private LoginResult challenge(RegisteredUser user, String passwordHash) {
        Instant now = clock.instant();
        challenges
                .values()
                .removeIf(c -> !c.expiresAt().isAfter(now) || c.user().id() == user.id());
        if (challenges.size() >= MAX_CHALLENGES)
            throw new ApiException(503, "SERVER_BUSY", "Tente novamente em instantes.");
        String challenge = SessionTokens.create();
        challenges.put(
                SessionTokens.hash(challenge), new Challenge(user, passwordHash, now.plus(CHALLENGE_DURATION), 0));
        return LoginResult.twoFactorRequired(user, challenge);
    }

    private LoginResult session(RegisteredUser user, String previousToken) throws SQLException {
        String token = SessionTokens.create();
        sessions.create(
                user.id(),
                SessionTokens.hash(token),
                clock.instant().plus(SESSION_DURATION),
                SessionTokens.isValid(previousToken) ? SessionTokens.hash(previousToken) : null);
        return new LoginResult(user, token);
    }

    private static ApiException expired() {
        return new ApiException(
                401, "TWO_FACTOR_EXPIRED", "O tempo para digitar o código acabou. Entre com email e senha de novo.");
    }
}
