package br.com.casadasmolduras.model;

public final class UserCredentials {
    private final RegisteredUser user;
    private final String passwordHash;
    private final boolean active;

    public UserCredentials(RegisteredUser user, String passwordHash, boolean active) {
        this.user = user;
        this.passwordHash = passwordHash;
        this.active = active;
    }

    public RegisteredUser user() {
        return user;
    }

    public String passwordHash() {
        return passwordHash;
    }

    public boolean active() {
        return active;
    }
}
