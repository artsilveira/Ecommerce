package br.com.casadasmolduras;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.config.EmailVerificationSettings;
import br.com.casadasmolduras.config.MailSettings;
import br.com.casadasmolduras.config.PasswordResetSettings;
import br.com.casadasmolduras.config.PaymentSettings;
import br.com.casadasmolduras.config.ProposalSettings;
import br.com.casadasmolduras.config.ServerSettings;
import br.com.casadasmolduras.config.StoreNotificationSettings;
import br.com.casadasmolduras.config.StoreSettings;
import br.com.casadasmolduras.handler.AdminOrderHandler;
import br.com.casadasmolduras.handler.AuthHandler;
import br.com.casadasmolduras.handler.CatalogAdminHandler;
import br.com.casadasmolduras.handler.CategoryHandler;
import br.com.casadasmolduras.handler.CounterSaleHandler;
import br.com.casadasmolduras.handler.CustomOrderHandler;
import br.com.casadasmolduras.handler.EmailVerificationHandler;
import br.com.casadasmolduras.handler.HealthHandler;
import br.com.casadasmolduras.handler.InventoryHandler;
import br.com.casadasmolduras.handler.OrderHandler;
import br.com.casadasmolduras.handler.PasswordResetHandler;
import br.com.casadasmolduras.handler.PaymentAlertHandler;
import br.com.casadasmolduras.handler.PaymentHandler;
import br.com.casadasmolduras.handler.PaymentProviderHandler;
import br.com.casadasmolduras.handler.ProductHandler;
import br.com.casadasmolduras.handler.ProductPhotoHandler;
import br.com.casadasmolduras.handler.ProposalHandler;
import br.com.casadasmolduras.handler.QuoteHandler;
import br.com.casadasmolduras.handler.RegisterHandler;
import br.com.casadasmolduras.handler.StoreHandler;
import br.com.casadasmolduras.handler.SupportRequestHandler;
import br.com.casadasmolduras.handler.TwoFactorHandler;
import br.com.casadasmolduras.handler.UploadedFileHandler;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.mail.Mailer;
import br.com.casadasmolduras.mail.OutboxMailer;
import br.com.casadasmolduras.mail.SmtpMailer;
import br.com.casadasmolduras.payment.MercadoPagoClient;
import br.com.casadasmolduras.payment.PaymentGateway;
import br.com.casadasmolduras.payment.SimulatedPaymentGateway;
import br.com.casadasmolduras.payment.UnavailablePaymentGateway;
import br.com.casadasmolduras.repository.AdminOrderRepository;
import br.com.casadasmolduras.repository.CatalogAdminRepository;
import br.com.casadasmolduras.repository.CategoryRepository;
import br.com.casadasmolduras.repository.CounterSaleRepository;
import br.com.casadasmolduras.repository.CustomOrderPaymentRepository;
import br.com.casadasmolduras.repository.CustomOrderRepository;
import br.com.casadasmolduras.repository.EmailVerificationRepository;
import br.com.casadasmolduras.repository.InventoryRepository;
import br.com.casadasmolduras.repository.MercadoPagoRefunds;
import br.com.casadasmolduras.repository.OrderRepository;
import br.com.casadasmolduras.repository.PasswordResetRepository;
import br.com.casadasmolduras.repository.PaymentAlertRepository;
import br.com.casadasmolduras.repository.PaymentRepository;
import br.com.casadasmolduras.repository.ProductRepository;
import br.com.casadasmolduras.repository.ProposalRepository;
import br.com.casadasmolduras.repository.QuoteRepository;
import br.com.casadasmolduras.repository.RetentionRepository;
import br.com.casadasmolduras.repository.SessionRepository;
import br.com.casadasmolduras.repository.StoreNotifications;
import br.com.casadasmolduras.repository.SupportRequestRepository;
import br.com.casadasmolduras.repository.TwoFactorRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.service.AuthenticationService;
import br.com.casadasmolduras.service.EmailVerificationService;
import br.com.casadasmolduras.service.MercadoPagoCheckout;
import br.com.casadasmolduras.service.PasswordResetService;
import br.com.casadasmolduras.service.RegistrationService;
import br.com.casadasmolduras.storage.ProductPhotos;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.regex.Pattern;

