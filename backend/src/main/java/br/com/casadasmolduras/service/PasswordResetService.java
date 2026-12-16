package br.com.casadasmolduras.service;

import br.com.casadasmolduras.config.PasswordResetSettings;
import br.com.casadasmolduras.exception.PasswordResetException;
import br.com.casadasmolduras.mail.EmailMessage;
import br.com.casadasmolduras.mail.Mailer;
import br.com.casadasmolduras.model.PasswordResetConfirmation;
import br.com.casadasmolduras.model.RegisterRequest;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.PasswordResetRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.CommonPasswords;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.security.SessionTokens;
import java.io.IOException;
import java.sql.SQLException;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

public class PasswordResetService {
    private static final Logger LOGGER = Logger.getLogger(PasswordResetService.class.getName());
    public static final String INVALID_TOKEN_MESSAGE =
            "Link de redefinição inválido, já utilizado ou expirado. Solicite um novo link.";
    private final UserRepository users;
    private final PasswordResetRepository tokens;
    private final PasswordHasher hasher;
    private final Mailer mailer;
    private final PasswordResetSettings settings;
    private final Executor executor;

    public PasswordResetService(
            UserRepository users,
            PasswordResetRepository tokens,
            PasswordHasher hasher,
            Mailer mailer,
            PasswordResetSettings settings,
            Executor executor) {
        this.users = users;
        this.tokens = tokens;
        this.hasher = hasher;
        this.mailer = mailer;
        this.settings = settings;
        this.executor = executor;
    }

    public void request(String email) {
        executor.execute(() -> {
            try {
                deliver(email);
            } catch (SQLException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha ao registrar pedido de redefinição de senha. SQLState: {0}",
                        exception.getSQLState());
            } catch (IOException | RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha ao enviar email de redefinição de senha. Tipo: {0}",
                        exception.getClass().getSimpleName());
            }
        });
    }

    public void confirm(PasswordResetConfirmation confirmation) throws SQLException {
        if (!SessionTokens.isValid(confirmation.token())) throw invalidToken();
        if (!RegisterRequest.validPassword(confirmation.password())) {
            throw new PasswordResetException(
                    "INVALID_PASSWORD", "A nova senha deve conter de 15 a 128 caracteres válidos.");
        }
        if (CommonPasswords.weak(confirmation.password()))
            throw new PasswordResetException("WEAK_PASSWORD", CommonPasswords.MESSAGE);
        String hash = hasher.hash(confirmation.password());
        if (!tokens.resetPassword(SessionTokens.hash(confirmation.token()), hash)) throw invalidToken();
    }

    private void deliver(String email) throws SQLException, IOException {
        var credentials = users.findCredentialsByEmail(email);
        if (credentials.isEmpty() || !credentials.get().active()) return;
        RegisteredUser user = credentials.get().user();
        String token = SessionTokens.create();
        if (!tokens.create(user.id(), SessionTokens.hash(token), settings.validity(), settings.hourlyLimit())) return;
        mailer.send(new EmailMessage(
                user.email(), "Redefinição de senha — Casa das Molduras", body(user.name(), settings.link(token))));
    }

    private String body(String name, String link) {
        return "Olá, " + name + ".\n\n"
                + "Recebemos um pedido para redefinir a senha da sua conta na Casa das Molduras.\n\n"
                + "Para criar uma nova senha, acesse o link abaixo em até "
                + settings.validity().toMinutes() + " minutos:\n"
                + link + "\n\n"
                + "O link pode ser usado uma única vez. Ao redefinir a senha, as sessões abertas da sua conta são encerradas.\n\n"
                + "Se você não fez este pedido, ignore este email. Sua senha continua a mesma.\n\n"
                + "Casa das Molduras\n";
    }

    private static PasswordResetException invalidToken() {
        return new PasswordResetException("INVALID_RESET_TOKEN", INVALID_TOKEN_MESSAGE);
    }
}
