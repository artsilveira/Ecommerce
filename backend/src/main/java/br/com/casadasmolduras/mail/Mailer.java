package br.com.casadasmolduras.mail;

import java.io.IOException;

public interface Mailer {
    void send(EmailMessage message) throws IOException;
}
