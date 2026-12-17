package br.com.casadasmolduras.service;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.CustomOrder;
import br.com.casadasmolduras.model.OrderDetail;
import br.com.casadasmolduras.payment.MercadoPagoApi;
import br.com.casadasmolduras.repository.CustomOrderPaymentRepository;
import br.com.casadasmolduras.repository.CustomOrderRepository;
import br.com.casadasmolduras.repository.OrderRepository;
import br.com.casadasmolduras.repository.PaymentAlertRepository;
import br.com.casadasmolduras.repository.PaymentRepository;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MercadoPagoCheckout {
    private static final Logger LOGGER = Logger.getLogger(MercadoPagoCheckout.class.getName());
    private static final String PREFIX = "pedido-";
    private static final Pattern CUSTOM = Pattern.compile("encomenda-([1-9][0-9]{0,17})-(sinal|saldo)");
    private static final Duration CUSTOM_EXPIRATION = Duration.ofHours(24);

    public record CustomReference(long orderId, String installment) {}

    private final MercadoPagoApi api;
    private final PaymentRepository payments;
    private final OrderRepository orders;
    private final CustomOrderPaymentRepository customPayments;
    private final CustomOrderRepository customOrders;
    private final PaymentAlertRepository alerts;
    private final String siteUrl;

    public MercadoPagoCheckout(
            MercadoPagoApi api,
            PaymentRepository payments,
            OrderRepository orders,
            CustomOrderPaymentRepository customPayments,
            CustomOrderRepository customOrders,
            PaymentAlertRepository alerts,
            String siteUrl) {
        this.api = api;
        this.payments = payments;
        this.orders = orders;
        this.customPayments = customPayments;
        this.customOrders = customOrders;
        this.alerts = alerts;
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

    public String startCustom(long userId, long orderId) throws SQLException {
        CustomOrderPaymentRepository.Payable payable = customPayments.payable(userId, orderId);
        boolean deposit = payable.installment().equals("DEPOSIT");
        try {
            return api.createPreference(new MercadoPagoApi.PreferenceRequest(
                    customReference(orderId, payable.installment()),
                    (deposit ? "Sinal" : "Saldo") + " da encomenda #" + orderId + " - Casa das Molduras",
                    payable.amount(),
                    Instant.now().plus(CUSTOM_EXPIRATION),
                    siteUrl + "/pagamento/encomenda/" + orderId));
        } catch (IOException exception) {
            LOGGER.warning("Falha ao criar pagamento de encomenda no Mercado Pago: " + exception.getMessage());
            throw unavailable();
        }
    }

    public CustomOrder syncCustom(long userId, long orderId) throws SQLException {
        customOrders.findForCustomer(userId, orderId);
        try {
            for (String installment : new String[] {"DEPOSIT", "BALANCE"})
                for (MercadoPagoApi.Payment payment : api.search(customReference(orderId, installment)))
                    record(payment);
        } catch (IOException exception) {
            LOGGER.warning("Falha ao consultar pagamentos de encomenda no Mercado Pago: " + exception.getMessage());
            throw unavailable();
        }
        return customOrders.findForCustomer(userId, orderId);
    }

    public void notified(String paymentId) throws IOException, SQLException {
        record(api.payment(paymentId));
    }

    private void record(MercadoPagoApi.Payment payment) throws SQLException {
        Optional<Long> orderId = orderId(payment.externalReference());
        Optional<CustomReference> custom = customReference(payment.externalReference());
        if (orderId.isEmpty() && custom.isEmpty()) return;
        PaymentAlertRepository.Target target = orderId.isPresent()
                ? PaymentAlertRepository.Target.order(orderId.get())
                : PaymentAlertRepository.Target.customOrder(custom.get().orderId());
        if ("refunded".equals(payment.status()) || "charged_back".equals(payment.status())) {
            alerts.reversed(target, payment.id(), payment.status(), payment.amount());
            return;
        }
        Optional<PaymentRepository.ProviderPayment> outcome = outcome(payment);
        if (outcome.isEmpty()) {
            if ("approved".equals(payment.status()))
                alerts.unsupported(
                        target,
                        payment.id(),
                        payment.amount(),
                        "Pagamento " + payment.id() + " do Mercado Pago foi aprovado "
                                + (!"BRL".equals(payment.currency())
                                        ? "em moeda " + payment.currency()
                                        : "com a forma " + payment.paymentType())
                                + ", que a loja não registra. Estorne pelo painel do Mercado Pago.");
            return;
        }
        if (orderId.isPresent()) payments.record(orderId.get(), outcome.get());
        else customPayments.record(custom.get().orderId(), custom.get().installment(), outcome.get());
    }

    static String customReference(long orderId, String installment) {
        return "encomenda-" + orderId + (installment.equals("DEPOSIT") ? "-sinal" : "-saldo");
    }

    static Optional<CustomReference> customReference(String reference) {
        if (reference == null) return Optional.empty();
        Matcher matcher = CUSTOM.matcher(reference);
        if (!matcher.matches()) return Optional.empty();
        return Optional.of(new CustomReference(
                Long.parseLong(matcher.group(1)), matcher.group(2).equals("sinal") ? "DEPOSIT" : "BALANCE"));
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
        if (!"BRL".equals(payment.currency())) return Optional.empty();
        String method = method(payment);
        if (method == null) return Optional.empty();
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
