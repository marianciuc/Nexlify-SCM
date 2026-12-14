package com.marianciuc.nexifly.inventory.moderation;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.Category;
import com.marianciuc.nexifly.inventory.catalog.CategoryTree;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductHistory;
import com.marianciuc.nexifly.inventory.catalog.MasterProductHistoryRepository;
import com.marianciuc.nexifly.inventory.catalog.MasterProductStatus;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.plan.EntitlementsProjection;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moderation queue and decisions (vault 33 §3.2, flow 47 §4; SCR-701, DLG-701/702/703):
 * approve → master ACTIVE; link → provisional card MERGED into the target, offers re-pointed; reject → card REJECTED,
 * live offers ARCHIVED (a DRAFT offer stays DRAFT for the corrected resubmission).
 */
@Service
public class ModerationService {

    public static final List<String> ADMIN_STATUSES = List.of(ProposalStatus.IN_REVIEW.name(),
            ProposalStatus.PROVISIONAL_CREATED.name(), ProposalStatus.APPROVED.name(), ProposalStatus.LINKED.name(),
            ProposalStatus.REJECTED.name());
    private static final List<String> OPEN = List.of(ProposalStatus.IN_REVIEW.name(),
            ProposalStatus.PROVISIONAL_CREATED.name());
    private static final Set<String> REJECT_REASONS = Set.of("DUPLICATE", "INCOMPLETE", "POLICY", "WRONG_CATEGORY",
            "OTHER");

    private final ProductProposalRepository proposals;
    private final OfferRepository offers;
    private final MasterProductHistoryRepository history;
    private final CategoryTree categoryTree;
    private final MasterMerger merger;
    private final ModerationEvents events;
    private final ProposalViews views;
    private final EntityManager em;
    private final Clock clock;
    private final EntitlementsProjection entitlements;

    public ModerationService(ProductProposalRepository proposals, OfferRepository offers,
                             MasterProductHistoryRepository history, CategoryTree categoryTree, MasterMerger merger,
                             ModerationEvents events, ProposalViews views, EntityManager em, Clock clock,
                             EntitlementsProjection entitlements) {
        this.proposals = proposals;
        this.offers = offers;
        this.history = history;
        this.categoryTree = categoryTree;
        this.merger = merger;
        this.events = events;
        this.views = views;
        this.em = em;
        this.clock = clock;
        this.entitlements = entitlements;
    }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public List<ModerationDtos.SellerProposal> mine() {
        return views.seller(proposals.findByProposerCompanyIdOrderBySubmittedAtDesc(Caller.companyId()));
    }

    @Transactional(readOnly = true)
    public List<ModerationDtos.AdminProposal> queue() {
        return views.admin(proposals.findBySourceAndStatusInOrderBySubmittedAtDesc(ProductProposal.SOURCE_PROPOSAL,
                ADMIN_STATUSES));
    }

    @Transactional(readOnly = true)
    public ModerationDtos.AdminProposal get(String id) {
        return views.admin(adminProposal(Ids.uuid(id)));
    }

    @Transactional(readOnly = true)
    public ModerationDtos.ModerationStats stats() {
        Instant now = clock.instant();
        List<ProductProposal> open = proposals.findBySourceAndStatusInOrderBySubmittedAtDesc(
                ProductProposal.SOURCE_PROPOSAL, OPEN);
        Set<UUID> onSale = offers.findByMasterProductIdIn(open.stream().map(ProductProposal::getMasterProductId)
                        .filter(java.util.Objects::nonNull).toList()).stream()
                .filter(o -> o.getStatus() == OfferStatus.ACTIVE).map(Offer::getMasterProductId)
                .collect(java.util.stream.Collectors.toSet());
        long provisionalOnSale = open.stream()
                .filter(p -> ProposalStatus.PROVISIONAL_CREATED.name().equals(p.getStatus()))
                .filter(p -> onSale.contains(p.getMasterProductId())).count();
        long duplicates = open.stream()
                .filter(p -> p.getMatchScore().compareTo(BigDecimal.valueOf(Similarity.REVIEW)) >= 0).count();
        long overdue = open.stream().filter(p -> p.getSlaDueAt().isBefore(now)).count();
        Instant since = now.minus(Duration.ofDays(7));
        long approved = proposals.countDecidedSince(List.of(ProposalStatus.APPROVED.name(),
                ProposalStatus.LINKED.name()), since);
        long linked = proposals.countDecidedSince(List.of(ProposalStatus.LINKED.name()), since);
        return new ModerationDtos.ModerationStats(open.size(), provisionalOnSale, duplicates, overdue, approved,
                linked);
    }

