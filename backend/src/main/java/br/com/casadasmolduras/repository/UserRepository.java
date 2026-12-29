package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.exception.EmailAlreadyRegisteredException;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.model.UserCredentials;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

public class UserRepository {
    public RegisteredUser createCustomer(String name, String email, String passwordHash) throws SQLException {
        String sql = """
            INSERT INTO public.users (name, email, password_hash)
            VALUES (?, ?, ?)
            ON CONFLICT (lower(trim(email))) DO NOTHING
            RETURNING id, name, email, role, email_verified_at IS NOT NULL AS verified
            """;

        try (Connection connection = DatabaseConnection.open();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, name);
            statement.setString(2, email);
            statement.setString(3, passwordHash);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw new EmailAlreadyRegisteredException();
                return new RegisteredUser(
                        result.getLong("id"),
                        result.getString("name"),
                        result.getString("email"),
                        result.getString("role"),
                        result.getBoolean("verified"));
            }
        }
    }

    public Optional<UserCredentials> findCredentialsByEmail(String email) throws SQLException {
        String sql = """
            SELECT id, name, email, role, password_hash, is_active, email_verified_at IS NOT NULL AS verified,
                   totp_enabled_at IS NOT NULL AS two_factor
            FROM public.users
            WHERE lower(trim(email)) = ?
            """;
        try (Connection connection = DatabaseConnection.open();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, email);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return Optional.empty();
                return Optional.of(new UserCredentials(
                        new RegisteredUser(
                                result.getLong("id"),
                                result.getString("name"),
                                result.getString("email"),
                                result.getString("role"),
                                result.getBoolean("verified")),
                        result.getString("password_hash"),
                        result.getBoolean("is_active"),
                        result.getBoolean("two_factor")));
            }
        }
    }
}
