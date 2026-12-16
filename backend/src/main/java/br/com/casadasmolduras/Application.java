package br.com.casadasmolduras;

import br.com.casadasmolduras.config.AuthSettings;
import br.com.casadasmolduras.config.CheckoutSettings;
import br.com.casadasmolduras.config.DatabaseConnection;
import br.com.casadasmolduras.config.MailSettings;
import br.com.casadasmolduras.config.PasswordResetSettings;
import br.com.casadasmolduras.config.ProposalSettings;
import br.com.casadasmolduras.config.StoreSettings;
import br.com.casadasmolduras.handler.AdminOrderHandler;
import br.com.casadasmolduras.handler.AuthHandler;
import br.com.casadasmolduras.handler.CatalogAdminHandler;
import br.com.casadasmolduras.handler.CategoryHandler;
import br.com.casadasmolduras.handler.CounterSaleHandler;
import br.com.casadasmolduras.handler.CustomOrderHandler;
import br.com.casadasmolduras.handler.HealthHandler;
import br.com.casadasmolduras.handler.InventoryHandler;
import br.com.casadasmolduras.handler.OrderHandler;
import br.com.casadasmolduras.handler.PasswordResetHandler;
import br.com.casadasmolduras.handler.PaymentHandler;
import br.com.casadasmolduras.handler.ProductHandler;
import br.com.casadasmolduras.handler.ProposalHandler;
import br.com.casadasmolduras.handler.QuoteHandler;
import br.com.casadasmolduras.handler.RegisterHandler;
import br.com.casadasmolduras.handler.StoreHandler;
import br.com.casadasmolduras.handler.SupportRequestHandler;
import br.com.casadasmolduras.http.SessionGuard;
import br.com.casadasmolduras.mail.Mailer;
import br.com.casadasmolduras.mail.OutboxMailer;
import br.com.casadasmolduras.mail.SmtpMailer;
import br.com.casadasmolduras.payment.SimulatedPaymentGateway;
import br.com.casadasmolduras.repository.AdminOrderRepository;
import br.com.casadasmolduras.repository.CatalogAdminRepository;
import br.com.casadasmolduras.repository.CategoryRepository;
import br.com.casadasmolduras.repository.CounterSaleRepository;
import br.com.casadasmolduras.repository.CustomOrderPaymentRepository;
import br.com.casadasmolduras.repository.CustomOrderRepository;
import br.com.casadasmolduras.repository.InventoryRepository;
import br.com.casadasmolduras.repository.OrderRepository;
import br.com.casadasmolduras.repository.PasswordResetRepository;
import br.com.casadasmolduras.repository.PaymentRepository;
import br.com.casadasmolduras.repository.ProductRepository;
import br.com.casadasmolduras.repository.ProposalRepository;
import br.com.casadasmolduras.repository.QuoteRepository;
import br.com.casadasmolduras.repository.RetentionRepository;
import br.com.casadasmolduras.repository.SessionRepository;
import br.com.casadasmolduras.repository.SupportRequestRepository;
import br.com.casadasmolduras.repository.UserRepository;
import br.com.casadasmolduras.security.AuthThrottle;
import br.com.casadasmolduras.security.PasswordHasher;
import br.com.casadasmolduras.service.AuthenticationService;
import br.com.casadasmolduras.service.PasswordResetService;
import br.com.casadasmolduras.service.RegistrationService;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

