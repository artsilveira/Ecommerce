package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;

public class PasswordResetRepository {
    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public boolean create(long userId, String tokenHash, Duration validity, int hourlyLimit) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                boolean created = create(connection, userId, tokenHash, validity, hourlyLimit);
                connection.commit();
                return created;
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    public boolean resetPassword(String tokenHash, String passwordHash) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                boolean changed = resetPassword(connection, tokenHash, passwordHash);
                if (changed) connection.commit();
                else connection.rollback();
                return changed;
            } catch (SQLException | RuntimeException exception) {
                rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static boolean create(
            Connection connection, long userId, String tokenHash, Duration validity, int hourlyLimit)
            throws SQLException {
        if (!lockActiveUser(connection, userId)) return false;
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT count(*) FROM public.password_reset_tokens
            WHERE user_id = ? AND requested_at > CURRENT_TIMESTAMP - interval '1 hour'
            """)) {
            statement.setLong(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                if (result.getLong(1) >= hourlyLimit) return false;
            }
        }
        invalidatePending(connection, userId);
        try (PreparedStatement statement = connection.prepareStatement("""
            INSERT INTO public.password_reset_tokens (user_id, token_hash, expires_at)
            VALUES (?, ?, CURRENT_TIMESTAMP + make_interval(secs => ?))
            """)) {
            statement.setLong(1, userId);
            statement.setString(2, tokenHash);
            statement.setLong(3, validity.toSeconds());
            statement.executeUpdate();
        }
        return true;
    }

    private static boolean resetPassword(Connection connection, String tokenHash, String passwordHash)
            throws SQLException {
        long tokenId;
        long userId;
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT id, user_id FROM public.password_reset_tokens
            WHERE token_hash = ? AND used_at IS NULL AND invalidated_at IS NULL AND expires_at > CURRENT_TIMESTAMP
            FOR UPDATE
            """)) {
            statement.setString(1, tokenHash);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return false;
                tokenId = result.getLong("id");
                userId = result.getLong("user_id");
            }
        }
        if (!lockActiveUser(connection, userId)) return false;
        try (PreparedStatement statement =
                connection.prepareStatement("UPDATE public.users SET password_hash = ? WHERE id = ?")) {
            statement.setString(1, passwordHash);
            statement.setLong(2, userId);
            statement.executeUpdate();
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE public.password_reset_tokens SET used_at = CURRENT_TIMESTAMP WHERE id = ?")) {
            statement.setLong(1, tokenId);
            statement.executeUpdate();
        }
        invalidatePending(connection, userId);
        try (PreparedStatement statement = connection.prepareStatement("""
            UPDATE public.sessions SET revoked_at = CURRENT_TIMESTAMP
            WHERE user_id = ? AND revoked_at IS NULL
            """)) {
            statement.setLong(1, userId);
            statement.executeUpdate();
        }
        return true;
    }

    private static boolean lockActiveUser(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT is_active FROM public.users WHERE id = ? FOR UPDATE")) {
            statement.setLong(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean("is_active");
            }
        }
    }

    private static void invalidatePending(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            UPDATE public.password_reset_tokens SET invalidated_at = CURRENT_TIMESTAMP
            WHERE user_id = ? AND used_at IS NULL AND invalidated_at IS NULL
            """)) {
            statement.setLong(1, userId);
            statement.executeUpdate();
        }
    }

    private static void rollback(Connection connection, Exception exception) {
        try {
            connection.rollback();
        } catch (SQLException rollbackException) {
            exception.addSuppressed(rollbackException);
        }
    }
}
