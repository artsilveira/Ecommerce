package br.com.casadasmolduras.mail;

import br.com.casadasmolduras.config.MailSettings;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Date;
import java.util.Properties;

public class SmtpMailer implements Mailer {
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private final MailSettings settings;
    private final Session session;
    private final Clock clock;

    public SmtpMailer(MailSettings settings, Clock clock) {
        this(settings, clock, TIMEOUT);
    }

    SmtpMailer(MailSettings settings, Clock clock, Duration timeout) {
        if (settings.transport() != MailSettings.Transport.SMTP)
            throw new IllegalArgumentException("Configuração SMTP obrigatória.");
        this.settings = settings;
        this.clock = clock;
        this.session = Session.getInstance(properties(settings, timeout));
    }

    static Properties properties(MailSettings settings, Duration timeout) {
        String millis = String.valueOf(timeout.toMillis());
        String protocol = settings.smtpSecurity() == MailSettings.Security.SSL ? "smtps" : "smtp";
        var properties = new Properties();
        properties.put("mail.transport.protocol", protocol);
        properties.put("mail." + protocol + ".host", settings.smtpHost());
        properties.put("mail." + protocol + ".port", String.valueOf(settings.smtpPort()));
        properties.put("mail." + protocol + ".auth", "true");
        properties.put("mail." + protocol + ".connectiontimeout", millis);
        properties.put("mail." + protocol + ".timeout", millis);
        properties.put("mail." + protocol + ".writetimeout", millis);
        properties.put("mail." + protocol + ".ssl.checkserveridentity", "true");
        properties.put("mail." + protocol + ".ssl.protocols", "TLSv1.3 TLSv1.2");
        if (protocol.equals("smtp")) {
            properties.put("mail.smtp.starttls.enable", "true");
            properties.put("mail.smtp.starttls.required", "true");
        } else {
            properties.put("mail.smtps.ssl.enable", "true");
        }
        return properties;
    }

    @Override
    public void send(EmailMessage message) throws IOException {
        try {
            MimeMessage mime = message(message);
            try (Transport transport = session.getTransport()) {
                transport.connect(
                        settings.smtpHost(), settings.smtpPort(), settings.smtpUsername(), settings.smtpPassword());
                transport.sendMessage(mime, mime.getAllRecipients());
            }
        } catch (MessagingException exception) {
            throw new IOException("Falha no envio SMTP: " + exception.getClass().getSimpleName());
        }
    }

    MimeMessage message(EmailMessage message) throws MessagingException {
        var mime = new MimeMessage(session);
        mime.setFrom(settings.sender());
        mime.setRecipients(Message.RecipientType.TO, new InternetAddress[] {new InternetAddress(message.to(), true)});
        mime.setSubject(message.subject(), "UTF-8");
        mime.setText(message.body(), "UTF-8");
        mime.setSentDate(Date.from(clock.instant()));
        mime.saveChanges();
        return mime;
    }
}
