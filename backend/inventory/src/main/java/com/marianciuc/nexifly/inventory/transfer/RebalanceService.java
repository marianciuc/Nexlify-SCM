package com.marianciuc.nexifly.inventory.transfer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.RebalanceProposalView;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.RebalanceSide;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.RebalanceThresholds;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.RejectInput;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.WarehouseTransfer;
import com.marianciuc.nexifly.inventory.product.ProductReads;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Rebalancing proposals and thresholds (SCR-315, DLG-311/312, DRW-301; vault 39 §4). */
@Service
public class RebalanceService {

    /** DLG-312: similar proposals are suppressed for 14 days after a rejection. */
    public static final Duration SUPPRESS = Duration.ofDays(14);
    /** Proposals are recomputed daily; an untouched proposal is stale after 24 h (39 §4.6). */
    public static final Duration VALIDITY = Duration.ofHours(24);
    static final int DEMAND_WINDOW_DAYS = 28;

    private final RebalanceProposalRepository proposals;
    private final RebalanceSettingsRepository settings;
    private final TransferService transfers;
    private final StockSupport support;
    private final OutboxWriter outbox;
    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final Clock clock;
    private final ProductReads productReads;

    public RebalanceService(RebalanceProposalRepository proposals, RebalanceSettingsRepository settings,
                            TransferService transfers, StockSupport support, OutboxWriter outbox, JdbcTemplate jdbc,
                            EntityManager em, Clock clock, ProductReads productReads) {
        this.productReads = productReads;
        this.proposals = proposals;
        this.settings = settings;
        this.transfers = transfers;
        this.support = support;
        this.outbox = outbox;
        this.jdbc = jdbc;
        this.em = em;
        this.clock = clock;
    }

    @Transactional
    public List<RebalanceProposalView> list() {
        UUID company = Caller.companyId();
        Instant now = clock.instant();
        Map<UUID, Warehouse> wh = support.warehousesOf(company);
        List<RebalanceProposalView> out = new ArrayList<>();
        for (RebalanceProposal p : proposals.findByOwnerCompanyIdAndStatusOrderByBenefitNetDesc(company,
                RebalanceProposal.Status.PROPOSED)) {
            if (!p.getValidUntil().isAfter(now)) {
                p.setStatus(RebalanceProposal.Status.EXPIRED);
                continue;
            }
            out.add(view(p, wh));
        }
        return out;
    }

    /** DLG-311: the proposal becomes a PROPOSED transfer; 409 PROPOSAL_STALE when it expired or stock changed. */
    @Transactional
    public WarehouseTransfer accept(String id) {
        UUID company = Caller.companyId();
        RebalanceProposal p = lockOwn(company, id);
        Instant now = clock.instant();
        if (p.getStatus() != RebalanceProposal.Status.PROPOSED || !p.getValidUntil().isAfter(now)) {
            throw new ConflictException("PROPOSAL_STALE", "Proposal is no longer valid");
        }
        Map<UUID, Warehouse> wh = support.warehousesOf(company);
        Warehouse from = wh.get(p.getFromWarehouseId());
        Warehouse to = wh.get(p.getToWarehouseId());
        if (from == null || to == null) {
            throw new ConflictException("PROPOSAL_STALE", "Warehouse no longer available");
        }
        StockTransfer t;
        try {
            t = transfers.open(company, from, to, p.getOfferId(), p.getQty(),
                    LocalDate.ofInstant(p.getValidUntil(), NexlifyTime.ZONE), p.getTransferPriceNet(), "REBALANCE",
                    p.getId());
        } catch (ValidationException e) {
            throw new ConflictException("PROPOSAL_STALE", "Stock levels changed since the proposal");
        }
        p.setStatus(RebalanceProposal.Status.ACCEPTED);
        p.setTransferId(t.getId());
        p.setDecidedAt(now);
        p.setDecidedBy(Caller.actor());
        return transfers.view(t, wh);
    }

    /** DLG-312. */
    @Transactional
    public void reject(String id, RejectInput in) {
        UUID company = Caller.companyId();
        RebalanceProposal p = lockOwn(company, id);
        if (p.getStatus() != RebalanceProposal.Status.PROPOSED) {
            throw new ConflictException("PROPOSAL_STALE", "Proposal is no longer open");
        }
        Instant now = clock.instant();
        p.setStatus(RebalanceProposal.Status.REJECTED);
        p.setRejectReason(in == null ? null : trim(in.reason(), 64));
        p.setRejectComment(in == null ? null : trim(in.comment(), 1000));
        p.setSuppressedUntil(now.plus(SUPPRESS));
        p.setDecidedAt(now);
        p.setDecidedBy(Caller.actor());
    }

