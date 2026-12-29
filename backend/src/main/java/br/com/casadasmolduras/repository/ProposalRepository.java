package br.com.casadasmolduras.repository;

import br.com.casadasmolduras.config.*;
import br.com.casadasmolduras.exception.ApiException;
import br.com.casadasmolduras.model.*;
import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

public class ProposalRepository {
    public record Publication(QuoteProposal proposal, boolean replayed) {}

    private static final Gson JSON = new Gson();
    private static final String SELECT = """
        SELECT r.*, u.name AS actor_name, r.valid_until <= statement_timestamp() AS expired
        FROM public.quote_revisions r JOIN public.users u ON u.id=r.created_by
        """;
    private final ProposalSettings settings;

    public ProposalRepository(ProposalSettings settings) {
        this.settings = settings;
    }

    protected Connection open() throws SQLException {
        return DatabaseConnection.open();
    }

    public Publication publish(long actor, long quoteId, ProposalRequest request) throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                String status = lockQuote(connection, quoteId);
                String costs = JSON.toJson(request.components());
                int next = request.expectedRevision() + 1;
                QuoteProposal existing = findRevision(connection, quoteId, next);
                if (existing != null) {

                    if (existing.createdBy() != actor
                            || !existing.specifications().equals(request.specifications())
                            || !existing.components().equals(request.components())
                            || existing.productionPrice().compareTo(request.productionPrice()) != 0
                            || existing.productionDays() != request.productionDays()) throw changed();
                    connection.commit();
                    return new Publication(existing, true);
                }
                if (!Set.of("RECEIVED", "UNDER_REVIEW", "RESPONDED", "EXPIRED").contains(status))
                    throw new ApiException(409, "QUOTE_CLOSED", "Esta solicitação não aceita novas propostas.");
                if (latest(connection, quoteId) != request.expectedRevision()) throw changed();
                long id;
                try (var statement = connection.prepareStatement("""
                    INSERT INTO public.quote_revisions
                      (quote_id,created_by,revision_number,specifications,cost_breakdown,production_price,production_days,deposit_percentage,created_at,valid_until)
                    VALUES (?,?,?,?,?,?,?,?,statement_timestamp(),statement_timestamp()+(? * interval '1 day')) RETURNING id
                    """)) {
                    statement.setLong(1, quoteId);
                    statement.setLong(2, actor);
                    statement.setInt(3, next);
                    statement.setString(4, request.specifications());
                    statement.setString(5, costs);
                    statement.setBigDecimal(6, request.productionPrice());
                    statement.setInt(7, request.productionDays());
                    statement.setBigDecimal(8, settings.depositPercentage());
                    statement.setInt(9, settings.validityDays());
                    try (var result = statement.executeQuery()) {
                        result.next();
                        id = result.getLong(1);
                    }
                }
                try (var statement =
                        connection.prepareStatement("UPDATE public.quotes SET status='RESPONDED' WHERE id=?")) {
                    statement.setLong(1, quoteId);
                    if (statement.executeUpdate() != 1) throw new SQLException("Orçamento inconsistente.", "23514");
                }
                QuoteProposal proposal = findRevision(connection, quoteId, next);
                if (proposal == null || proposal.id() != id) throw new SQLException("Proposta inconsistente.", "23514");
                connection.commit();
                return new Publication(proposal, false);
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public ProposalPage listForCustomer(long userId, long quoteId, int page) throws SQLException {
        return list(userId, quoteId, page);
    }

    public ProposalPage listForAdmin(long quoteId, int page) throws SQLException {
        return list(null, quoteId, page);
    }

