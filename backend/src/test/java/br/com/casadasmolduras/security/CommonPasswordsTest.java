package br.com.casadasmolduras.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CommonPasswordsTest {
    @Test
    void knownLeakedPasswordsAreWeakIgnoringCase() {
        assertTrue(CommonPasswords.weak("000000000000000"));
        assertTrue(CommonPasswords.weak("!QAZXSW2#EDCVFR4"));
        assertTrue(CommonPasswords.weak("  01234567890123456789  "));
    }

    @Test
    void repetitiveOrStoreNamePasswordsAreWeak() {
        assertTrue(CommonPasswords.weak("abababababababab"));
        assertTrue(CommonPasswords.weak("Casa das Molduras 2026"));
        assertTrue(CommonPasswords.weak("senha123senha123"));
        assertTrue(CommonPasswords.weak("1234567890abcdef"));
        assertTrue(CommonPasswords.weak("zyxwvutsrqponmlk"));
    }

    @Test
    void passwordBuiltOnTheEmailOrNameIsWeak() {
        assertTrue(CommonPasswords.weak("joaosilva12345!", "joaosilva@exemplo.test"));
        assertTrue(CommonPasswords.weak("Mariana Souza 2026", "m@exemplo.test", "Mariana Souza"));
        assertFalse(CommonPasswords.weak("joaosilva gosta de café com bolo", "joaosilva@exemplo.test"));
    }

    @Test
    void longUnusualPhrasesAreAccepted() {
        assertFalse(CommonPasswords.weak("Uma frase longa de teste!"));
        assertFalse(CommonPasswords.weak("girafa verde toca violão na chuva"));
    }
}