    @Transactional(readOnly = true)
    public RebalanceThresholds thresholds() {
        UUID company = Caller.companyId();
        RebalanceSettings s = settings.findById(company).orElseGet(() -> RebalanceSettings.defaults(company));
        return new RebalanceThresholds(s.getMinCoverDays(), s.getMaxCoverDays(), s.getTargetCoverDays(),
                s.isAutoPropose());
    }

    /** DRW-301: min (recipient) &lt; target ≤ max (donor). */
    @Transactional
    public void saveThresholds(RebalanceThresholds in) {
        UUID company = Caller.companyId();
        if (in == null || in.minCoverDays() == null || in.maxCoverDays() == null || in.targetCoverDays() == null) {
            throw new ValidationException("REBALANCE_INVALID_THRESHOLDS", "minCoverDays, maxCoverDays and targetCoverDays are required");
        }
        int min = in.minCoverDays();
        int max = in.maxCoverDays();
        int target = in.targetCoverDays();
        if (min <= 0 || min >= target || target > max || max > 365) {
            throw new ValidationException("REBALANCE_INVALID_THRESHOLDS",
                    "Expected 0 < minCoverDays < targetCoverDays ≤ maxCoverDays ≤ 365");
        }
        RebalanceSettings s = settings.findById(company).orElse(null);
        boolean created = s == null;
        if (created) {
            s = RebalanceSettings.defaults(company);
        }
        s.setMinCoverDays(min);
        s.setMaxCoverDays(max);
        s.setTargetCoverDays(target);
        s.setAutoPropose(in.autoPropose() == null || in.autoPropose());
        s.setUpdatedAt(clock.instant());
        if (created) {
            em.persist(s);
        }
    }

