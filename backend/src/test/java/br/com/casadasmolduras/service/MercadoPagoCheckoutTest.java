package br.com.casadasmolduras.service;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.payment.MercadoPagoApi;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MercadoPagoCheckoutTest {
    static MercadoPagoApi.Payment payment(String status, String type, String method) {
        return new MercadoPagoApi.Payment(
                "77",
                status,
                "cc_rejected_insufficient_amount",
                "pedido-9",
                new BigDecimal("89.90"),
                "BRL",
                type,
                method);
    }

    @Test
    void customOrderReferencesNameTheInstallment() {
        assertEquals("encomenda-12-sinal", MercadoPagoCheckout.customReference(12, "DEPOSIT"));
        assertEquals("encomenda-12-saldo", MercadoPagoCheckout.customReference(12, "BALANCE"));
        assertEquals(
                Optional.of(new MercadoPagoCheckout.CustomReference(12, "DEPOSIT")),
                MercadoPagoCheckout.customReference("encomenda-12-sinal"));
        assertEquals(
                Optional.of(new MercadoPagoCheckout.CustomReference(12, "BALANCE")),
                MercadoPagoCheckout.customReference("encomenda-12-saldo"));
        for (String reference : new String[] {
            null,
            "",
            "pedido-12",
            "encomenda-12",
            "encomenda-0-sinal",
            "encomenda-012-sinal",
            "encomenda-12-total",
            "encomenda-12-sinal "
        }) assertEquals(Optional.empty(), MercadoPagoCheckout.customReference(reference), String.valueOf(reference));
        assertEquals(Optional.empty(), MercadoPagoCheckout.orderId("encomenda-12-sinal"));
    }

    @Test
    void onlyOwnReferencesPointToAnOrder() {
        assertEquals(Optional.of(9L), MercadoPagoCheckout.orderId("pedido-9"));
        assertEquals(Optional.of(1234L), MercadoPagoCheckout.orderId("pedido-1234"));
        for (String reference :
                new String[] {null, "", "9", "pedido-", "pedido-0", "pedido-09", "pedido-9 ", "encomenda-9"})
            assertEquals(Optional.empty(), MercadoPagoCheckout.orderId(reference), String.valueOf(reference));
    }

    @Test
    void finalStatusesBecomeAttemptsAndPendingOnesWait() {
        var approved = MercadoPagoCheckout.outcome(payment("approved", "credit_card", "master"))
                .orElseThrow();
        assertEquals("APPROVED", approved.status());
        assertEquals("CARD", approved.paymentMethod());
        assertNull(approved.failureCode());
        var declined = MercadoPagoCheckout.outcome(payment("rejected", "debit_card", "elo"))
                .orElseThrow();
        assertEquals("DECLINED", declined.status());
        assertEquals("cc_rejected_insufficient_amount", declined.failureCode());
        assertEquals(
                "PIX",
                MercadoPagoCheckout.outcome(payment("approved", "bank_transfer", "pix"))
                        .orElseThrow()
                        .paymentMethod());
        assertEquals(
                "WALLET",
                MercadoPagoCheckout.outcome(payment("approved", "account_money", "account_money"))
                        .orElseThrow()
                        .paymentMethod());
        for (String status : new String[] {"pending", "in_process", "authorized", "refunded", "charged_back", null})
            assertTrue(MercadoPagoCheckout.outcome(payment(status, "credit_card", "master"))
                    .isEmpty());
        assertTrue(MercadoPagoCheckout.outcome(payment("approved", "ticket", "bolbradesco"))
                .isEmpty());
        var dollars = new MercadoPagoApi.Payment(
                "78", "approved", null, "pedido-9", BigDecimal.TEN, "USD", "credit_card", "visa");
        assertTrue(MercadoPagoCheckout.outcome(dollars).isEmpty());
    }
}
