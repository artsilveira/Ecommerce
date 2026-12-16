package br.com.casadasmolduras.service;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.OrderDetail;
import br.com.casadasmolduras.payment.MercadoPagoApi;
import br.com.casadasmolduras.repository.OrderRepository;
import br.com.casadasmolduras.repository.PaymentRepository;
import java.io.IOException;
import java.sql.SQLException;
import java.util.Optional;
import java.util.logging.Logger;

public class MercadoPagoCheckout {
    private static final Logger LOGGER = Logger.getLogger(MercadoPagoCheckout.class.getName());
    private static final String PREFIX = "pedido-";

    private final MercadoPagoApi api;
    private final PaymentRepository payments;
    private final OrderRepository orders;
    private final String siteUrl;

    public MercadoPagoCheckout(MercadoPagoApi api, PaymentRepository payments, OrderRepository orders, String siteUrl) {
        this.api = api;
        this.payments = payments;
        this.orders = orders;
        this.siteUrl = siteUrl;
    }

    public String start(long userId, long orderId) throws SQLException {
        PaymentRepository.Payable payable = payments.payable(userId, orderId);
        try {
            return api.createPreference(new MercadoPagoApi.PreferenceRequest(
                    PREFIX + orderId,
                    "Pedido #" + orderId + " - Casa das Molduras",
                    payable.amount(),
                    payable.expiresAt(),
                    siteUrl + "/pagamento/" + orderId));
        } catch (IOException exception) {
            LOGGER.warning("Falha ao criar pagamento no Mercado Pago: " + exception.getMessage());
            throw unavailable();
        }
    }

    public OrderDetail sync(long userId, long orderId) throws SQLException {
        orders.find(userId, orderId);
        try {
            for (MercadoPagoApi.Payment payment : api.search(PREFIX + orderId)) record(payment);
        } catch (IOException exception) {
            LOGGER.warning("Falha ao consultar pagamentos no Mercado Pago: " + exception.getMessage());
            throw unavailable();
        }
        return orders.find(userId, orderId);
    }

    public void notified(String paymentId) throws IOException, SQLException {
        record(api.payment(paymentId));
    }

    private void record(MercadoPagoApi.Payment payment) throws SQLException {
        Optional<Long> orderId = orderId(payment.externalReference());
        if (orderId.isEmpty()) return;
        Optional<PaymentRepository.ProviderPayment> outcome = outcome(payment);
        if (outcome.isPresent()) payments.record(orderId.get(), outcome.get());
    }

    static Optional<Long> orderId(String reference) {
        if (reference == null || !reference.matches(PREFIX + "[1-9][0-9]{0,17}")) return Optional.empty();
        return Optional.of(Long.parseLong(reference.substring(PREFIX.length())));
    }

    static Optional<PaymentRepository.ProviderPayment> outcome(MercadoPagoApi.Payment payment) {
        String status = switch (String.valueOf(payment.status())) {
            case "approved" -> "APPROVED";
            case "rejected", "cancelled" -> "DECLINED";
            default -> null;
        };
        if (status == null) return Optional.empty();
        if (!"BRL".equals(payment.currency())) {
            LOGGER.severe("Pagamento " + payment.id() + " do Mercado Pago em moeda " + payment.currency() + ".");
            return Optional.empty();
        }
        String method = method(payment);
        if (method == null) {
            LOGGER.severe("Pagamento " + payment.id() + " do Mercado Pago com forma desconhecida: "
                    + payment.paymentType() + ".");
            return Optional.empty();
        }
        String failure = null;
        if (status.equals("DECLINED")) {
            String detail =
                    payment.statusDetail() == null || payment.statusDetail().isBlank()
                            ? payment.status()
                            : payment.statusDetail();
            failure = detail.length() > 50 ? detail.substring(0, 50) : detail;
        }
        return Optional.of(
                new PaymentRepository.ProviderPayment(payment.id(), status, failure, method, payment.amount()));
    }

    private static String method(MercadoPagoApi.Payment payment) {
        if ("pix".equals(payment.paymentMethod()) || "bank_transfer".equals(payment.paymentType())) return "PIX";
        return switch (String.valueOf(payment.paymentType())) {
            case "credit_card", "debit_card", "prepaid_card" -> "CARD";
            case "account_money", "digital_currency", "digital_wallet" -> "WALLET";
            default -> null;
        };
    }

    private static ApiException unavailable() {
        return new ApiException(
                502,
                "PAYMENT_PROVIDER_UNAVAILABLE",
                "Não foi possível falar com o Mercado Pago agora. Tente novamente em instantes.");
    }
}
