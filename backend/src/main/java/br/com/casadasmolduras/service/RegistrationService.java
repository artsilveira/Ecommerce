package br.com.casadasmolduras.service;

import br.com.casadasmolduras.model.RegisterRequest;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.PasswordHasher;

import java.sql.SQLException;

public class RegistrationService {
    private final UserRepository repository;
    private final PasswordHasher passwordHasher;

    public RegistrationService(UserRepository repository, PasswordHasher passwordHasher) {
        this.repository = repository;
        this.passwordHasher = passwordHasher;
    }

    public RegisteredUser register(RegisterRequest request) throws SQLException {
        String hash = passwordHasher.hash(request.password());
        return repository.createCustomer(request.name(), request.email(), hash);
    }
}
