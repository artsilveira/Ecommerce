package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;

public class EmailVerificationRepository {
    public enum Request {
        CREATED,
        ALREADY_VERIFIED,
        LIMIT_REACHED,
        INACTIVE
    }

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public Request create(long userId, String tokenHash, Duration validity, int hourlyLimit) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                Request request = create(connection, userId, tokenHash, validity, hourlyLimit);
                connection.commit();
                return request;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public boolean confirm(String tokenHash) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                boolean confirmed = confirm(connection, tokenHash);
                if (confirmed) connection.commit();
                else connection.rollback();
                return confirmed;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static Request create(
            Connection connection, long userId, String tokenHash, Duration validity, int hourlyLimit)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT is_active, email_verified_at IS NOT NULL AS verified FROM public.users WHERE id = ? FOR UPDATE")) {
            statement.setLong(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next() || !result.getBoolean("is_active")) return Request.INACTIVE;
                if (result.getBoolean("verified")) return Request.ALREADY_VERIFIED;
            }
        }
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT count(*) FROM public.email_verification_tokens
            WHERE user_id = ? AND requested_at > CURRENT_TIMESTAMP - interval '1 hour'
            """)) {
            statement.setLong(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                if (result.getLong(1) >= hourlyLimit) return Request.LIMIT_REACHED;
            }
        }
        invalidatePending(connection, userId);
        try (PreparedStatement statement = connection.prepareStatement("""
            INSERT INTO public.email_verification_tokens (user_id, token_hash, expires_at)
            VALUES (?, ?, CURRENT_TIMESTAMP + make_interval(secs => ?))
            """)) {
            statement.setLong(1, userId);
            statement.setString(2, tokenHash);
            statement.setLong(3, validity.toSeconds());
            statement.executeUpdate();
        }
        return Request.CREATED;
    }

    private static boolean confirm(Connection connection, String tokenHash) throws SQLException {
        long tokenId;
        long userId;
        try (PreparedStatement statement = connection.prepareStatement("""
            SELECT id, user_id FROM public.email_verification_tokens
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
        try (PreparedStatement statement = connection.prepareStatement("""
            UPDATE public.users SET email_verified_at = COALESCE(email_verified_at, CURRENT_TIMESTAMP)
            WHERE id = ? AND is_active = true
            """)) {
            statement.setLong(1, userId);
            if (statement.executeUpdate() != 1) return false;
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE public.email_verification_tokens SET used_at = CURRENT_TIMESTAMP WHERE id = ?")) {
            statement.setLong(1, tokenId);
            statement.executeUpdate();
        }
        invalidatePending(connection, userId);
        return true;
    }

    private static void invalidatePending(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            UPDATE public.email_verification_tokens SET invalidated_at = CURRENT_TIMESTAMP
            WHERE user_id = ? AND used_at IS NULL AND invalidated_at IS NULL
            """)) {
            statement.setLong(1, userId);
            statement.executeUpdate();
        }
    }
}
