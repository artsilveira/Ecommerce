package br.com.casadasmolduras.service;

import br.com.casadasmolduras.exception.EmailAlreadyRegisteredException;
import br.com.casadasmolduras.model.RegisterRequest;
import br.com.casadasmolduras.model.RegisteredUser;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.PasswordHasher;
import java.sql.SQLException;
import java.util.function.Consumer;

public class RegistrationService {
    private final UserRepository repository;
    private final PasswordHasher passwordHasher;
    private final Consumer<RegisteredUser> registered;

    public RegistrationService(
            UserRepository repository, PasswordHasher passwordHasher, Consumer<RegisteredUser> registered) {
        this.repository = repository;
        this.passwordHasher = passwordHasher;
        this.registered = registered;
    }

    public RegisteredUser register(RegisterRequest request) throws SQLException {
        if (repository.findCredentialsByEmail(request.email()).isPresent()) throw new EmailAlreadyRegisteredException();
        String hash = passwordHasher.hash(request.password());
        RegisteredUser user = repository.createCustomer(request.name(), request.email(), hash);
        registered.accept(user);
        return user;
    }
}
