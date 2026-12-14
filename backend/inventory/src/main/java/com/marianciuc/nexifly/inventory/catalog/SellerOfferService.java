package com.marianciuc.nexifly.inventory.catalog;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos.SellerOffer;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos.SellerOfferSummary;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import com.marianciuc.nexifly.inventory.stock.StockView;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** "Moje oferty" (SCR-202): list, KPI summary and status FSM (pause / archive / resume). */
@Service
public class SellerOfferService implements com.marianciuc.nexifly.inventory.plan.OfferPauser {

    /** Margin below which an offer counts as "low margin" in the summary (warning threshold, note 35 §3). */
    static final double WARN_MARGIN_PCT = 10;

    private final OfferRepository offers;
    private final MasterProductRepository products;
    private final OfferViews views;
    private final StockView stockView;
    private final OutboxWriter outbox;
    private final InventoryProperties props;
    private final Clock clock;

    public SellerOfferService(OfferRepository offers, MasterProductRepository products, OfferViews views,
                              StockView stockView, OutboxWriter outbox, InventoryProperties props, Clock clock) {
        this.offers = offers;
        this.products = products;
        this.views = views;
        this.stockView = stockView;
        this.outbox = outbox;
        this.props = props;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<SellerOffer> list(int page, int size) {
        var result = offers.findBySellerCompanyIdAndStatusNot(Caller.companyId(), OfferStatus.ARCHIVED,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200), Sort.by(Sort.Direction.DESC, "updatedAt")));
        return PageResponse.of(views.toSellerOffers(result.getContent()), result.getNumber(), result.getSize(),
                result.getTotalElements());
    }

    @Transactional(readOnly = true)
    public SellerOfferSummary summary() {
        List<Offer> active = offers.findBySellerCompanyId(Caller.companyId()).stream()
                .filter(o -> o.getStatus() == OfferStatus.ACTIVE).toList();
        Map<UUID, StockView.OfferStock> stock = stockView.byOffer(active.stream().map(Offer::getId).toList());
        long categories = products.findAllById(active.stream().map(Offer::getMasterProductId).distinct().toList())
                .stream().map(MasterProduct::getCategoryId).filter(Objects::nonNull).distinct().count();
        long lowMargin = active.stream()
                .filter(o -> OfferViews.marginPct(o.getNetPrice(), o.getUnitCost()) < WARN_MARGIN_PCT).count();
        long outOfStock = active.stream()
                .filter(o -> stock.get(o.getId()) == null || stock.get(o.getId()).available() == 0).count();
        return new SellerOfferSummary(active.size(), categories, lowMargin, outOfStock);
    }

    /** action: pause | archive | resume. */
    @Transactional
    public SellerOffer changeStatus(String rawId, String action) {
        Offer offer = offers.findByIdAndSellerCompanyId(Ids.uuid(rawId), Caller.companyId())
                .orElseThrow(() -> new NotFoundException("OFFER_NOT_FOUND", "Offer not found"));
        OfferStatus target = switch (action) {
            case "pause" -> OfferStatus.PAUSED;
            case "archive" -> OfferStatus.ARCHIVED;
            case "resume" -> OfferStatus.ACTIVE;
            default -> throw new NotFoundException("Unknown action");
        };
        transition(offer, target);
        return views.toSellerOffer(offer);
    }

    /** MARKET switched off (WS-0): every ACTIVE offer of the seller goes through the "pause" transition. */
    @Override
    @Transactional
    public int pauseAllForCompany(UUID sellerCompanyId) {
        int paused = 0;
        for (Offer offer : offers.findBySellerCompanyId(sellerCompanyId)) {
            if (offer.getStatus() == OfferStatus.ACTIVE) {
                transition(offer, OfferStatus.PAUSED);
                paused++;
            }
        }
        return paused;
    }

    /** Status FSM step + {@code OfferUpserted}; no-op when the offer already has the target status. */
    private void transition(Offer offer, OfferStatus target) {
        Set<OfferStatus> allowedFrom = switch (target) {
            case PAUSED -> Set.of(OfferStatus.ACTIVE);
            case ARCHIVED -> Set.of(OfferStatus.ACTIVE, OfferStatus.PAUSED, OfferStatus.DRAFT);
            case ACTIVE -> Set.of(OfferStatus.PAUSED);
            default -> Set.of();
        };
        if (offer.getStatus() == target) {
            return;
        }
        if (!allowedFrom.contains(offer.getStatus())) {
            throw new ConflictException("OFFER_INVALID_TRANSITION",
                    "Offer cannot go from " + offer.getStatus() + " to " + target);
        }
        if (target == OfferStatus.ACTIVE) {
            entitlements.requireMarket(offer.getSellerCompanyId());
            MasterProduct mp = products.findById(offer.getMasterProductId()).orElseThrow();
            if (mp.getStatus() != MasterProductStatus.ACTIVE && mp.getStatus() != MasterProductStatus.PROVISIONAL) {
                throw new ConflictException("OFFER_INVALID_TRANSITION", "Master product is " + mp.getStatus());
            }
        }
        offer.setStatus(target);
        offer.setUpdatedAt(clock.instant());
        offers.saveAndFlush(offer);
        outbox.write("Offer", offer.getId(), props.topics().events(), "OfferUpserted", Map.of(
                "offerId", offer.getId(), "masterProductId", offer.getMasterProductId(),
                "sellerCompanyId", offer.getSellerCompanyId(), "status", target.name(),
                "netPrice", Dec.money(offer.getNetPrice()), "actor", Caller.actor(), "moq", offer.getMoq(),
                "orderMultiple", offer.getMultiple()));
    }

    // MARKET gate (WS-0). Setter injection keeps the constructor and the lines above unchanged: the ArchUnit freeze
    // store records them.
    private com.marianciuc.nexifly.inventory.plan.EntitlementsProjection entitlements;

    @org.springframework.beans.factory.annotation.Autowired
    void setEntitlements(com.marianciuc.nexifly.inventory.plan.EntitlementsProjection entitlements) {
        this.entitlements = entitlements;
    }
}