public class Application {

    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8080), 0);

        server.createContext("/health", new HealthHandler(DatabaseConnection::isAvailable));
        server.createContext("/api/categories", new CategoryHandler(new CategoryRepository()));
        server.createContext("/api/products", new ProductHandler(new ProductRepository()));
        server.createContext("/api/store", new StoreHandler(StoreSettings.load()));

        var hasher = new PasswordHasher();
        var throttle = AuthThrottle.fromEnvironment(Clock.systemUTC());
        server.createContext(
                "/api/auth/register",
                new RegisterHandler(new RegistrationService(new UserRepository(), hasher), throttle));

        var authentication =
                new AuthenticationService(new UserRepository(), new SessionRepository(), hasher, Clock.systemUTC());
        var authSettings = AuthSettings.fromEnvironment();
        AuthHandler authHandler = new AuthHandler(authentication, authSettings, throttle);
        server.createContext("/api/auth/login", authHandler);
        server.createContext("/api/auth/me", authHandler);
        server.createContext("/api/auth/logout", authHandler);
        var mailSettings = MailSettings.fromEnvironment();
        Mailer mailer = mailSettings.transport() == MailSettings.Transport.SMTP
                ? new SmtpMailer(mailSettings, Clock.systemDefaultZone())
                : new OutboxMailer(mailSettings.outbox(), mailSettings.from(), Clock.systemDefaultZone());
        var passwordReset = new PasswordResetService(
                new UserRepository(),
                new PasswordResetRepository(),
                hasher,
                mailer,
                PasswordResetSettings.fromEnvironment(),
                Executors.newVirtualThreadPerTaskExecutor());
        server.createContext(
                "/api/auth/password-reset", new PasswordResetHandler(passwordReset, authSettings, throttle));

        var checkoutSettings = CheckoutSettings.fromEnvironment();
        var orders = new OrderRepository(checkoutSettings);
        var orderHandler = new OrderHandler(orders, new SessionGuard(authentication, authSettings), checkoutSettings);
        server.createContext("/api/checkout", orderHandler);
        var paymentHandler = new PaymentHandler(
                new PaymentRepository(orders, new SimulatedPaymentGateway()),
                new SessionGuard(authentication, authSettings));
        server.createContext("/api/orders", exchange -> {
            if (exchange.getRequestURI().getPath().matches("/api/orders/[^/]+/payments(?:/.*)?"))
                paymentHandler.handle(exchange);
            else orderHandler.handle(exchange);
        });
        server.createContext(
                "/api/admin/orders",
                new AdminOrderHandler(
                        new AdminOrderRepository(orders), new SessionGuard(authentication, authSettings)));
        server.createContext(
                "/api/admin/inventory",
                new InventoryHandler(new InventoryRepository(), new SessionGuard(authentication, authSettings)));
        server.createContext(
                "/api/admin/catalog",
                new CatalogAdminHandler(new CatalogAdminRepository(), new SessionGuard(authentication, authSettings)));
        server.createContext(
                "/api/admin/counter-sales",
                new CounterSaleHandler(new CounterSaleRepository(), new SessionGuard(authentication, authSettings)));
        var quotes = new QuoteRepository();
        var proposals = new ProposalRepository(ProposalSettings.fromEnvironment());
        var customerQuotes = new QuoteHandler(quotes, new SessionGuard(authentication, authSettings), false);
        var adminQuotes = new QuoteHandler(quotes, new SessionGuard(authentication, authSettings), true);
        var customerProposals = new ProposalHandler(proposals, new SessionGuard(authentication, authSettings), false);
        var adminProposals = new ProposalHandler(proposals, new SessionGuard(authentication, authSettings), true);
        var customOrders = new CustomOrderRepository(checkoutSettings);
        var customOrderPayments = new CustomOrderPaymentRepository(new SimulatedPaymentGateway());
        var customerCustomOrders = new CustomOrderHandler(
                customOrders, customOrderPayments, new SessionGuard(authentication, authSettings), false);
        var adminCustomOrders = new CustomOrderHandler(
                customOrders, customOrderPayments, new SessionGuard(authentication, authSettings), true);
        server.createContext("/api/quotes", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.matches("/api/quotes/[^/]+/proposals(?:/.*)?")) customerProposals.handle(exchange);
            else if (path.matches("/api/quotes/[^/]+/(?:approval|custom-order)(?:/.*)?"))
                customerCustomOrders.handle(exchange);
            else customerQuotes.handle(exchange);
        });
        server.createContext("/api/admin/quotes", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.matches("/api/admin/quotes/[^/]+/proposals(?:/.*)?")) adminProposals.handle(exchange);
            else if (path.matches("/api/admin/quotes/[^/]+/custom-order(?:/.*)?")) adminCustomOrders.handle(exchange);
            else adminQuotes.handle(exchange);
        });
        var supportRequests = new SupportRequestRepository();
        server.createContext(
                "/api/support-requests",
                new SupportRequestHandler(supportRequests, new SessionGuard(authentication, authSettings), false));
        server.createContext(
                "/api/admin/support-requests",
                new SupportRequestHandler(supportRequests, new SessionGuard(authentication, authSettings), true));
        server.createContext("/api/custom-orders", customerCustomOrders);
        server.createContext("/api/admin/custom-orders", adminCustomOrders);
        var httpExecutor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(httpExecutor);
        var expiration = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "maintenance");
            thread.setDaemon(true);
            return thread;
        });
        expiration.scheduleWithFixedDelay(
                () -> {
                    try {
                        orders.expirePending();
                    } catch (Exception exception) {
                        Logger.getLogger(Application.class.getName())
                                .warning("Falha ao expirar reservas. Tipo: "
                                        + exception.getClass().getSimpleName());
                    }
                    try {
                        proposals.expire();
                    } catch (Exception exception) {
                        Logger.getLogger(Application.class.getName())
                                .warning("Falha ao expirar propostas. Tipo: "
                                        + exception.getClass().getSimpleName());
                    }
                },
                0,
                30,
                TimeUnit.SECONDS);
        var retention = new RetentionRepository();
        expiration.scheduleWithFixedDelay(
                () -> {
                    try {
                        retention.purgeExpired(Duration.ofDays(30));
                    } catch (Exception exception) {
                        Logger.getLogger(Application.class.getName())
                                .warning("Falha ao apagar sessões e links vencidos. Tipo: "
                                        + exception.getClass().getSimpleName());
                    }
                },
                1,
                24 * 60,
                TimeUnit.MINUTES);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            expiration.shutdownNow();
            server.stop(1);
            httpExecutor.shutdown();
        }));
        server.start();

        System.out.println("Servidor iniciado em http://127.0.0.1:8080");
    }
}