public class Application {

    private static final Logger LOGGER = Logger.getLogger(Application.class.getName());
    private static final Pattern ORDER_PAYMENTS = Pattern.compile("/api/orders/[^/]+/payments(?:/.*)?");
    private static final Pattern QUOTE_PROPOSALS = Pattern.compile("/api/quotes/[^/]+/proposals(?:/.*)?");
    private static final Pattern QUOTE_CUSTOM_ORDER =
            Pattern.compile("/api/quotes/[^/]+/(?:approval|custom-order)(?:/.*)?");
    private static final Pattern ADMIN_QUOTE_PROPOSALS = Pattern.compile("/api/admin/quotes/[^/]+/proposals(?:/.*)?");
    private static final Pattern ADMIN_QUOTE_CUSTOM_ORDER =
            Pattern.compile("/api/admin/quotes/[^/]+/custom-order(?:/.*)?");

    public static void main(String[] args) throws IOException {
        try {
            start();
        } catch (IllegalArgumentException | IllegalStateException exception) {
            System.err.println("Configuração inválida: " + exception.getMessage());
            System.exit(1);
        }
    }

    private static void start() throws IOException {
        var serverSettings = ServerSettings.fromEnvironment();
        var authSettings = AuthSettings.fromEnvironment();
        var paymentSettings = PaymentSettings.fromEnvironment(serverSettings, authSettings);
        var storeSettings = StoreSettings.fromEnvironment(serverSettings, authSettings);
        PaymentGateway paymentGateway = switch (paymentSettings.mode()) {
            case SIMULATED -> new SimulatedPaymentGateway();
            case MERCADO_PAGO -> new UnavailablePaymentGateway();
        };
        limitRequestTime();
        HttpServer server = HttpServer.create(new InetSocketAddress(serverSettings.host(), serverSettings.port()), 0);

        server.createContext("/health", new HealthHandler(DatabaseConnection::isAvailable));
        server.createContext("/api/categories", new CategoryHandler(new CategoryRepository()));
        server.createContext("/api/products", new ProductHandler(new ProductRepository()));
        server.createContext("/api/store", new StoreHandler(storeSettings));

        var hasher = new PasswordHasher();
        var throttle = AuthThrottle.fromEnvironment(Clock.systemUTC());
        var mailSettings = MailSettings.fromEnvironment();
        var mailer = mailer(mailSettings);
        var storeNotifications =
                new StoreNotifications(mailer, StoreNotificationSettings.fromEnvironment(mailSettings));
        var verification = new EmailVerificationService(
                new EmailVerificationRepository(),
                mailer,
                EmailVerificationSettings.fromEnvironment(),
                Executors.newVirtualThreadPerTaskExecutor());
        server.createContext(
                "/api/auth/register",
                new RegisterHandler(
                        new RegistrationService(new UserRepository(), hasher, verification::welcome), throttle));

        var twoFactor = new TwoFactorRepository();
        var authentication = new AuthenticationService(
                new UserRepository(), new SessionRepository(), twoFactor, hasher, Clock.systemUTC());
        var guard = new SessionGuard(authentication, authSettings);
        AuthHandler authHandler = new AuthHandler(authentication, authSettings, throttle);
        server.createContext("/api/auth/login", authHandler);
        server.createContext("/api/auth/me", authHandler);
        server.createContext("/api/auth/logout", authHandler);
        server.createContext(
                "/api/auth/password-reset",
                new PasswordResetHandler(passwordResetService(hasher, mailer), authSettings, throttle));
        server.createContext(
                "/api/auth/email-verification",
                new EmailVerificationHandler(verification, guard, authSettings, throttle));
        server.createContext(
                "/api/auth/two-factor", new TwoFactorHandler(twoFactor, guard, throttle, Clock.systemUTC()));

        var checkoutSettings = CheckoutSettings.fromEnvironment();
        var orders = new OrderRepository(checkoutSettings);
        var orderHandler = new OrderHandler(orders, guard, checkoutSettings);
        var payments = new PaymentRepository(orders, paymentGateway);
        var customOrders = new CustomOrderRepository(checkoutSettings);
        var customOrderPayments = new CustomOrderPaymentRepository(paymentGateway);
        var paymentAlerts = new PaymentAlertRepository();
        var mercadoPago = paymentSettings.mercadoPago();
        var checkout = mercadoPago == null
                ? null
                : new MercadoPagoCheckout(
                        new MercadoPagoClient(mercadoPago),
                        payments,
                        orders,
                        customOrderPayments,
                        customOrders,
                        paymentAlerts,
                        mercadoPago.siteUrl());
        var paymentHandler = new PaymentHandler(payments, guard, checkout);
        server.createContext(
                "/api/payments",
                new PaymentProviderHandler(
                        paymentSettings.mode(), checkout, mercadoPago == null ? null : mercadoPago.webhookSecret()));
        server.createContext("/api/checkout", orderHandler);
        server.createContext("/api/orders", ordersRouter(orderHandler, paymentHandler));
        server.createContext("/api/admin/orders", new AdminOrderHandler(new AdminOrderRepository(orders), guard));
        server.createContext("/api/admin/payment-alerts", new PaymentAlertHandler(paymentAlerts, guard));
        server.createContext("/api/admin/inventory", new InventoryHandler(new InventoryRepository(), guard));
        server.createContext("/api/admin/catalog", new CatalogAdminHandler(new CatalogAdminRepository(), guard));
        var photos = ProductPhotos.fromEnvironment();
        server.createContext("/api/admin/uploads", new ProductPhotoHandler(photos, guard));
        server.createContext("/uploads", new UploadedFileHandler(photos));
        server.createContext("/api/admin/counter-sales", new CounterSaleHandler(new CounterSaleRepository(), guard));

        var quotes = new QuoteRepository();
        var proposals = new ProposalRepository(ProposalSettings.fromEnvironment());
        var customerCustomOrders = new CustomOrderHandler(customOrders, customOrderPayments, guard, false, checkout);
        var adminCustomOrders = new CustomOrderHandler(customOrders, customOrderPayments, guard, true);
        server.createContext(
                "/api/quotes",
                customerQuotesRouter(
                        new QuoteHandler(quotes, guard, false),
                        new ProposalHandler(proposals, guard, false),
                        customerCustomOrders));
        server.createContext(
                "/api/admin/quotes",
                adminQuotesRouter(
                        new QuoteHandler(quotes, guard, true),
                        new ProposalHandler(proposals, guard, true),
                        adminCustomOrders));
        server.createContext("/api/custom-orders", customerCustomOrders);
        server.createContext("/api/admin/custom-orders", adminCustomOrders);

        var supportRequests = new SupportRequestRepository();
        server.createContext("/api/support-requests", new SupportRequestHandler(supportRequests, guard, false));
        server.createContext("/api/admin/support-requests", new SupportRequestHandler(supportRequests, guard, true));

        var httpExecutor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(httpExecutor);
        var refunds = mercadoPago == null ? null : new MercadoPagoRefunds(new MercadoPagoClient(mercadoPago));
        var maintenance =
                scheduleMaintenance(orders, proposals, new RetentionRepository(), photos, storeNotifications, refunds);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            maintenance.shutdownNow();
            server.stop(1);
            httpExecutor.shutdown();
            DatabaseConnection.close();
        }));
        server.start();

        System.out.println("Servidor iniciado em http://" + serverSettings.host() + ":" + serverSettings.port());
    }

    private static void limitRequestTime() {
        if (System.getProperty("sun.net.httpserver.maxReqTime") == null)
            System.setProperty("sun.net.httpserver.maxReqTime", "30");
        if (System.getProperty("sun.net.httpserver.maxRspTime") == null)
            System.setProperty("sun.net.httpserver.maxRspTime", "60");
    }

    private static Mailer mailer(MailSettings mailSettings) {
        return mailSettings.transport() == MailSettings.Transport.SMTP
                ? new SmtpMailer(mailSettings, Clock.systemDefaultZone())
                : new OutboxMailer(mailSettings.outbox(), mailSettings.from(), Clock.systemDefaultZone());
    }

    private static PasswordResetService passwordResetService(PasswordHasher hasher, Mailer mailer) {
        return new PasswordResetService(
                new UserRepository(),
                new PasswordResetRepository(),
                hasher,
                mailer,
                PasswordResetSettings.fromEnvironment(),
                Executors.newVirtualThreadPerTaskExecutor());
    }

    private static HttpHandler ordersRouter(HttpHandler orders, HttpHandler payments) {
        return exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (ORDER_PAYMENTS.matcher(path).matches()) payments.handle(exchange);
            else orders.handle(exchange);
        };
    }

    private static HttpHandler customerQuotesRouter(
            HttpHandler quotes, HttpHandler proposals, HttpHandler customOrders) {
        return exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (QUOTE_PROPOSALS.matcher(path).matches()) proposals.handle(exchange);
            else if (QUOTE_CUSTOM_ORDER.matcher(path).matches()) customOrders.handle(exchange);
            else quotes.handle(exchange);
        };
    }

    private static HttpHandler adminQuotesRouter(HttpHandler quotes, HttpHandler proposals, HttpHandler customOrders) {
        return exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (ADMIN_QUOTE_PROPOSALS.matcher(path).matches()) proposals.handle(exchange);
            else if (ADMIN_QUOTE_CUSTOM_ORDER.matcher(path).matches()) customOrders.handle(exchange);
            else quotes.handle(exchange);
        };
    }

    private static ScheduledExecutorService scheduleMaintenance(
            OrderRepository orders,
            ProposalRepository proposals,
            RetentionRepository retention,
            ProductPhotos photos,
            StoreNotifications notifications,
            MercadoPagoRefunds refunds) {
        var maintenance = Executors.newScheduledThreadPool(3, task -> {
            Thread thread = new Thread(task, "maintenance");
            thread.setDaemon(true);
            return thread;
        });
        maintenance.scheduleWithFixedDelay(
                () -> {
                    run("Falha ao expirar reservas.", orders::expirePending);
                    run("Falha ao expirar propostas.", proposals::expire);
                },
                0,
                30,
                TimeUnit.SECONDS);
        maintenance.scheduleWithFixedDelay(
                () -> {
                    run("Falha ao apagar sessões e links vencidos.", () -> retention.purgeExpired(Duration.ofDays(30)));
                    run(
                            "Falha ao apagar fotos sem uso.",
                            () -> photos.removeUnused(
                                    retention.uploadedPhotosInUse(ProductPhotos.URL_PREFIX), Duration.ofDays(1)));
                },
                1,
                24 * 60,
                TimeUnit.MINUTES);
        maintenance.scheduleWithFixedDelay(
                () -> run("Falha ao enviar avisos para a loja.", notifications::processDue), 10, 30, TimeUnit.SECONDS);
        if (refunds != null)
            maintenance.scheduleWithFixedDelay(
                    () -> run("Falha ao processar estornos do Mercado Pago.", refunds::processDue),
                    5,
                    15,
                    TimeUnit.SECONDS);
        return maintenance;
    }

    private interface Task {
        void run() throws Exception;
    }

    private static void run(String failure, Task task) {
        try {
            task.run();
        } catch (Exception exception) {
            LOGGER.warning(failure + " Tipo: " + exception.getClass().getSimpleName());
        }
    }
}
