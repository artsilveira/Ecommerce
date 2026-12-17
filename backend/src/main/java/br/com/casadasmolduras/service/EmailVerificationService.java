package br.com.casadasmolduras.service;

import br.com.casadasmolduras.config.EmailVerificationSettings;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.mail.EmailMessage;
import br.com.casadasmolduras.mail.Mailer;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.EmailVerificationRepository;
import br.com.casadasmolduras.repository.EmailVerificationRepository.Request;
import br.com.casadasmolduras.security.SessionTokens;
import java.io.IOException;
import java.sql.SQLException;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

public class EmailVerificationService {
    private static final Logger LOGGER = Logger.getLogger(EmailVerificationService.class.getName());
    public static final String INVALID_TOKEN_MESSAGE =
            "Link de confirmação inválido, já utilizado ou expirado. Entre na sua conta e peça um novo link.";
    private final EmailVerificationRepository tokens;
    private final Mailer mailer;
    private final EmailVerificationSettings settings;
    private final Executor executor;

    public EmailVerificationService(
            EmailVerificationRepository tokens, Mailer mailer, EmailVerificationSettings settings, Executor executor) {
        this.tokens = tokens;
        this.mailer = mailer;
        this.settings = settings;
        this.executor = executor;
    }

    public void welcome(RegisteredUser user) {
        executor.execute(() -> {
            try {
                String token = SessionTokens.create();
                if (tokens.create(user.id(), SessionTokens.hash(token), settings.validity(), settings.hourlyLimit())
                        == Request.CREATED) send(user, token);
            } catch (SQLException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Falha ao registrar link de confirmação de email. SQLState: {0}",
                        exception.getSQLState());
            } catch (IOException | RuntimeException exception) {
                failed(exception);
            }
        });
    }

    public void resend(RegisteredUser user) throws SQLException {
        String token = SessionTokens.create();
        switch (tokens.create(user.id(), SessionTokens.hash(token), settings.validity(), settings.hourlyLimit())) {
            case CREATED ->
                executor.execute(() -> {
                    try {
                        send(user, token);
                    } catch (IOException | RuntimeException exception) {
                        failed(exception);
                    }
                });
            case ALREADY_VERIFIED ->
                throw new ApiException(409, "EMAIL_ALREADY_VERIFIED", "Seu email já foi confirmado.");
            case LIMIT_REACHED ->
                throw new ApiException(
                        429,
                        "TOO_MANY_CONFIRMATION_EMAILS",
                        "Já enviamos vários links nesta última hora. Confira também a caixa de spam ou tente mais tarde.");
            case INACTIVE -> throw new ApiException(403, "ACCOUNT_INACTIVE", "Conta desativada.");
        }
    }

    public void confirm(String token) throws SQLException {
        if (token == null || !SessionTokens.isValid(token) || !tokens.confirm(SessionTokens.hash(token)))
            throw new ApiException(400, "INVALID_CONFIRMATION_TOKEN", INVALID_TOKEN_MESSAGE);
    }

    private void send(RegisteredUser user, String token) throws IOException {
        mailer.send(new EmailMessage(
                user.email(), "Confirme seu email — Casa das Molduras", body(user.name(), settings.link(token))));
    }

    private String body(String name, String link) {
        return "Olá, " + name + ".\n\n"
                + "Sua conta na Casa das Molduras foi criada. Para confirmar que este email é seu, acesse o link abaixo em até "
                + settings.validity().toHours() + " horas:\n"
                + link + "\n\n"
                + "Depois de confirmar, você já pode fazer pedidos e pedir orçamentos.\n\n"
                + "Se você não criou esta conta, ignore este email.\n\n"
                + "Casa das Molduras\n";
    }

    private static void failed(Exception exception) {
        LOGGER.log(
                Level.SEVERE,
                "Falha ao enviar email de confirmação. Tipo: {0}",
                exception.getClass().getSimpleName());
    }
}
