package br.com.casadasmolduras.payment;

import br.com.casadasmolduras.config.MercadoPagoSettings;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class MercadoPagoClient implements MercadoPagoApi {
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX").withZone(ZoneOffset.ofHours(-3));
    private static final Gson GSON = new Gson();

    private final MercadoPagoSettings settings;
    private final HttpClient http;

    public MercadoPagoClient(MercadoPagoSettings settings) {
        this.settings = settings;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public String createPreference(PreferenceRequest request) throws IOException {
        JsonObject item = new JsonObject();
        item.addProperty("id", request.reference());
        item.addProperty("title", request.title());
        item.addProperty("quantity", 1);
        item.addProperty("currency_id", "BRL");
        item.addProperty("unit_price", request.amount());
        JsonArray items = new JsonArray();
        items.add(item);

        JsonObject backUrls = new JsonObject();
        for (String name : List.of("success", "failure", "pending")) backUrls.addProperty(name, request.returnUrl());

        JsonArray excluded = new JsonArray();
        for (String type : List.of("ticket", "atm")) {
            JsonObject entry = new JsonObject();
            entry.addProperty("id", type);
            excluded.add(entry);
        }
        JsonObject methods = new JsonObject();
        methods.add("excluded_payment_types", excluded);

        JsonObject body = new JsonObject();
        body.add("items", items);
        body.addProperty("external_reference", request.reference());
        body.add("back_urls", backUrls);
        body.add("payment_methods", methods);
        body.addProperty("expires", true);
        body.addProperty("expiration_date_to", DATE.format(request.expiresAt()));
        body.addProperty("date_of_expiration", DATE.format(request.expiresAt()));
        if (settings.published()) {
            body.addProperty("auto_return", "approved");
            body.addProperty("notification_url", settings.siteUrl() + "/api/payments/mercadopago/webhook");
        }

        JsonObject response = send(HttpRequest.newBuilder(URI.create(settings.apiUrl() + "/checkout/preferences"))
                .header("Content-Type", "application/json")
                .header("X-Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body))));
        String url = text(response, "init_point");
        if (url == null || !url.startsWith("https://"))
            throw new IOException("Mercado Pago não devolveu o endereço de pagamento.");
        return url;
    }

    @Override
    public Refund refund(String paymentId, BigDecimal amount, String idempotencyKey) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("amount", amount);
        return readRefund(send(HttpRequest.newBuilder(URI.create(refunds(paymentId)))
                .header("Content-Type", "application/json")
                .header("X-Idempotency-Key", idempotencyKey)
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body)))));
    }

    @Override
    public Refund refund(String paymentId, String refundId) throws IOException {
        return readRefund(send(HttpRequest.newBuilder(
                        URI.create(refunds(paymentId) + "/" + URLEncoder.encode(refundId, StandardCharsets.UTF_8)))
                .GET()));
    }

    private String refunds(String paymentId) {
        return settings.apiUrl() + "/v1/payments/" + URLEncoder.encode(paymentId, StandardCharsets.UTF_8) + "/refunds";
    }

    private static Refund readRefund(JsonObject json) throws IOException {
        String id = text(json, "id");
        String status = text(json, "status");
        if (id == null || !id.matches("[0-9]{1,30}") || status == null)
            throw new IOException("Resposta de estorno inválida.");
        return new Refund(id, status);
    }

    @Override
    public Payment payment(String id) throws IOException {
        return read(send(HttpRequest.newBuilder(
                        URI.create(settings.apiUrl() + "/v1/payments/" + URLEncoder.encode(id, StandardCharsets.UTF_8)))
                .GET()));
    }

    @Override
    public List<Payment> search(String externalReference) throws IOException {
        String query = "external_reference=" + URLEncoder.encode(externalReference, StandardCharsets.UTF_8)
                + "&sort=date_created&criteria=desc&limit=50";
        JsonObject response =
                send(HttpRequest.newBuilder(URI.create(settings.apiUrl() + "/v1/payments/search?" + query))
                        .GET());
        List<Payment> payments = new ArrayList<>();
        JsonElement results = response.get("results");
        if (results == null || !results.isJsonArray()) throw new IOException("Resposta de busca inválida.");
        for (JsonElement result : results.getAsJsonArray()) {
            if (!result.isJsonObject()) throw new IOException("Resposta de busca inválida.");
            payments.add(read(result.getAsJsonObject()));
        }
        return List.copyOf(payments);
    }

    private JsonObject send(HttpRequest.Builder builder) throws IOException {
        HttpRequest request = builder.header("Authorization", "Bearer " + settings.accessToken())
                .header("Accept", "application/json")
                .timeout(Duration.ofSeconds(20))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Consulta ao Mercado Pago interrompida.", exception);
        }
        if (response.statusCode() / 100 != 2)
            throw new MercadoPagoException(
                    response.statusCode(),
                    "Mercado Pago respondeu " + response.statusCode() + " em "
                            + request.uri().getPath() + ".");
        try {
            JsonElement json = GSON.fromJson(response.body(), JsonElement.class);
            if (json == null || !json.isJsonObject()) throw new IOException("Resposta do Mercado Pago inválida.");
            return json.getAsJsonObject();
        } catch (JsonParseException exception) {
            throw new IOException("Resposta do Mercado Pago inválida.", exception);
        }
    }

    private static Payment read(JsonObject json) throws IOException {
        String id = text(json, "id");
        BigDecimal amount;
        try {
            amount = json.get("transaction_amount").getAsBigDecimal();
        } catch (RuntimeException exception) {
            throw new IOException("Pagamento sem valor.", exception);
        }
        if (id == null || !id.matches("[0-9]{1,30}")) throw new IOException("Pagamento sem identificador.");
        return new Payment(
                id,
                text(json, "status"),
                text(json, "status_detail"),
                text(json, "external_reference"),
                amount,
                text(json, "currency_id"),
                text(json, "payment_type_id"),
                text(json, "payment_method_id"));
    }

    private static String text(JsonObject json, String name) {
        JsonElement value = json.get(name);
        return value == null || value.isJsonNull() || !value.isJsonPrimitive() ? null : value.getAsString();
    }
}
