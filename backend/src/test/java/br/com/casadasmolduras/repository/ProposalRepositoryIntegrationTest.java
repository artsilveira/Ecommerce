package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.config.*;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.*;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class ProposalRepositoryIntegrationTest {
    static final TestDatabase db = new TestDatabase("proposals_test");
    static final ProposalRepository proposals = repository(new ProposalSettings(7, new BigDecimal("50.00")));
    static final QuoteRepository quotes = new QuoteRepository() {
        @Override
        protected Connection open() throws SQLException {
            return db.app();
        }
    };
    static long customer, actor;

    static ProposalRepository repository(ProposalSettings settings) {
        return new ProposalRepository(settings) {
            @Override
            protected Connection open() throws SQLException {
                return db.app();
            }
        };
    }

    static Connection owner() throws SQLException {
        return db.owner();
    }

    @BeforeAll
    static void isolatedOnly() throws Exception {
        db.requireIsolated();
        customer = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Proposal customer','proposal1@exemplo.test','hash') RETURNING id");
        actor = number(
                "INSERT INTO users(name,email,password_hash) VALUES ('Proposal operator','proposal2@exemplo.test','hash') RETURNING id");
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

    static void sql(String sql) throws SQLException {
        try (var c = owner();
                var s = c.createStatement()) {
            s.execute(sql);
        }
    }

    static long quote() throws SQLException {
        sql("UPDATE quotes SET created_at=created_at-interval '2 days'");
        return quotes.create(
                        customer,
                        UUID.randomUUID(),
                        new QuoteRequest(
                                "FRAME",
                                new BigDecimal("30"),
                                new BigDecimal("40"),
                                "INTERNAL",
                                "Preto",
                                false,
                                "Arte física."))
                .quote()
                .id();
    }

    static ProposalRequest request(int expected) {
        return new ProposalRequest(
                expected,
                "Moldura preta 30 x 40 cm com vidro e fundo.",
                List.of(
                        new ProposalRequest.Component("Moldura", new BigDecimal("35.00")),
                        new ProposalRequest.Component("Vidro", new BigDecimal("9.60")),
                        new ProposalRequest.Component("Fundo", new BigDecimal("3.60")),
                        new ProposalRequest.Component("Montagem", new BigDecimal("25.00"))),
                5);
    }

    interface Action {
        void run() throws Exception;
    }

    static void business(String code, Action action) {
        var error = assertThrows(ApiException.class, action::run);
        assertEquals(code, error.code());
    }

    @Test
    void publicationStoresImmutableTermsAndReplayDoesNotRenewValidity() throws Exception {
        long id = quote();
        var first = proposals.publish(actor, id, request(0));
        var proposal = first.proposal();
        assertFalse(first.replayed());
        assertEquals(1, proposal.revisionNumber());
        assertEquals(actor, proposal.createdBy());
        assertEquals(new BigDecimal("73.20"), proposal.productionPrice());
        assertEquals(4, proposal.components().size());
        assertEquals(new BigDecimal("50.00"), proposal.depositPercentage());
        assertEquals(
                Duration.ofDays(7),
                Duration.between(Instant.parse(proposal.createdAt()), Instant.parse(proposal.validUntil())));
        assertEquals("RESPONDED", quotes.findForCustomer(customer, id).status());
        var changedSettings = repository(new ProposalSettings(2, new BigDecimal("25.00")));
        var replay = changedSettings.publish(actor, id, request(0));
        assertTrue(replay.replayed());
        assertEquals(proposal.id(), replay.proposal().id());
        assertEquals(proposal.validUntil(), replay.proposal().validUntil());
        assertEquals(new BigDecimal("50.00"), replay.proposal().depositPercentage());
        proposals.publish(actor, id, request(1));
        assertEquals(1, proposals.publish(actor, id, request(0)).proposal().revisionNumber());
        business("PROPOSAL_REVISION_CHANGED", () -> proposals.publish(customer, id, request(0)));
        var changed =
                new ProposalRequest(0, "Especificação diferente", request(0).components(), 5);
        business("PROPOSAL_REVISION_CHANGED", () -> proposals.publish(actor, id, changed));
        assertEquals(2, number("SELECT count(*) FROM quote_revisions WHERE quote_id=?", id));
        business("QUOTE_NOT_FOUND", () -> proposals.listForCustomer(actor, id, 1));
        assertEquals(2, proposals.listForCustomer(customer, id, 1).latestRevision());
    }

    @Test
    void concurrentSameVersionPublishesOnlyOnce() throws Exception {
        long id = quote();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ProposalRepository.Publication>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++)
                futures.add(pool.submit(() -> {
                    start.await();
                    return proposals.publish(actor, id, request(0));
                }));
            start.countDown();
            int created = 0;
            Set<Long> ids = new HashSet<>();
            for (var future : futures) {
                var result = future.get();
                if (!result.replayed()) created++;
                ids.add(result.proposal().id());
            }
            assertEquals(1, created);
            assertEquals(1, ids.size());
        }
        assertEquals(1, number("SELECT count(*) FROM quote_revisions WHERE quote_id=?", id));
        long race = quote();
        var startRace = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(() -> {
                startRace.await();
                try {
                    proposals.publish(actor, race, request(0));
                    return "CREATED";
                } catch (ApiException e) {
                    return e.code();
                }
            });
            var two = pool.submit(() -> {
                startRace.await();
                try {
                    proposals.publish(customer, race, request(0));
                    return "CREATED";
                } catch (ApiException e) {
                    return e.code();
                }
            });
            startRace.countDown();
            var results = List.of(one.get(), two.get());
            assertEquals(1, Collections.frequency(results, "CREATED"));
            assertEquals(1, Collections.frequency(results, "PROPOSAL_REVISION_CHANGED"));
        }
    }

    @Test
    void responseAndRevisionRollBackTogether() throws Exception {
        long id = quote();
        sql(
                "CREATE FUNCTION reject_proposal_response() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.id="
                        + id
                        + " AND NEW.status='RESPONDED' THEN RAISE EXCEPTION 'INJECTED_PROPOSAL_FAILURE'; END IF; RETURN NEW; END $$; CREATE TRIGGER reject_proposal_response BEFORE UPDATE ON public.quotes FOR EACH ROW EXECUTE FUNCTION reject_proposal_response()");
        try {
            var error = assertThrows(SQLException.class, () -> proposals.publish(actor, id, request(0)));
            assertEquals("P0001", error.getSQLState());
            assertEquals(0, number("SELECT count(*) FROM quote_revisions WHERE quote_id=?", id));
            assertEquals("RECEIVED", quotes.findForCustomer(customer, id).status());
        } finally {
            sql("DROP TRIGGER reject_proposal_response ON public.quotes; DROP FUNCTION reject_proposal_response()");
        }
        assertEquals(1, proposals.publish(actor, id, request(0)).proposal().revisionNumber());
    }

    @Test
    void expiryAndRenewalPreserveHistoryAndRejectClosedQuotes() throws Exception {
        long id = quote();
        proposals.publish(actor, id, request(0));
        sql(
                "UPDATE quote_revisions SET created_at=statement_timestamp()-interval '8 days',valid_until=statement_timestamp()-interval '1 day' WHERE quote_id="
                        + id);
        assertTrue(proposals.expire() >= 1);
        assertEquals("EXPIRED", quotes.findForCustomer(customer, id).status());
        assertTrue(proposals.listForCustomer(customer, id, 1).items().getFirst().expired());
        proposals.publish(actor, id, request(1));
        proposals.expire();
        assertEquals(
                "RESPONDED",
                quotes.findForCustomer(customer, id).status(),
                "Expired old version cannot expire the renewal");
        var current = proposals.listForCustomer(customer, id, 1);
        assertFalse(current.items().getFirst().expired());
        assertTrue(current.items().getLast().expired());
        for (String status : List.of("APPROVED", "CANCELLED")) {
            long closed = quote();
            sql("UPDATE quotes SET status='" + status + "',cancellation_reason="
                    + (status.equals("CANCELLED") ? "'Solicitação cancelada'" : "NULL") + " WHERE id=" + closed);
            business("QUOTE_CLOSED", () -> proposals.publish(actor, closed, request(0)));
            assertEquals(0, number("SELECT count(*) FROM quote_revisions WHERE quote_id=?", closed));
        }
    }

    @Test
    void lockedRenewalIsSkippedByExpiryWorker() throws Exception {
        long id = quote();
        proposals.publish(actor, id, request(0));
        sql(
                "UPDATE quote_revisions SET created_at=statement_timestamp()-interval '8 days',valid_until=statement_timestamp()-interval '1 day' WHERE quote_id="
                        + id);
        try (var lock = owner()) {
            lock.setAutoCommit(false);
            try (var s = lock.prepareStatement("SELECT id FROM quotes WHERE id=? FOR UPDATE")) {
                s.setLong(1, id);
                s.executeQuery().close();
            }
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var result = pool.submit(proposals::expire);
                result.get(5, TimeUnit.SECONDS);
            }
            lock.commit();
        }
        assertEquals("RESPONDED", quotes.findForCustomer(customer, id).status());
        proposals.publish(actor, id, request(1));
        proposals.expire();
        assertEquals("RESPONDED", quotes.findForCustomer(customer, id).status());
    }

    @Test
    void versionPaginationLegacyCostsAndRuntimePermissionsRemainCorrect() throws Exception {
        long id = quote();
        for (int i = 0; i < 11; i++) proposals.publish(actor, id, request(i));
        var first = proposals.listForAdmin(id, 1);
        var second = proposals.listForCustomer(customer, id, 2);
        assertEquals(11, first.latestRevision());
        assertEquals(10, first.items().size());
        assertTrue(first.hasNext());
        assertEquals(11, first.items().getFirst().revisionNumber());
        assertEquals(1, second.items().size());
        assertFalse(second.hasNext());
        long legacy = quote();
        number(
                "INSERT INTO quote_revisions(quote_id,created_by,revision_number,specifications,cost_breakdown,production_price,production_days) VALUES (?,?,1,'Espelho dourado','Moldura 108; espelho 63; fundo 10.50; montagem 25',206.50,10) RETURNING id",
                legacy,
                actor);
        var old = proposals.listForCustomer(customer, legacy, 1).items().getFirst();
        assertTrue(old.components().isEmpty());
        assertNotNull(old.legacyCostBreakdown());
        assertEquals(
                0,
                number(
                        "SELECT CASE WHEN has_table_privilege('ecommerce_app','public.quote_revisions','UPDATE') THEN 1 ELSE 0 END"));
    }
}
