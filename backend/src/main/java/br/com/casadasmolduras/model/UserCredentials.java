package br.com.casadasmolduras.model;

public final class UserCredentials {
    private final RegisteredUser user;
    private final String passwordHash;
    private final boolean active;
    private final boolean twoFactor;

    public UserCredentials(RegisteredUser user, String passwordHash, boolean active) {
        this(user, passwordHash, active, false);
    }

    public UserCredentials(RegisteredUser user, String passwordHash, boolean active, boolean twoFactor) {
        this.user = user;
        this.passwordHash = passwordHash;
        this.active = active;
        this.twoFactor = twoFactor;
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

    public boolean twoFactor() {
        return twoFactor;
    }
}
