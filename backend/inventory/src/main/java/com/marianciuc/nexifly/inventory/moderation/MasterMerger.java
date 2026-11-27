package com.marianciuc.nexifly.inventory.moderation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductHistory;
import com.marianciuc.nexifly.inventory.catalog.MasterProductHistoryRepository;
import com.marianciuc.nexifly.inventory.catalog.MasterProductStatus;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Merge of a master product into another (vault 33 §4.4, C5): both rows locked in id order, offers re-pointed
 * (a seller already offering the target → its duplicate offer is ARCHIVED), watchers moved, chains compressed
 * (X→from becomes X→to), history MERGED on both cards, {@code MasterProductMerged} + upserts in the outbox.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class MasterMerger {

    private final EntityManager em;
    private final OfferRepository offers;
    private final MasterProductHistoryRepository history;
    private final ModerationEvents events;

    public MasterMerger(EntityManager em, OfferRepository offers, MasterProductHistoryRepository history,
                        ModerationEvents events) {
        this.em = em;
        this.offers = offers;
        this.history = history;
        this.events = events;
    }

    /** Locks both products (ascending id, deadlock-free) and returns them as [first, second] in argument order. */
    public MasterProduct[] lockPair(UUID first, UUID second) {
        UUID low = first.compareTo(second) <= 0 ? first : second;
        UUID high = low.equals(first) ? second : first;
        MasterProduct lowP = lock(low);
        MasterProduct highP = lock(high);
        return low.equals(first) ? new MasterProduct[] {lowP, highP} : new MasterProduct[] {highP, lowP};
    }

    public MasterProduct lock(UUID id) {
        MasterProduct mp = em.find(MasterProduct.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (mp == null) {
            throw new NotFoundException("Master product not found");
        }
        return mp;
    }

    /** Follows {@code mergedIntoId} to the final card; a chain reaching {@code forbidden} → 422 MERGE_CYCLE. */
    public MasterProduct resolveTarget(UUID targetId, UUID forbidden) {
        MasterProduct target = Optional.ofNullable(em.find(MasterProduct.class, targetId))
                .orElseThrow(() -> new NotFoundException("Master product not found"));
        int guard = 0;
        while (target.getStatus() == MasterProductStatus.MERGED && target.getMergedIntoId() != null && guard++ < 32) {
            if (target.getMergedIntoId().equals(forbidden)) {
                throw new ValidationException("MERGE_CYCLE", targetId + " is already merged into " + forbidden);
            }
            target = em.find(MasterProduct.class, target.getMergedIntoId());
        }
        if (target.getId().equals(forbidden)) {
            throw new ValidationException("MERGE_CYCLE", "A product cannot be merged into itself");
        }
        return target;
    }

    /** True when following {@code from}'s merge chain reaches {@code to} (linking would close a cycle). */
    public boolean chainReaches(UUID start, UUID to) {
        MasterProduct p = em.find(MasterProduct.class, start);
        int guard = 0;
        while (p != null && p.getMergedIntoId() != null && guard++ < 32) {
            if (p.getMergedIntoId().equals(to)) {
                return true;
            }
            p = em.find(MasterProduct.class, p.getMergedIntoId());
        }
        return false;
    }

    public List<ModerationEvents.OfferMove> merge(MasterProduct from, MasterProduct to, String actor, Instant now) {
        if (from.getId().equals(to.getId())) {
            throw new ValidationException("MERGE_CYCLE", "A product cannot be merged into itself");
        }
        if (to.getStatus() == MasterProductStatus.MERGED && from.getId().equals(to.getMergedIntoId())) {
            throw new ValidationException("MERGE_CYCLE", to.getId() + " is already merged into " + from.getId());
        }
        if (!MatchingEngine.LIVE.contains(from.getStatus())) {
            throw new ConflictException("CATALOG_PRODUCT_NOT_LIVE", "Product " + from.getId() + " is " + from.getStatus());
        }
        if (!MatchingEngine.MATCHABLE.contains(to.getStatus())) {
            throw new ConflictException("CATALOG_PRODUCT_NOT_LIVE", "Target " + to.getId() + " is " + to.getStatus());
        }
        List<Offer> targetOffers = offers.findByMasterProductId(to.getId());
        List<ModerationEvents.OfferMove> moves = new ArrayList<>();
        List<Offer> moved = offers.findByMasterProductId(from.getId()).stream()
                .sorted(Comparator.comparing(Offer::getId)).toList();
        for (Offer o : moved) {
            Offer existing = o.getStatus() == OfferStatus.ARCHIVED ? null : targetOffers.stream()
                    .filter(t -> t.getSellerCompanyId().equals(o.getSellerCompanyId()))
                    .filter(t -> t.getStatus() != OfferStatus.ARCHIVED)
                    .findFirst().orElse(null);
            o.setMasterProductId(to.getId());
            o.setUpdatedAt(now);
            if (existing != null) {
                o.setStatus(OfferStatus.ARCHIVED);
                moves.add(new ModerationEvents.OfferMove(o.getId().toString(),
                        o.getSellerCompanyId().toString(), true, existing.getId().toString()));
            } else {
                moves.add(new ModerationEvents.OfferMove(o.getId().toString(),
                        o.getSellerCompanyId().toString(), false, null));
            }
        }
        from.setStatus(MasterProductStatus.MERGED);
        from.setMergedIntoId(to.getId());
        from.setProvisionalUntil(null);
        from.setPhasingOut(false);
        from.setUpdatedAt(now);
        to.setWatchers(to.getWatchers() + from.getWatchers());
        from.setWatchers(0);
        to.setUpdatedAt(now);
        em.flush();
        em.createQuery("update MasterProduct m set m.mergedIntoId = :to where m.mergedIntoId = :from and m.id <> :to")
                .setParameter("to", to.getId()).setParameter("from", from.getId()).executeUpdate();
        history.save(new MasterProductHistory(to.getId(), "MERGED", from.getName(), now, actor));
        history.save(new MasterProductHistory(from.getId(), "MERGED", to.getName(), now, actor));
        events.masterMerged(from, to, moves);
        events.masterUpserted(from);
        events.masterUpserted(to);
        moved.forEach(events::offerUpserted);
        return moves;
    }
}
