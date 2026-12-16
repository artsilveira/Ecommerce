package br.com.casadasmolduras.payment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WebhookSignatureTest {
    static final String SECRET = "segredo-de-teste";
    static final String REQUEST = "bb56a2f1-6aae-46ac-982e-9dcd3581d08e";
    static final String HEADER = "ts=1742505638683,v1=5023cbe9cab59a771f066474fc4889f3def17cc04e05e8c531946c6b4d61cbe2";

    @Test
    void acceptsTheSignatureMercadoPagoComputes() {
        assertTrue(WebhookSignature.valid(HEADER, REQUEST, "123456", SECRET));
        assertTrue(WebhookSignature.valid(
                " v1=" + HEADER.substring(20) + " , ts=1742505638683", REQUEST, "123456", SECRET));
    }

    @Test
    void lowercasesTheIdAndSkipsAMissingRequestId() {
        assertTrue(WebhookSignature.valid(
                "ts=1742505638,v1=59a8bdfa44b0fe613decf3fffa657dca3e8b601534c9f9ba75486340353b9c20",
                null,
                "ABC123",
                SECRET));
    }

    @Test
    void rejectsAnyChange() {
        assertFalse(WebhookSignature.valid(HEADER, REQUEST, "123457", SECRET));
        assertFalse(WebhookSignature.valid(HEADER, "outro", "123456", SECRET));
        assertFalse(WebhookSignature.valid(HEADER, REQUEST, "123456", "outro-segredo"));
        assertFalse(
                WebhookSignature.valid(HEADER.replace("1742505638683", "1742505638684"), REQUEST, "123456", SECRET));
        assertFalse(WebhookSignature.valid(null, REQUEST, "123456", SECRET));
        assertFalse(WebhookSignature.valid("ts=1742505638683", REQUEST, "123456", SECRET));
        assertFalse(WebhookSignature.valid("ts=1742505638683,v1=zz", REQUEST, "123456", SECRET));
        assertFalse(WebhookSignature.valid(HEADER, REQUEST, "123456", null));
    }
}