    /**
     * Daily signal (16:30): for each offer held in ≥ 2 warehouses of the seller, pairs a recipient below the minimum
     * cover with the donor of highest cover and creates a proposal when the benefit exceeds the transfer price.
     *
     * @return number of new proposals
     */
    @Transactional
    public int generate(UUID company) {
        RebalanceSettings s = settings.findById(company).orElseGet(() -> RebalanceSettings.defaults(company));
        if (!s.isAutoPropose()) {
            return 0;
        }
        Instant now = clock.instant();
        Map<UUID, Warehouse> wh = support.warehousesOf(company);
        // [offerId, warehouseId] → available / on hand
        Map<List<UUID>, int[]> stock = new HashMap<>();
        jdbc.query("""
                SELECT offer_id, warehouse_id, SUM(on_hand - reserved - blocked) AS available, SUM(on_hand) AS on_hand
                FROM batches WHERE seller_company_id = ? AND status <> 'CONSUMED' AND on_hand > 0
                  AND (expires_at IS NULL OR expires_at >= CURRENT_DATE)
                GROUP BY offer_id, warehouse_id
                """, rs -> {
            stock.put(List.of(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)),
                    new int[]{rs.getInt(3), rs.getInt(4)});
        }, company);
        Map<List<UUID>, Double> demand = new HashMap<>();
        jdbc.query("""
                SELECT b.offer_id, b.warehouse_id, -SUM(m.quantity)
                FROM batch_movements m JOIN batches b ON b.id = m.batch_id
                WHERE b.seller_company_id = ? AND m.document_type = 'WZ' AND m.quantity < 0 AND m.at >= ?
                GROUP BY b.offer_id, b.warehouse_id
                """, rs -> {
            demand.put(List.of(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)),
                    rs.getDouble(3) / DEMAND_WINDOW_DAYS);
        }, company, java.sql.Timestamp.from(now.minus(Duration.ofDays(DEMAND_WINDOW_DAYS))));
        Map<List<UUID>, Integer> inTransit = new HashMap<>();
        jdbc.query("""
                SELECT offer_id, to_warehouse_id, SUM(quantity) FROM stock_transfers
                WHERE owner_company_id = ? AND status IN ('PROPOSED','PLANNED','SCHEDULED','IN_TRANSIT')
                GROUP BY offer_id, to_warehouse_id
                """, rs -> {
            inTransit.put(List.of(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), rs.getInt(3));
        }, company);

        Map<UUID, List<UUID>> warehousesByOffer = new HashMap<>();
        stock.keySet().forEach(k -> warehousesByOffer.computeIfAbsent(k.get(0), x -> new ArrayList<>()).add(k.get(1)));
        Map<UUID, Offer> offers = support.offers(warehousesByOffer.keySet());
        Map<UUID, String> names = productReads.names(warehousesByOffer.keySet());
        RebalanceMath.Thresholds t = new RebalanceMath.Thresholds(s.getMinCoverDays(), s.getMaxCoverDays(),
                s.getTargetCoverDays());
        int created = 0;
        for (Map.Entry<UUID, List<UUID>> e : warehousesByOffer.entrySet()) {
            Offer offer = offers.get(e.getKey());
            if (offer == null || e.getValue().size() < 2 || offer.getNetPrice() == null) {
                continue;
            }
            BigDecimal margin = offer.getNetPrice().subtract(offer.getUnitCost() == null ? BigDecimal.ZERO : offer.getUnitCost());
            if (margin.signum() <= 0) {
                continue;
            }
            RebalanceMath.Packing packing = new RebalanceMath.Packing(
                    Math.max(1, offer.getUnitsPerCarton()) * Math.max(1, offer.getCartonsPerPallet()),
                    Math.max(1, offer.getUnitsPerCarton()));
            for (UUID recipient : e.getValue()) {
                RebalanceMath.Side recv = side(stock, demand, e.getKey(), recipient);
                UUID donor = e.getValue().stream().filter(w -> !w.equals(recipient))
                        .max((a, b) -> Double.compare(side(stock, demand, e.getKey(), a).cover(),
                                side(stock, demand, e.getKey(), b).cover()))
                        .orElse(null);
                if (donor == null || proposals.blocked(company, e.getKey(), donor, recipient, now)) {
                    continue;
                }
                RebalanceMath.Side don = side(stock, demand, e.getKey(), donor);
                var result = RebalanceMath.evaluate(don, recv,
                        inTransit.getOrDefault(List.of(e.getKey(), recipient), 0), t, packing,
                        offer.getLeadTimeDays(), margin, TransferPricing::estimate);
                if (result.isEmpty()) {
                    continue;
                }
                var r = result.get();
                RebalanceProposal p = new RebalanceProposal();
                p.setId(UUID.randomUUID());
                p.setOwnerCompanyId(company);
                p.setOfferId(e.getKey());
                p.setProductName(names.getOrDefault(e.getKey(), offer.getSku()));
                p.setFromWarehouseId(donor);
                p.setToWarehouseId(recipient);
                p.setQty(r.quantity());
                p.setCoverFrom(BigDecimal.valueOf(r.coverFrom()));
                p.setCoverTo(BigDecimal.valueOf(r.coverTo()));
                p.setOnHandFrom(don.onHand());
                p.setOnHandTo(recv.onHand());
                p.setCoverAfter(BigDecimal.valueOf(r.coverAfter()));
                p.setBenefitNet(r.benefit());
                p.setTransferPriceNet(r.price());
                p.setValidUntil(now.plus(VALIDITY));
                p.setCreatedAt(now);
                em.persist(p);
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("proposalId", p.getId());
                payload.put("ownerCompanyId", company);
                payload.put("offerId", p.getOfferId());
                payload.put("fromWarehouseId", donor);
                payload.put("toWarehouseId", recipient);
                payload.put("qty", p.getQty());
                payload.put("benefitNet", Dec.money(p.getBenefitNet()));
                payload.put("transferPriceNet", Dec.money(p.getTransferPriceNet()));
                payload.put("validUntil", p.getValidUntil());
                outbox.write("RebalanceProposal", p.getId(), TransferService.TOPIC, "RebalanceProposed", 1, company,
                        payload);
                created++;
            }
        }
        return created;
    }

    private static RebalanceMath.Side side(Map<List<UUID>, int[]> stock, Map<List<UUID>, Double> demand, UUID offer,
                                           UUID warehouse) {
        int[] s = stock.getOrDefault(List.of(offer, warehouse), new int[]{0, 0});
        return new RebalanceMath.Side(s[0], demand.getOrDefault(List.of(offer, warehouse), 0.0), s[1]);
    }

    private RebalanceProposal lockOwn(UUID company, String id) {
        return proposals.lockById(Ids.uuid(id)).filter(p -> p.getOwnerCompanyId().equals(company))
                .orElseThrow(() -> new NotFoundException("Proposal not found"));
    }

    private static String trim(String s, int max) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String v = s.trim();
        return v.length() > max ? v.substring(0, max) : v;
    }

    private static double num(BigDecimal value) {
        return value == null ? 0 : value.setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    RebalanceProposalView view(RebalanceProposal p, Map<UUID, Warehouse> wh) {
        String from = wh.containsKey(p.getFromWarehouseId()) ? wh.get(p.getFromWarehouseId()).getCode() : "";
        String to = wh.containsKey(p.getToWarehouseId()) ? wh.get(p.getToWarehouseId()).getCode() : "";
        return new RebalanceProposalView(p.getId().toString(), p.getProductName(),
                new RebalanceSide(from, num(p.getCoverFrom()), p.getOnHandFrom()),
                new RebalanceSide(to, num(p.getCoverTo()), p.getOnHandTo()),
                p.getQty(), p.getCoverAfter() == null ? null : num(p.getCoverAfter()),
                Dec.money(p.getBenefitNet()), Dec.money(p.getTransferPriceNet()), p.getValidUntil().toString());
    }
}
