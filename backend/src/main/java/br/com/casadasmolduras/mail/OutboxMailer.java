package br.com.casadasmolduras.mail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.UUID;

public class OutboxMailer implements Mailer {
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private final Path directory;
    private final String from;
    private final Clock clock;

    public OutboxMailer(Path directory, String from, Clock clock) {
        this.directory = directory;
        this.from = from;
        this.clock = clock;
    }

    @Override
    public void send(EmailMessage message) throws IOException {
        Files.createDirectories(directory);
        ZonedDateTime now = ZonedDateTime.now(clock);
        String content = "From: " + from + "\r\n"
                + "To: " + message.to() + "\r\n"
                + "Subject: =?UTF-8?B?"
                + Base64.getEncoder().encodeToString(message.subject().getBytes(StandardCharsets.UTF_8)) + "?=\r\n"
                + "Date: " + DateTimeFormatter.RFC_1123_DATE_TIME.format(now) + "\r\n"
                + "MIME-Version: 1.0\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n"
                + "Content-Transfer-Encoding: 8bit\r\n\r\n"
                + message.body().replace("\r\n", "\n").replace("\n", "\r\n") + "\r\n";
        Path file = directory.resolve(FILE_TIME.format(now) + "-" + UUID.randomUUID() + ".eml");
        Files.writeString(file, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }
}
