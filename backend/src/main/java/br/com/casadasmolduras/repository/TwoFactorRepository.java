package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

public class TwoFactorRepository {
    public record Status(String secret, boolean enabled) {}

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public Optional<Status> status(long userId) throws SQLException {
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT totp_secret, totp_enabled_at IS NOT NULL AS enabled FROM public.users WHERE id = ?")) {
            statement.setLong(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return Optional.empty();
                return Optional.of(new Status(result.getString("totp_secret"), result.getBoolean("enabled")));
            }
        }
    }

    public boolean prepare(long userId, String secret) throws SQLException {
        return update(
                "UPDATE public.users SET totp_secret = ?, totp_last_step = NULL WHERE id = ? AND totp_enabled_at IS NULL",
                secret,
                userId);
    }

    public boolean enable(long userId, String secret, long step) throws SQLException {
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement("""
                    UPDATE public.users
                    SET totp_enabled_at = CURRENT_TIMESTAMP, totp_last_step = ?
                    WHERE id = ? AND totp_secret = ? AND totp_enabled_at IS NULL
                    """)) {
            statement.setLong(1, step);
            statement.setLong(2, userId);
            statement.setString(3, secret);
            return statement.executeUpdate() == 1;
        }
    }

    public boolean useStep(long userId, long step) throws SQLException {
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement("""
                    UPDATE public.users SET totp_last_step = ?
                    WHERE id = ? AND totp_enabled_at IS NOT NULL AND (totp_last_step IS NULL OR totp_last_step < ?)
                    """)) {
            statement.setLong(1, step);
            statement.setLong(2, userId);
            statement.setLong(3, step);
            return statement.executeUpdate() == 1;
        }
    }

    public boolean disable(long userId) throws SQLException {
        return update(
                "UPDATE public.users SET totp_secret = NULL, totp_enabled_at = NULL, totp_last_step = NULL WHERE id = ? AND totp_enabled_at IS NOT NULL",
                null,
                userId);
    }

    private boolean update(String sql, String secret, long userId) throws SQLException {
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            int index = 1;
            if (secret != null) statement.setString(index++, secret);
            statement.setLong(index, userId);
            return statement.executeUpdate() == 1;
        }
    }
}
