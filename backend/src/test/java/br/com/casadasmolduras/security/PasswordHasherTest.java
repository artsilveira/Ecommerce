package br.com.casadasmolduras.security;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class PasswordHasherTest {
    @Test
    void hashesWithArgon2idAndIndependentSalt() {
        PasswordHasher hasher = new PasswordHasher();
        String password = "Uma frase longa de teste!";
        String first = hasher.hash(password);
        String second = hasher.hash(password);
        assertNotEquals(first, second);
        assertNotEquals(password, first);
        assertTrue(first.startsWith("$argon2id$v=19$m=19456,t=2,p=1$"));
        assertTrue(hasher.verify(password, first));
        assertFalse(hasher.verify("Uma senha completamente diferente", first));
        assertFalse(hasher.verify(password + " ", first));
    }
}
