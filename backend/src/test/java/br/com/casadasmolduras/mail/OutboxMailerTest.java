package br.com.casadasmolduras.mail;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OutboxMailerTest {
    @TempDir
    Path directory;

    @Test
    void writesOneUtf8MessagePerEmail() throws Exception {
        var clock = Clock.fixed(Instant.parse("2026-12-16T15:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        var mailer = new OutboxMailer(
                directory.resolve("outbox"), "Casa das Molduras <nao-responda@casadasmolduras.example>", clock);
        mailer.send(new EmailMessage("cliente@exemplo.test", "Redefinição de senha", "Olá.\nLinha com acentuação."));
        mailer.send(new EmailMessage("outra@exemplo.test", "Assunto", "Corpo"));
        List<Path> files;
        try (var stream = Files.list(directory.resolve("outbox"))) {
            files = stream.sorted().toList();
        }
        assertEquals(2, files.size());
        assertTrue(files.stream()
                .allMatch(file -> file.getFileName().toString().matches("20261216-120000-[0-9a-f-]{36}\\.eml")));
        String content = files.stream()
                .map(file -> {
                    try {
                        return Files.readString(file, StandardCharsets.UTF_8);
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                })
                .filter(text -> text.contains("To: cliente@exemplo.test"))
                .findFirst()
                .orElseThrow();
        assertTrue(content.contains("From: Casa das Molduras <nao-responda@casadasmolduras.example>\r\n"));
        assertTrue(content.contains("Subject: =?UTF-8?B?"
                + Base64.getEncoder().encodeToString("Redefinição de senha".getBytes(StandardCharsets.UTF_8))
                + "?=\r\n"));
        assertTrue(content.contains("Content-Type: text/plain; charset=UTF-8\r\n"));
        assertTrue(content.endsWith("\r\n\r\nOlá.\r\nLinha com acentuação.\r\n"));
    }

    @Test
    void rejectsHeaderInjection() {
        assertThrows(IllegalArgumentException.class, () -> new EmailMessage("a@b.c\r\nBcc: x@y.z", "Assunto", "Corpo"));
        assertThrows(IllegalArgumentException.class, () -> new EmailMessage("a@b.c", "Assunto\nX-Teste: 1", "Corpo"));
    }
}
