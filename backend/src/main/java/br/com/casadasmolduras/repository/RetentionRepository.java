package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;

public class RetentionRepository {
    public record Purge(int sessions, int passwordResetTokens, int emailVerificationTokens) {}

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public Purge purgeExpired(Duration age) throws SQLException {
        if (age == null || age.isNegative()) throw new IllegalArgumentException("Prazo inválido.");
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                Purge purge = new Purge(
                        delete(
                                connection,
                                "DELETE FROM public.sessions WHERE expires_at < CURRENT_TIMESTAMP - make_interval(secs => ?)",
                                age),
                        delete(
                                connection,
                                "DELETE FROM public.password_reset_tokens WHERE expires_at < CURRENT_TIMESTAMP - make_interval(secs => ?)",
                                age),
                        delete(
                                connection,
                                "DELETE FROM public.email_verification_tokens WHERE expires_at < CURRENT_TIMESTAMP - make_interval(secs => ?)",
                                age));
                connection.commit();
                return purge;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static int delete(Connection connection, String sql, Duration age) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, age.toSeconds());
            return statement.executeUpdate();
        }
    }
}
