package br.com.casadasmolduras.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class RequestHashTest {

    private record Sample(long id, String name) {}

    @Test
    void sha256MatchesTheStandardTestVector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", RequestHash.sha256("abc"));
    }

    @Test
    void objectHashIsTheHashOfItsJson() {
        var sample = new Sample(7, "Moldura");
        assertEquals("{\"id\":7,\"name\":\"Moldura\"}", RequestHash.json(sample));
        assertEquals(RequestHash.sha256("{\"id\":7,\"name\":\"Moldura\"}"), RequestHash.of(sample));
    }
}
