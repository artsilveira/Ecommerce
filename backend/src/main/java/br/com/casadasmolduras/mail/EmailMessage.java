package br.com.casadasmolduras.mail;

public record EmailMessage(String to, String subject, String body) {
    public EmailMessage {
        if (to == null || to.isBlank() || to.chars().anyMatch(c -> c == '\r' || c == '\n'))
            throw new IllegalArgumentException("Destinatário inválido.");
        if (subject == null || subject.isBlank() || subject.chars().anyMatch(c -> c == '\r' || c == '\n'))
            throw new IllegalArgumentException("Assunto inválido.");
        if (body == null || body.isBlank()) throw new IllegalArgumentException("Mensagem vazia.");
    }
}
