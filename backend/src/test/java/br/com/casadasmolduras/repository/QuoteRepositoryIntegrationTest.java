package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.*;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class QuoteRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("quotes_test");
    static final QuoteRepository quotes = new QuoteRepository() {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };
    static long customer, other;

    static Connection owner() throws SQLException {
        return db.owner();
    }

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
        customer = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Quote customer','quote1@exemplo.test','hash') RETURNING id");
        other = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Other customer','quote2@exemplo.test','hash') RETURNING id");
    }

    @BeforeEach
    void forgetRecentQuotes() throws SQLException {
        age();
    }

    static void age() throws SQLException {
        try (var c = owner();
                var s = c.prepareStatement("UPDATE quotes SET created_at=created_at-interval '2 days'")) {
            s.execute();
        }
    }

    static QuoteRequest request() {
        return new QuoteRequest(
                "FRAME", new BigDecimal("30"), new BigDecimal("40.00"), "INTERNAL", " Preto ", true, " Arte física. ");
    }

    static long number(String sql, Object... args) throws SQLException {
        try (var c = owner();
                var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            try (var r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        }
    }

    interface Action {
        void run() throws Exception;
    }

    static void business(String code, Action action) {
        var error = assertThrows(ApiException.class, action::run);
        assertEquals(code, error.code());
    }

    @Test
    void concurrentCreationHasOnePersistentResult() throws Exception {
        UUID key = UUID.randomUUID();
        var request = request();
        var result = quotes.create(customer, key, request);
        assertFalse(result.replayed());
        long id = result.quote().id();
        assertEquals("RECEIVED", result.quote().status());
        assertEquals("Preto", result.quote().desiredFinish());
        assertEquals(new BigDecimal("30.00"), result.quote().widthCm());
        assertEquals(customer, result.quote().customer().id());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<QuoteRepository.Creation>> results = new ArrayList<>();
            for (int i = 0; i < 6; i++) results.add(pool.submit(() -> quotes.create(customer, key, request)));
            for (var replay : results) {
                assertTrue(replay.get().replayed());
                assertEquals(id, replay.get().quote().id());
            }
        }
        assertEquals(1, number("SELECT count(*) FROM quotes WHERE user_id=? AND idempotency_key=?", customer, key));
        assertEquals(id, quotes.findByKey(customer, key).id());
        var changed = new QuoteRequest(
                "FRAME", new BigDecimal("31"), new BigDecimal("40"), "INTERNAL", "Preto", true, "Arte física.");
        business("QUOTE_IDEMPOTENCY_CONFLICT", () -> quotes.create(customer, key, changed));
        business("QUOTE_NOT_FOUND", () -> quotes.findForCustomer(other, id));
        business("QUOTE_NOT_FOUND", () -> quotes.findByKey(other, key));
        assertEquals(id, quotes.findForAdmin(id).id(), "Administrative query can inspect any owner");
        var second = quotes.create(other, key, request);
        assertNotEquals(id, second.quote().id(), "Idempotency is scoped by user");
    }

    @Test
    void firstCreationRaceHasOneWinnerAndNoPartialInsert() throws Exception {
        UUID key = UUID.randomUUID();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<QuoteRepository.Creation>> results = new ArrayList<>();
            for (int i = 0; i < 6; i++)
                results.add(pool.submit(() -> {
                    start.await();
                    return quotes.create(customer, key, request());
                }));
            start.countDown();
            int created = 0;
            Set<Long> ids = new HashSet<>();
            for (var result : results) {
                var creation = result.get();
                if (!creation.replayed()) created++;
                ids.add(creation.quote().id());
            }
            assertEquals(1, created);
            assertEquals(1, ids.size());
        }
        UUID failedKey = UUID.randomUUID();
        assertThrows(SQLException.class, () -> quotes.create(Long.MAX_VALUE, failedKey, request()));
        assertEquals(0, number("SELECT count(*) FROM quotes WHERE idempotency_key=?", failedKey));
    }

    @Test
    void customerCannotRequestMoreThanFiveQuotesPerDay() throws Exception {
        for (int i = 0; i < QuoteRepository.MAX_QUOTES_PER_DAY; i++)
            quotes.create(customer, UUID.randomUUID(), request());
        UUID key = UUID.randomUUID();
        business("TOO_MANY_QUOTES", () -> quotes.create(customer, key, request()));
        assertEquals(0, number("SELECT count(*) FROM quotes WHERE idempotency_key=?", key));
    }

    @Test
    void paginationIsolationAndFiltersAreAppliedBeforeLimit() throws Exception {
        for (int i = 0; i < 22; i++) {
            quotes.create(other, UUID.randomUUID(), request());
            age();
        }
        var first = quotes.listForCustomer(other, new QuoteFilter(1, "RECEIVED"));
        var second = quotes.listForCustomer(other, new QuoteFilter(2, "RECEIVED"));
        assertEquals(20, first.items().size());
        assertTrue(first.hasNext());
        assertTrue(second.items().size() >= 2);
        assertTrue(first.items().getLast().id() > second.items().getFirst().id());
        assertTrue(first.items().stream()
                .allMatch(quote ->
                        quote.customer().id() == other && quote.status().equals("RECEIVED")));
        assertEquals(
                0,
                quotes.listForCustomer(other, new QuoteFilter(Integer.MAX_VALUE, null))
                        .items()
                        .size());
        assertEquals(
                0,
                quotes.listForCustomer(other, new QuoteFilter(1, "APPROVED"))
                        .items()
                        .size());
        assertTrue(quotes.listForAdmin(new QuoteFilter(1, null)).items().size() >= 20);
    }

    @Test
    void legacyRowsAndManualMeasurementsRemainReadable() throws Exception {
        long legacy = number("""
            INSERT INTO quotes(user_id,product_type,width_cm,height_cm,measurement_reference,desired_finish,requires_printing,notes)
            VALUES (?,'MIRROR',120,70,'EXTERNAL','Dourado',false,'') RETURNING id
            """, customer);
        var detail = quotes.findForCustomer(customer, legacy);
        assertEquals("", detail.notes());
        assertTrue(detail.requiresManualReview());
        assertNull(detail.cancellationReason());
        var request = new QuoteRequest(
                "MIRROR", new BigDecimal("120"), new BigDecimal("70"), "EXTERNAL", "Dourado", false, "Parede.");
        assertTrue(quotes.create(customer, UUID.randomUUID(), request).quote().requiresManualReview());
    }
}
