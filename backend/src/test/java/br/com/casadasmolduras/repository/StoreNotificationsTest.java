package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.StoreNotificationSettings;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class StoreNotificationsTest {
    static StoreNotifications notifications(String site) {
        return new StoreNotifications(message -> {}, new StoreNotificationSettings("loja@exemplo.test", site));
    }

    @Test
    void depositAndBalanceSayWhatToDoNext() {
        var deposit = notifications("https://loja.exemplo.test")
                .message(new StoreNotifications.CustomOrderPayment(
                        3,
                        "DEPOSIT",
                        new BigDecimal("60.00"),
                        new BigDecimal("120.00"),
                        "Bruno",
                        "bruno@exemplo.test"));
        assertEquals("Sinal da encomenda #3 pago — R$ 60,00", deposit.subject());
        assertTrue(deposit.body().contains("R$ 60,00 de R$ 120,00"), deposit.body());
        assertTrue(deposit.body().contains("já pode entrar em produção"), deposit.body());
        assertTrue(deposit.body().contains("https://loja.exemplo.test/#admin/custom-order/3"), deposit.body());
        var balance = notifications(null)
                .message(new StoreNotifications.CustomOrderPayment(
                        3,
                        "BALANCE",
                        new BigDecimal("60.00"),
                        new BigDecimal("120.00"),
                        "Bruno",
                        "bruno@exemplo.test"));
        assertEquals("Saldo da encomenda #3 pago — R$ 60,00", balance.subject());
        assertTrue(balance.body().contains("quitada"), balance.body());
        assertFalse(balance.body().contains("Abrir no painel"), balance.body());
    }

    @Test
    void supportRequestNamesTheCustomOrder() {
        var message = notifications(null)
                .message(new StoreNotifications.SupportRequest(
                        4, "Bruno", "bruno@exemplo.test", "CHANGE", null, 3L, "  Quero mudar a cor.  "));
        assertEquals("Nova solicitação de atendimento #4: Alteração da encomenda", message.subject());
        assertTrue(message.body().contains("sobre a encomenda #3."), message.body());
        assertTrue(message.body().contains("Quero mudar a cor.\n"), message.body());
    }

    @Test
    void moneyUsesBrazilianFormat() {
        assertEquals("R$ 1.234,50", StoreNotifications.money(new BigDecimal("1234.5")));
    }
}
