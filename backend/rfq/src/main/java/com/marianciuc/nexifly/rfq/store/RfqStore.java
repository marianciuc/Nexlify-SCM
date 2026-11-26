package com.marianciuc.nexifly.rfq.store;

import com.marianciuc.nexifly.rfq.domain.Award;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Counter;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence of the rfq aggregates: JSONB document + the columns used for lookups. Mutations load the tender
 * with {@code FOR UPDATE} (note 23 §10, A06) so concurrent awards / counters on one tender are serialised.
 */
@Repository
public class RfqStore {

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper mapper;

    public RfqStore(NamedParameterJdbcTemplate jdbc, JsonMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    // ------------------------------------------------------------------ rfqs

    public Optional<Rfq> findRfq(UUID id) {
        return one("SELECT doc FROM rfqs WHERE id = :id", p().addValue("id", id), Rfq.class);
    }

    public Optional<Rfq> findRfqForUpdate(UUID id) {
        return one("SELECT doc FROM rfqs WHERE id = :id FOR UPDATE", p().addValue("id", id), Rfq.class);
    }

    public Optional<Rfq> findRfqByNumber(String number) {
        return one("SELECT doc FROM rfqs WHERE number = :n", p().addValue("n", number), Rfq.class);
    }

    public List<Rfq> rfqsOfBuyer(UUID buyerCompanyId) {
        return list("SELECT doc FROM rfqs WHERE buyer_company_id = :b ORDER BY created_at DESC",
                p().addValue("b", buyerCompanyId), Rfq.class);
    }

    /** Every non-draft tender (the seller board filters visibility in the service). */
    public List<Rfq> publicRfqs() {
        return list("SELECT doc FROM rfqs WHERE status <> 'DRAFT' ORDER BY deadline", p(), Rfq.class);
    }

    public List<Rfq> rfqsByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return list("SELECT doc FROM rfqs WHERE id IN (:ids)", p().addValue("ids", ids), Rfq.class);
    }

    public List<UUID> publishedPastDeadline(Instant now) {
        return jdbc.queryForList("SELECT id FROM rfqs WHERE status = 'PUBLISHED' AND deadline <= :now",
                p().addValue("now", ts(now)), UUID.class);
    }

    public void insertRfq(Rfq rfq) {
        jdbc.update("""
                INSERT INTO rfqs (id, number, buyer_company_id, status, scope, category, deadline, created_at, updated_at, doc)
                VALUES (:id, :number, :buyer, :status, :scope, :category, :deadline, :created, :updated, CAST(:doc AS jsonb))
                """, rfqParams(rfq));
    }

    public void updateRfq(Rfq rfq) {
        jdbc.update("""
                UPDATE rfqs SET status = :status, scope = :scope, category = :category, deadline = :deadline,
                       updated_at = :updated, doc = CAST(:doc AS jsonb)
                 WHERE id = :id
                """, rfqParams(rfq));
    }

    /** Next human number {@code ZO/yyyy/MM/NNNN} for the month prefix. */
    public String nextNumber(String prefix) {
        Integer last = jdbc.queryForObject("""
                INSERT INTO rfq_numbers (prefix, last) VALUES (:p, 1)
                ON CONFLICT (prefix) DO UPDATE SET last = rfq_numbers.last + 1
                RETURNING last
                """, p().addValue("p", prefix), Integer.class);
        return prefix + String.format("%04d", last);
    }

    private MapSqlParameterSource rfqParams(Rfq rfq) {
        return p().addValue("id", rfq.getId()).addValue("number", rfq.getNumber())
                .addValue("buyer", rfq.getBuyerCompanyId()).addValue("status", rfq.getStatus())
                .addValue("scope", rfq.getScope()).addValue("category", rfq.getCategory())
                .addValue("deadline", ts(rfq.getDeadline())).addValue("created", ts(rfq.getCreatedAt()))
                .addValue("updated", ts(rfq.getUpdatedAt())).addValue("doc", json(rfq));
    }

    // ------------------------------------------------------------------ bids

    public Optional<Bid> findBid(UUID id) {
        return one("SELECT doc FROM bids WHERE id = :id", p().addValue("id", id), Bid.class);
    }

    public Optional<Bid> findBid(UUID rfqId, UUID sellerCompanyId) {
        return one("SELECT doc FROM bids WHERE rfq_id = :r AND seller_company_id = :s",
                p().addValue("r", rfqId).addValue("s", sellerCompanyId), Bid.class);
    }

    public List<Bid> bidsOfRfq(UUID rfqId) {
        return list("SELECT doc FROM bids WHERE rfq_id = :r ORDER BY submitted_at NULLS LAST",
                p().addValue("r", rfqId), Bid.class);
    }

    public List<Bid> bidsOfRfqs(Collection<UUID> rfqIds) {
        if (rfqIds.isEmpty()) {
            return List.of();
        }
        return list("SELECT doc FROM bids WHERE rfq_id IN (:ids)", p().addValue("ids", rfqIds), Bid.class);
    }

    public List<Bid> bidsOfSeller(UUID sellerCompanyId) {
        return list("SELECT doc FROM bids WHERE seller_company_id = :s ORDER BY COALESCE(submitted_at, updated_at) DESC",
                p().addValue("s", sellerCompanyId), Bid.class);
    }

