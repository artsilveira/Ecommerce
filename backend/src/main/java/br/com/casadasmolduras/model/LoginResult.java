package br.com.casadasmolduras.model;

public final class LoginResult {
    private final RegisteredUser user;
    private final String token;
    private final String challenge;

    public LoginResult(RegisteredUser user, String token) {
        this(user, token, null);
    }

    private LoginResult(RegisteredUser user, String token, String challenge) {
        this.user = user;
        this.token = token;
        this.challenge = challenge;
    }

    public static LoginResult twoFactorRequired(RegisteredUser user, String challenge) {
        return new LoginResult(user, null, challenge);
    }

    public String challenge() {
        return challenge;
    }

    public RegisteredUser user() {
        return user;
    }

    public String token() {
        return token;
    }
}
