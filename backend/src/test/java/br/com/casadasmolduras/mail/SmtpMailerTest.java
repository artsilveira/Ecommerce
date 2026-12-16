package br.com.casadasmolduras.mail;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.MailSettings;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class SmtpMailerTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC);
    private static final String PASSWORD = "senha-de-app-secreta";
    private static final EmailMessage MESSAGE = new EmailMessage(
            "ana@exemplo.test", "Redefinição de senha — Casa das Molduras", "Olá, Ana.\nAcesse o link.");

    private static MailSettings settings(String host, int port, MailSettings.Security security) {
        return new MailSettings(
                MailSettings.Transport.SMTP,
                null,
                "Casa das Molduras <loja@exemplo.test>",
                host,
                port,
                security,
                "loja@exemplo.test",
                PASSWORD);
    }

    @Test
    void startTlsIsRequiredWithCertificateCheckAndTimeouts() {
        Properties properties = SmtpMailer.properties(
                settings("smtp.gmail.com", 587, MailSettings.Security.STARTTLS), Duration.ofSeconds(15));
        assertEquals("smtp", properties.get("mail.transport.protocol"));
        assertEquals("true", properties.get("mail.smtp.starttls.enable"));
        assertEquals("true", properties.get("mail.smtp.starttls.required"));
        assertEquals("true", properties.get("mail.smtp.ssl.checkserveridentity"));
        assertEquals("15000", properties.get("mail.smtp.connectiontimeout"));
        assertEquals("15000", properties.get("mail.smtp.timeout"));
        assertEquals("15000", properties.get("mail.smtp.writetimeout"));
        assertFalse(properties.stringPropertyNames().stream().anyMatch(name -> name.endsWith(".ssl.trust")));
    }

    @Test
    void port465UsesImplicitTls() {
        Properties properties = SmtpMailer.properties(
                settings("smtp.gmail.com", 465, MailSettings.Security.SSL), Duration.ofSeconds(15));
        assertEquals("smtps", properties.get("mail.transport.protocol"));
        assertEquals("true", properties.get("mail.smtps.ssl.enable"));
        assertEquals("true", properties.get("mail.smtps.ssl.checkserveridentity"));
        assertEquals("465", properties.get("mail.smtps.port"));
    }

    @Test
    void messageKeepsAccentsInSubjectAndBody() throws Exception {
        var mailer = new SmtpMailer(settings("smtp.gmail.com", 587, MailSettings.Security.STARTTLS), CLOCK);
        var output = new ByteArrayOutputStream();
        mailer.message(MESSAGE).writeTo(output);
        var parsed =
                new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(output.toByteArray()));
        assertEquals(MESSAGE.subject(), parsed.getSubject());
        assertEquals("loja@exemplo.test", parsed.getFrom()[0].toString().replaceAll(".*<|>", ""));
        assertEquals("ana@exemplo.test", parsed.getAllRecipients()[0].toString());
        assertTrue(parsed.getContentType().contains("UTF-8"));
        assertEquals(MESSAGE.body(), parsed.getContent().toString().replace("\r\n", "\n"));
        assertEquals(Instant.parse("2026-12-16T12:00:00Z"), parsed.getSentDate().toInstant());
    }

    @Test
    void serverWithoutStartTlsNeverReceivesCredentials() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread thread = Thread.ofVirtual().start(() -> plainServer(server, received));
            var mailer = new SmtpMailer(
                    settings("127.0.0.1", server.getLocalPort(), MailSettings.Security.STARTTLS),
                    CLOCK,
                    Duration.ofSeconds(5));
            var exception = assertThrows(IOException.class, () -> mailer.send(MESSAGE));
            assertFalse(exception.getMessage().contains(PASSWORD));
            thread.join(5000);
        }
        assertTrue(received.stream().anyMatch(line -> line.startsWith("EHLO")), received.toString());
        assertTrue(
                received.stream()
                        .noneMatch(
                                line -> line.startsWith("AUTH") || line.startsWith("MAIL") || line.contains(PASSWORD)),
                received.toString());
    }

    @Test
    void silentServerFailsAfterTimeout() throws Exception {
        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            var mailer = new SmtpMailer(
                    settings("127.0.0.1", server.getLocalPort(), MailSettings.Security.STARTTLS),
                    CLOCK,
                    Duration.ofMillis(300));
            long start = System.nanoTime();
            assertThrows(IOException.class, () -> mailer.send(MESSAGE));
            assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(5)) < 0);
        }
    }

    private static void plainServer(ServerSocket server, List<String> received) {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(5000);
            OutputStream output = socket.getOutputStream();
            var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            write(output, "220 teste ESMTP");
            String line;
            while ((line = input.readLine()) != null) {
                received.add(line);
                if (line.startsWith("EHLO")) write(output, "250-teste\r\n250 AUTH PLAIN LOGIN");
                else if (line.startsWith("QUIT")) {
                    write(output, "221 tchau");
                    return;
                } else write(output, "502 comando desconhecido");
            }
        } catch (IOException ignored) {
        }
    }

    private static void write(OutputStream output, String reply) throws IOException {
        output.write((reply + "\r\n").getBytes(StandardCharsets.UTF_8));
        output.flush();
    }
}