    // ------------------------------------------------------------------ decisions

    @Transactional
    public ModerationDtos.AdminProposal approve(String id, ModerationDtos.ApproveRequest req) {
        Instant now = clock.instant();
        String actor = Caller.actor();
        ProductProposal p = lockOpen(Ids.uuid(id));
        MasterProduct master = merger.lock(p.getMasterProductId());
        if (master.getStatus() != MasterProductStatus.PROVISIONAL) {
            throw new ConflictException("CATALOG_PRODUCT_NOT_LIVE", "Product is " + master.getStatus());
        }
        Map<String, Category> cats = categoryTree.all();
        String name = req == null || req.name() == null || req.name().isBlank() ? master.getName() : req.name().trim();
        String categoryId = req == null || req.categoryId() == null || req.categoryId().isBlank()
                ? master.getCategoryId() : req.categoryId().trim();
        if (!cats.containsKey(categoryId)) {
            throw new ValidationException("CATALOG_CATEGORY_UNKNOWN", "Unknown category: " + categoryId);
        }
        if (!name.equals(master.getName())) {
            master.rename(name);
            history.save(new MasterProductHistory(master.getId(), "EDITED", null, now, actor));
        }
        if (!categoryId.equals(master.getCategoryId())) {
            master.setCategoryId(categoryId);
            history.save(new MasterProductHistory(master.getId(), "CATEGORY", CategoryTree.label(cats, categoryId),
                    now, actor));
        }
        String volume = req == null || req.attributes() == null ? null : req.attributes().get("volumeL");
        BigDecimal volumeL = Similarity.decimalOrNull(volume);
        if (volumeL != null) {
            master.setVolumeL(volumeL);
            Map<String, String> attrs = master.attributes();
            attrs.put("capacity", ProposalSubmitService.plain(volumeL).replace('.', ',') + " l");
            master.attributes(attrs);
        }
        master.setStatus(MasterProductStatus.ACTIVE);
        master.setProvisionalUntil(null);
        master.setVerified(true);
        master.setUpdatedAt(now);

        Offer offer = activateDraftOffer(p, now);
        p.setName(name);
        p.setCategoryId(categoryId);
        if (volumeL != null) {
            p.setVolumeL(ProposalSubmitService.plain(volumeL));
        }
        decide(p, ProposalStatus.APPROVED, master.getId(), now, actor);
        p.addHistory(now, "approved", null);
        events.proposalDecided(p, ProposalStatus.APPROVED.name());
        events.masterUpserted(master);
        if (offer != null) {
            events.offerUpserted(offer);
        }
        return views.admin(p);
    }

    @Transactional
    public ModerationDtos.AdminProposal link(String id, ModerationDtos.LinkRequest req) {
        Instant now = clock.instant();
        String actor = Caller.actor();
        if (req == null || req.masterProductId() == null || req.masterProductId().isBlank()) {
            throw new ValidationException("LINK_TARGET_REQUIRED", "masterProductId is required");
        }
        ProductProposal p = lockOpen(Ids.uuid(id));
        UUID own = p.getMasterProductId();
        MasterProduct target = merger.resolveTarget(Ids.uuid(req.masterProductId()), own);
        MasterProduct[] locked = merger.lockPair(own, target.getId());
        merger.merge(locked[0], locked[1], actor, now);
        Offer offer = activateDraftOffer(p, now);
        decide(p, ProposalStatus.LINKED, locked[1].getId(), now, actor);
        p.addHistory(now, "linked", locked[1].getName());
        events.proposalDecided(p, ProposalStatus.LINKED.name());
        if (offer != null) {
            events.offerUpserted(offer);
        }
        return views.admin(p);
    }

