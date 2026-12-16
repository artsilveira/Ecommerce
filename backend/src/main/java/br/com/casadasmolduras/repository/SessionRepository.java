package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.AuthenticationException;
import br.com.casadasmolduras.model.RegisteredUser;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

public class SessionRepository {
    public void create(long userId, String tokenHash, Instant expiresAt, String previousHash) throws SQLException {
        try (Connection connection = DatabaseConnection.open()) {
            connection.setAutoCommit(false);
            try {
                if (previousHash != null) revoke(connection, previousHash);
                String sql = """
                    INSERT INTO public.sessions (user_id, token_hash, expires_at)
                    SELECT id, ?, ? FROM public.users WHERE id = ? AND is_active = true
                    """;
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, tokenHash);
                    statement.setObject(2, OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC));
                    statement.setLong(3, userId);
                    if (statement.executeUpdate() != 1) throw new AuthenticationException();
                }
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
                throw exception;
            }
        }
    }

    public Optional<RegisteredUser> findActiveUser(String tokenHash) throws SQLException {
        String sql = """
            SELECT u.id, u.name, u.email, u.role
            FROM public.sessions AS s
            JOIN public.users AS u ON u.id = s.user_id
            WHERE s.token_hash = ?
              AND s.revoked_at IS NULL
              AND s.expires_at > CURRENT_TIMESTAMP
              AND u.is_active = true
            """;
        try (Connection connection = DatabaseConnection.open();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tokenHash);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return Optional.empty();
                return Optional.of(new RegisteredUser(
                        result.getLong("id"),
                        result.getString("name"),
                        result.getString("email"),
                        result.getString("role")));
            }
        }
    }

    public void revoke(String tokenHash) throws SQLException {
        try (Connection connection = DatabaseConnection.open()) {
            revoke(connection, tokenHash);
        }
    }

    private void revoke(Connection connection, String tokenHash) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            UPDATE public.sessions SET revoked_at = CURRENT_TIMESTAMP
            WHERE token_hash = ? AND revoked_at IS NULL
            """)) {
            statement.setString(1, tokenHash);
            statement.executeUpdate();
        }
    }
}
