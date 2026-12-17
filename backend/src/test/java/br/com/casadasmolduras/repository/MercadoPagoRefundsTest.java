package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class MercadoPagoRefundsTest {
    @Test
    void retriesWaitLongerEachTimeUpToSixHours() {
        assertEquals(60, MercadoPagoRefunds.delay(0));
        assertEquals(120, MercadoPagoRefunds.delay(1));
        assertEquals(240, MercadoPagoRefunds.delay(2));
        assertEquals(6 * 60 * 60, MercadoPagoRefunds.delay(9));
        assertEquals(6 * 60 * 60, MercadoPagoRefunds.delay(500));
    }
}
