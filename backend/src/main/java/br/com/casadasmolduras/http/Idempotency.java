package br.com.casadasmolduras.http;

import br.com.casadasmolduras.exception.ApiException;
import com.sun.net.httpserver.HttpExchange;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

public final class Idempotency {
    private static final Pattern FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private Idempotency() {}

    public static UUID key(HttpExchange exchange) {
        List<String> keys = exchange.getRequestHeaders().getOrDefault("Idempotency-Key", List.of());
        if (keys.size() != 1 || !FORMAT.matcher(keys.getFirst()).matches())
            throw new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "Informe uma chave UUID em Idempotency-Key.");
        return UUID.fromString(keys.getFirst());
    }

    public static UUID parse(String value) {
        if (value == null || !FORMAT.matcher(value).matches())
            throw new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "Chave UUID inválida.");
        return UUID.fromString(value);
    }
}
