package br.com.casadasmolduras.http;

import com.sun.net.httpserver.HttpExchange;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public final class QueryParams {
    private QueryParams() {}

    public static boolean present(HttpExchange exchange) {
        String query = exchange.getRequestURI().getRawQuery();
        return query != null && !query.isEmpty();
    }

    public static Map<String, String> parse(String query, Set<String> allowed) {
        Map<String, String> values = new HashMap<>();
        if (query == null || query.isEmpty()) return values;
        for (String part : query.split("&", -1)) {
            String[] pair = part.split("=", -1);
            if (pair.length != 2) throw new IllegalArgumentException();
            String name = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
            if (!allowed.contains(name) || value.isEmpty() || values.put(name, value) != null)
                throw new IllegalArgumentException();
        }
        return values;
    }

    public static int page(Map<String, String> values) {
        String page = values.getOrDefault("page", "1");
        if (!page.matches("[1-9][0-9]{0,9}") || Long.parseLong(page) > Integer.MAX_VALUE)
            throw new IllegalArgumentException();
        return Integer.parseInt(page);
    }
}
