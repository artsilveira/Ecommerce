package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

public class RetentionRepository {
    public record Purge(int sessions, int passwordResetTokens, int emailVerificationTokens, int storeNotifications) {}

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
                                age),
                        delete(
                                connection,
                                "DELETE FROM public.store_notifications WHERE created_at < CURRENT_TIMESTAMP - make_interval(secs => ?)",
                                age));
                connection.commit();
                return purge;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public Set<String> uploadedPhotosInUse(String prefix) throws SQLException {
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT image_url FROM public.product_images WHERE starts_with(image_url, ?)")) {
            statement.setString(1, prefix);
            Set<String> urls = new HashSet<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) urls.add(result.getString(1));
            }
            return urls;
        }
    }

    private static int delete(Connection connection, String sql, Duration age) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, age.toSeconds());
            return statement.executeUpdate();
        }
    }
}