    @Transactional
    public ModerationDtos.AdminProposal reject(String id, ModerationDtos.RejectRequest req) {
        Instant now = clock.instant();
        String actor = Caller.actor();
        String reason = req == null || req.reason() == null ? "" : req.reason().trim();
        if (!REJECT_REASONS.contains(reason)) {
            throw new ValidationException("PROPOSAL_REJECT_REASON_INVALID",
                    "reason: DUPLICATE | INCOMPLETE | POLICY | WRONG_CATEGORY | OTHER");
        }
        ProductProposal p = lockOpen(Ids.uuid(id));
        MasterProduct master = p.getMasterProductId() == null ? null : merger.lock(p.getMasterProductId());
        if (master != null && master.getStatus() == MasterProductStatus.PROVISIONAL) {
            master.setStatus(MasterProductStatus.REJECTED);
            master.setProvisionalUntil(null);
            master.setUpdatedAt(now);
            for (Offer o : offers.findByMasterProductId(master.getId())) {
                if (o.getStatus() == OfferStatus.ACTIVE || o.getStatus() == OfferStatus.PAUSED) {
                    o.setStatus(OfferStatus.ARCHIVED);
                    o.setUpdatedAt(now);
                    events.offerUpserted(o);
                }
            }
            events.masterUpserted(master);
        }
        String comment = req.comment() == null ? "" : req.comment().trim();
        p.setRejectReason(reason);
        p.setRejectComment(comment);
        decide(p, ProposalStatus.REJECTED, null, now, actor);
        p.addHistory(now, "rejected", comment.isEmpty() ? reason : comment);
        events.proposalDecided(p, ProposalStatus.REJECTED.name());
        return views.admin(p);
    }

    // ------------------------------------------------------------------ helpers

    private ProductProposal adminProposal(UUID id) {
        ProductProposal p = proposals.findByIdAndSource(id, ProductProposal.SOURCE_PROPOSAL)
                .orElseThrow(() -> new NotFoundException("Proposal not found"));
        if (!ADMIN_STATUSES.contains(p.getStatus())) {
            throw new NotFoundException("Proposal not found");
        }
        return p;
    }

    private ProductProposal lockOpen(UUID id) {
        ProductProposal p = em.find(ProductProposal.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (p == null || !ProductProposal.SOURCE_PROPOSAL.equals(p.getSource())
                || !ADMIN_STATUSES.contains(p.getStatus())) {
            throw new NotFoundException("Proposal not found");
        }
        if (!p.isOpen()) {
            throw new ConflictException("PROPOSAL_ALREADY_DECIDED", "Proposal is " + p.getStatus());
        }
        if (p.getMasterProductId() == null) {
            throw new ConflictException("PROPOSAL_INVALID_STATE", "Proposal has no product card");
        }
        return p;
    }

    /** The proposal's own offer: DRAFT (waiting for review) → ACTIVE (PAUSED when the seller has no MARKET). */
    private Offer activateDraftOffer(ProductProposal p, Instant now) {
        if (p.getOfferId() == null) {
            return null;
        }
        Offer offer = offers.findById(p.getOfferId()).orElse(null);
        if (offer == null || offer.getStatus() != OfferStatus.DRAFT) {
            return null;
        }
        // The moderator's decision never fails on the seller's plan: without MARKET the offer stays off the market.
        offer.setStatus(entitlements.hasMarket(offer.getSellerCompanyId()) ? OfferStatus.ACTIVE : OfferStatus.PAUSED);
        offer.setUpdatedAt(now);
        return offer;
    }

    private static void decide(ProductProposal p, ProposalStatus status, UUID resulting, Instant now, String actor) {
        p.setStatus(status.name());
        p.setResultingMasterId(resulting);
        p.setDecidedAt(now);
        p.setDecidedBy(actor);
        p.setUpdatedAt(now);
    }
}