    protected ProposalPage list(Long userId, long quoteId, int page) throws SQLException {
        expire();
        try (Connection connection = open()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                String status;
                try (var statement = connection.prepareStatement(
                        "SELECT status FROM public.quotes WHERE id=?" + (userId == null ? "" : " AND user_id=?"))) {
                    statement.setLong(1, quoteId);
                    if (userId != null) statement.setLong(2, userId);
                    try (var result = statement.executeQuery()) {
                        if (!result.next()) throw notFound();
                        status = result.getString(1);
                    }
                }
                int latest = latest(connection, quoteId);
                List<QuoteProposal> items = new ArrayList<>();
                try (var statement = connection.prepareStatement(
                        SELECT + " WHERE r.quote_id=? ORDER BY r.revision_number DESC LIMIT 11 OFFSET ?")) {
                    statement.setLong(1, quoteId);
                    statement.setLong(2, (long) (page - 1) * 10);
                    try (var result = statement.executeQuery()) {
                        while (result.next()) {
                            QuoteProposal proposal = map(result);
                            items.add(userId == null ? proposal : proposal.forCustomer());
                        }
                    }
                }
                boolean more = items.size() > 10;
                if (more) items.removeLast();
                connection.commit();
                return new ProposalPage(
                        quoteId,
                        status,
                        latest,
                        items,
                        page,
                        10,
                        more,
                        settings.validityDays(),
                        settings.depositPercentage());
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    public int expire() throws SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                List<Long> candidates = new ArrayList<>();
                try (var statement = connection.prepareStatement("""
                    SELECT q.id FROM public.quotes q WHERE q.status='RESPONDED'
                    AND EXISTS (SELECT 1 FROM public.quote_revisions r WHERE r.quote_id=q.id AND r.valid_until<=statement_timestamp()
                        AND NOT EXISTS (SELECT 1 FROM public.quote_revisions newer WHERE newer.quote_id=q.id AND newer.revision_number>r.revision_number))
                    ORDER BY q.id LIMIT 100 FOR UPDATE OF q SKIP LOCKED
                    """);
                        var result = statement.executeQuery()) {
                    while (result.next()) candidates.add(result.getLong(1));
                }
                int updated = 0;
                for (long id : candidates) {
                    try (var statement = connection.prepareStatement("""
                        UPDATE public.quotes SET status='EXPIRED' WHERE id=? AND status='RESPONDED'
                        AND (SELECT valid_until<=statement_timestamp() FROM public.quote_revisions WHERE quote_id=? ORDER BY revision_number DESC LIMIT 1)
                        """)) {
                        statement.setLong(1, id);
                        statement.setLong(2, id);
                        updated += statement.executeUpdate();
                    }
                }
                connection.commit();
                return updated;
            } catch (SQLException | RuntimeException exception) {
                OrderRepository.rollback(connection, exception);
                throw exception;
            }
        }
    }

    private static String lockQuote(Connection connection, long id) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT status FROM public.quotes WHERE id=? FOR UPDATE")) {
            statement.setLong(1, id);
            try (var result = statement.executeQuery()) {
                if (!result.next()) throw notFound();
                return result.getString(1);
            }
        }
    }

    private static int latest(Connection connection, long id) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT COALESCE(MAX(revision_number),0) FROM public.quote_revisions WHERE quote_id=?")) {
            statement.setLong(1, id);
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getInt(1);
            }
        }
    }

    private static QuoteProposal findRevision(Connection connection, long quoteId, int number) throws SQLException {
        try (var statement = connection.prepareStatement(SELECT + " WHERE r.quote_id=? AND r.revision_number=?")) {
            statement.setLong(1, quoteId);
            statement.setInt(2, number);
            try (var result = statement.executeQuery()) {
                return result.next() ? map(result) : null;
            }
        }
    }

    private static QuoteProposal map(ResultSet result) throws SQLException {
        String costs = result.getString("cost_breakdown");
        List<ProposalRequest.Component> components = List.of();
        String legacy = costs;
        try {
            var type = new TypeToken<List<ProposalRequest.Component>>() {}.getType();
            List<ProposalRequest.Component> parsed = JSON.fromJson(costs, type);
            if (parsed != null
                    && !parsed.isEmpty()
                    && parsed.size() <= 20
                    && parsed.stream()
                                    .map(ProposalRequest.Component::amount)
                                    .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add)
                                    .compareTo(result.getBigDecimal("production_price"))
                            == 0) {
                components = List.copyOf(parsed);
                legacy = null;
            }
        } catch (RuntimeException ignored) {
        }
        return new QuoteProposal(
                result.getLong("id"),
                result.getInt("revision_number"),
                result.getLong("created_by"),
                result.getString("actor_name"),
                result.getString("specifications"),
                components,
                legacy,
                result.getBigDecimal("production_price"),
                result.getInt("production_days"),
                result.getBigDecimal("deposit_percentage"),
                result.getObject("created_at", OffsetDateTime.class).toInstant().toString(),
                result.getObject("valid_until", OffsetDateTime.class)
                        .toInstant()
                        .toString(),
                result.getBoolean("expired"));
    }

    private static ApiException changed() {
        return new ApiException(
                409,
                "PROPOSAL_REVISION_CHANGED",
                "Uma proposta já ocupa esta versão. Atualize o orçamento antes de elaborar outra resposta.");
    }

    private static ApiException notFound() {
        return new ApiException(404, "QUOTE_NOT_FOUND", "Solicitação de orçamento não encontrada.");
    }
}