    public void saveBid(Bid bid) {
        jdbc.update("""
                INSERT INTO bids (id, rfq_id, seller_company_id, status, revision, submitted_at, updated_at, doc)
                VALUES (:id, :rfq, :seller, :status, :revision, :submitted, :updated, CAST(:doc AS jsonb))
                ON CONFLICT (id) DO UPDATE SET status = EXCLUDED.status, revision = EXCLUDED.revision,
                       submitted_at = EXCLUDED.submitted_at, updated_at = EXCLUDED.updated_at, doc = EXCLUDED.doc
                """, p().addValue("id", bid.getId()).addValue("rfq", bid.getRfqId())
                .addValue("seller", bid.getSellerCompanyId()).addValue("status", bid.getStatus())
                .addValue("revision", bid.getRevision()).addValue("submitted", ts(bid.getSubmittedAt()))
                .addValue("updated", ts(bid.getUpdatedAt())).addValue("doc", json(bid)));
    }

    public void saveBidRevision(Bid bid) {
        jdbc.update("""
                INSERT INTO bid_revisions (bid_id, revision, created_at, doc)
                VALUES (:id, :revision, :at, CAST(:doc AS jsonb)) ON CONFLICT DO NOTHING
                """, p().addValue("id", bid.getId()).addValue("revision", bid.getRevision())
                .addValue("at", ts(bid.getUpdatedAt())).addValue("doc", json(bid)));
    }

    // ------------------------------------------------------------------ counters

    public Optional<Counter> findCounter(UUID id) {
        return one("SELECT doc FROM counters WHERE id = :id", p().addValue("id", id), Counter.class);
    }

    public Optional<Counter> findCounterForUpdate(UUID id) {
        return one("SELECT doc FROM counters WHERE id = :id FOR UPDATE", p().addValue("id", id), Counter.class);
    }

    public List<Counter> countersOfSeller(UUID sellerCompanyId) {
        return list("SELECT doc FROM counters WHERE seller_company_id = :s ORDER BY created_at DESC",
                p().addValue("s", sellerCompanyId), Counter.class);
    }

    public List<UUID> openCountersPastDue(Instant now) {
        return jdbc.queryForList("SELECT id FROM counters WHERE status = 'OPEN' AND due_at <= :now",
                p().addValue("now", ts(now)), UUID.class);
    }

    public void saveCounter(Counter c) {
        jdbc.update("""
                INSERT INTO counters (id, rfq_id, bid_id, seller_company_id, status, due_at, created_at, doc)
                VALUES (:id, :rfq, :bid, :seller, :status, :due, :created, CAST(:doc AS jsonb))
                ON CONFLICT (id) DO UPDATE SET status = EXCLUDED.status, due_at = EXCLUDED.due_at, doc = EXCLUDED.doc
                """, p().addValue("id", c.getId()).addValue("rfq", c.getRfqId()).addValue("bid", c.getBidId())
                .addValue("seller", c.getSellerCompanyId()).addValue("status", c.getStatus())
                .addValue("due", ts(c.getDueAt())).addValue("created", ts(c.getCreatedAt()))
                .addValue("doc", json(c)));
    }

    // ------------------------------------------------------------------ awards

    public List<Award> awardsOfRfq(UUID rfqId) {
        return list("SELECT doc FROM awards WHERE rfq_id = :r ORDER BY created_at",
                p().addValue("r", rfqId), Award.class);
    }

    public List<Award> awardsOfSeller(UUID sellerCompanyId) {
        return list("SELECT doc FROM awards WHERE seller_company_id = :s", p().addValue("s", sellerCompanyId),
                Award.class);
    }

    public Optional<Award> findAwardForUpdate(UUID id) {
        return one("SELECT doc FROM awards WHERE id = :id FOR UPDATE", p().addValue("id", id), Award.class);
    }

    public Optional<Award> findAwardByOrderForUpdate(UUID orderId) {
        return one("SELECT doc FROM awards WHERE order_id = :o FOR UPDATE", p().addValue("o", orderId), Award.class);
    }

    public void saveAward(Award a) {
        jdbc.update("""
                INSERT INTO awards (id, rfq_id, bid_id, seller_company_id, status, order_id, created_at, doc)
                VALUES (:id, :rfq, :bid, :seller, :status, :order, :created, CAST(:doc AS jsonb))
                ON CONFLICT (id) DO UPDATE SET status = EXCLUDED.status, order_id = EXCLUDED.order_id, doc = EXCLUDED.doc
                """, p().addValue("id", a.getId()).addValue("rfq", a.getRfqId()).addValue("bid", a.getBidId())
                .addValue("seller", a.getSellerCompanyId()).addValue("status", a.getStatus())
                .addValue("order", a.getOrderId()).addValue("created", ts(a.getCreatedAt()))
                .addValue("doc", json(a)));
    }

    // ------------------------------------------------------------------ helpers

    private <T> Optional<T> one(String sql, MapSqlParameterSource params, Class<T> type) {
        List<T> rows = list(sql, params, type);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    private <T> List<T> list(String sql, MapSqlParameterSource params, Class<T> type) {
        return jdbc.query(sql, params, (rs, i) -> mapper.readValue(rs.getString(1), type));
    }

    private String json(Object value) {
        return mapper.writeValueAsString(value);
    }

    static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    static MapSqlParameterSource p() {
        return new MapSqlParameterSource();
    }
}
