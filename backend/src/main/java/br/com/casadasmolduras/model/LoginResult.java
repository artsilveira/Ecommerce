package br.com.casadasmolduras.model;

public final class LoginResult {
    private final RegisteredUser user;
    private final String token;

    public LoginResult(RegisteredUser user, String token) {
        this.user = user;
        this.token = token;
    }

    public RegisteredUser user() {
        return user;
    }

    public String token() {
        return token;
    }
}
