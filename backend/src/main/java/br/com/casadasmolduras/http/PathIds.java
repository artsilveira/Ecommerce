package br.com.casadasmolduras.http;

import br.com.casadasmolduras.exception.ApiException;

public final class PathIds {
    private PathIds() {}

    public static long parse(String value, String code, String message) {
        try {
            if (value == null || !value.matches("[1-9][0-9]*")) throw new NumberFormatException();
            return Long.parseLong(value);
        } catch (NumberFormatException exception) {
            throw new ApiException(400, code, message);
        }
    }
}
