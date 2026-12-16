package br.com.casadasmolduras.http;

import br.com.casadasmolduras.model.CheckoutRequest;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class CheckoutJson {
    public record Parsed(CheckoutRequest request, String reviewHash) {}

    public static Parsed parse(String json, boolean creation) throws IOException {
        Map<String, String> strings = new HashMap<>();
        Set<String> fields = new HashSet<>();
        List<CheckoutRequest.Item> items = null;
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!fields.add(name)) throw new IllegalArgumentException();
                if (name.equals("items")) {
                    items = new ArrayList<>();
                    reader.beginArray();
                    while (reader.hasNext()) {
                        if (items.size() == 100) throw new IllegalArgumentException();
                        Set<String> itemFields = new HashSet<>();
                        long id = 0;
                        int quantity = 0;
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String field = reader.nextName();
                            if (!Set.of("variantId", "quantity").contains(field)
                                    || !itemFields.add(field)
                                    || reader.peek() != JsonToken.NUMBER) throw new IllegalArgumentException();
                            String value = reader.nextString();
                            if (!value.matches("[1-9][0-9]*")) throw new IllegalArgumentException();
                            if (field.equals("variantId")) id = Long.parseLong(value);
                            else quantity = Integer.parseInt(value);
                        }
                        reader.endObject();
                        items.add(new CheckoutRequest.Item(id, quantity));
                    }
                    reader.endArray();
                } else {
                    if (!Set.of("fulfillmentMethod", "recipientName", "deliveryZone", "deliveryAddress", "reviewHash")
                                    .contains(name)
                            || (!creation && name.equals("reviewHash"))) throw new IllegalArgumentException();
                    if (reader.peek() == JsonToken.NULL
                            && (name.equals("deliveryZone") || name.equals("deliveryAddress"))) {
                        reader.nextNull();
                        strings.put(name, null);
                    } else {
                        if (reader.peek() != JsonToken.STRING) throw new IllegalArgumentException();
                        strings.put(name, reader.nextString());
                    }
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException();
        }
        String reviewHash = strings.get("reviewHash");
        if (creation && (reviewHash == null || !reviewHash.matches("[0-9a-f]{64}")))
            throw new IllegalArgumentException();
        return new Parsed(
                new CheckoutRequest(
                        items,
                        strings.get("fulfillmentMethod"),
                        strings.get("recipientName"),
                        strings.get("deliveryZone"),
                        strings.get("deliveryAddress")),
                reviewHash);
    }
}
