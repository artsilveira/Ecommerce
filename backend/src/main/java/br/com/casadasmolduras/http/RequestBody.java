package br.com.casadasmolduras.http;

import br.com.casadasmolduras.exception.ApiException;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

public final class RequestBody {
    private RequestBody() {}

    public static String json(HttpExchange exchange, int maxBytes) throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json"))
            throw new ApiException(415, "UNSUPPORTED_MEDIA_TYPE", "Envie application/json em UTF-8.");
        byte[] bytes = exchange.getRequestBody().readNBytes(maxBytes + 1);
        if (bytes.length > maxBytes)
            throw new ApiException(413, "PAYLOAD_TOO_LARGE", "Corpo excede " + maxBytes / 1024 + " KiB.");
        return utf8(bytes);
    }

    public static String utf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }

    public static void requireEmpty(HttpExchange exchange, String message) throws IOException {
        if (exchange.getRequestBody().readNBytes(1).length != 0)
            throw new ApiException(400, "INVALID_REQUEST", message);
    }
}
