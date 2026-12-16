package br.com.casadasmolduras.service;

import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.exception.ForbiddenRequestException;
import br.com.casadasmolduras.model.LoginRequest;
import br.com.casadasmolduras.model.LoginResult;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.SessionRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.security.SessionTokens;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;

public class AuthenticationService {
    public static final Duration SESSION_DURATION = Duration.ofHours(8);
    public static final Duration ADMIN_IDLE_LIMIT = Duration.ofMinutes(30);
    public static final Duration CUSTOMER_IDLE_LIMIT = Duration.ofHours(2);
    private final UserRepository users;
    private final SessionRepository sessions;
    private final PasswordHasher hasher;
    private final Clock clock;
    private final String dummyHash;

    public AuthenticationService(UserRepository users, SessionRepository sessions, PasswordHasher hasher, Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.hasher = hasher;
        this.clock = clock;
        this.dummyHash = hasher.hash(SessionTokens.create());
    }

    public LoginResult login(LoginRequest request, String previousToken) throws SQLException {
        var credentials = users.findCredentialsByEmail(request.email());
        String hash = credentials.map(c -> c.passwordHash()).orElse(dummyHash);
        boolean validPassword = hasher.verify(request.password(), hash);
        if (!validPassword || credentials.isEmpty() || !credentials.get().active()) {
            throw new AuthenticationException();
        }
        String token = SessionTokens.create();
        sessions.create(
                credentials.get().user().id(),
                SessionTokens.hash(token),
                clock.instant().plus(SESSION_DURATION),
                SessionTokens.isValid(previousToken) ? SessionTokens.hash(previousToken) : null);
        return new LoginResult(credentials.get().user(), token);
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
}
