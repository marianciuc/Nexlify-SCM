package com.marianciuc.nexifly.orders.agreement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.orders.domain.OrderErrors;
import com.marianciuc.nexifly.orders.domain.entity.PriceAgreementEn;
import com.marianciuc.nexifly.orders.pricing.OfferCatalog;
import com.marianciuc.nexifly.orders.pricing.OfferInfo;
import com.marianciuc.nexifly.orders.repository.PriceAgreementRepository;

/**
 * Contract price agreements (note 08 I2 / §7, vault 24 §5.3 PRICE: {@code kontrahent + Indeks}). The write side is
 * the integration import: system identity + {@code X-Acting-Company-Id} = the seller (the connection company; a
 * PRICE row is applied only when that company sells). The agreement is upserted by its natural key
 * {@code (buyer, seller, offer, validFrom)}:
 * <ul>
 *   <li>same key → price / minQty / validTo / externalRef updated ({@code UPDATED}, or {@code UNCHANGED});</li>
 *   <li>new key → inserted ({@code CREATED}); an <em>earlier</em> period of the same agreement that overlaps the new
 *       one is closed the day before the new {@code validFrom} (a new ERP price list supersedes the old one);</li>
 *   <li>a <em>later</em> period overlapping the new one → 409 {@code PRICE_AGREEMENT_OVERLAP} (ambiguous: the ERP
 *       must send the periods in order or change that later row).</li>
 * </ul>
 * The offer must exist and belong to the seller (inventory catalog, the same lookup as checkout pricing). Checkout
 * ({@code PricingService}) applies the agreement active on the order day when {@code qty ≥ minQty}.
 */
@Service
public class PriceAgreementService {

    static final int OFFER_ID_MAX = 64;
    static final int EXTERNAL_REF_MAX = 128;
    private static final BigDecimal MAX_PRICE = new BigDecimal("9999999999999.99");

    private final PriceAgreementRepository agreements;
    private final OfferCatalog catalog;
    private final Clock clock;

    public PriceAgreementService(PriceAgreementRepository agreements, OfferCatalog catalog, Clock clock) {
        this.agreements = agreements;
        this.catalog = catalog;
        this.clock = clock;
    }

    /** Upsert body ({@code sellerCompanyId} optional: the acting company is the seller). */
    public record UpsertRequest(UUID buyerCompanyId, UUID sellerCompanyId, String offerId,
                                @JsonAlias({"priceNet", "unitPriceNet"}) BigDecimal agreedPriceNet, Integer minQty,
                                LocalDate validFrom, LocalDate validTo, String externalRef) {
    }

    public record View(UUID id, UUID buyerCompanyId, UUID sellerCompanyId, String offerId, String agreedPriceNet,
                       int minQty, LocalDate validFrom, LocalDate validTo, String externalRef, boolean active) {
    }

    public enum Outcome { CREATED, UPDATED, UNCHANGED }

    /** {@code superseded} = earlier periods closed by this upsert (their new {@code validTo}). */
    public record Result(Outcome outcome, View agreement, List<View> superseded) {
    }

    @Transactional
    public Result upsert(UUID actingSeller, UpsertRequest req) {
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        Valid v = validate(actingSeller, req, today);
        requireSellersOffer(v);
        agreements.lockKey(v.buyer + "|" + v.seller + "|" + v.offerId);
        List<PriceAgreementEn> periods = agreements
                .findByBuyerCompanyIdAndSellerCompanyIdAndOfferIdOrderByValidFromAsc(v.buyer, v.seller, v.offerId);
        PriceAgreementEn same = periods.stream().filter(p -> p.getValidFrom().equals(v.from)).findFirst().orElse(null);
        for (PriceAgreementEn p : periods) {
            if (p != same && p.getValidFrom().isAfter(v.from) && overlaps(p, v.from, v.to)) {
                throw OrderErrors.conflict(OrderErrors.PRICE_AGREEMENT_OVERLAP, "A later agreement period from "
                        + p.getValidFrom() + " overlaps the new period from " + v.from);
            }
        }
        Instant now = clock.instant();
        List<View> superseded = new ArrayList<>();
        for (PriceAgreementEn p : periods) {
            if (p != same && p.getValidFrom().isBefore(v.from) && overlaps(p, v.from, v.to)) {
                p.setValidTo(v.from.minusDays(1));
                p.setUpdatedAt(now);
                superseded.add(view(agreements.save(p), today));
            }
        }
        Outcome outcome;
        PriceAgreementEn a;
        if (same == null) {
            a = new PriceAgreementEn();
            a.setId(UUID.randomUUID());
            a.setBuyerCompanyId(v.buyer);
            a.setSellerCompanyId(v.seller);
            a.setOfferId(v.offerId);
            a.setValidFrom(v.from);
            a.setCreatedAt(now);
            outcome = Outcome.CREATED;
        } else {
            a = same;
            boolean changed = a.getAgreedPriceNet().compareTo(v.price) != 0 || a.getMinQty() != v.minQty
                    || !Objects.equals(a.getValidTo(), v.to)
                    || (v.externalRef != null && !v.externalRef.equals(a.getExternalRef()));
            outcome = changed ? Outcome.UPDATED : Outcome.UNCHANGED;
        }
        if (outcome != Outcome.UNCHANGED) {
            a.setAgreedPriceNet(v.price);
            a.setMinQty(v.minQty);
            a.setValidTo(v.to);
            if (v.externalRef != null) {
                a.setExternalRef(v.externalRef);
            }
            a.setUpdatedAt(now);
            a = agreements.save(a);
        }
        return new Result(outcome, view(a, today), superseded);
    }

    /** Agreements the company is a party of (buyer or seller), optionally of one offer. */
    @Transactional(readOnly = true)
    public List<View> ofParty(UUID company, String offerId) {
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        return agreements.findOfParty(company).stream()
                .filter(a -> offerId == null || offerId.isBlank() || offerId.equals(a.getOfferId()))
                .map(a -> view(a, today)).toList();
    }

    // ---------------------------------------------------------------------------------------------- internals

    private record Valid(UUID buyer, UUID seller, String offerId, BigDecimal price, int minQty, LocalDate from,
                         LocalDate to, String externalRef) {
    }

    static Valid validate(UUID actingSeller, UpsertRequest req, LocalDate today) {
        if (req == null) {
            throw invalid("Body required");
        }
        if (req.sellerCompanyId() != null && !req.sellerCompanyId().equals(actingSeller)) {
            throw OrderErrors.unprocessable(OrderErrors.PRICE_AGREEMENT_SELLER_MISMATCH,
                    "sellerCompanyId must be the acting company");
        }
        if (req.buyerCompanyId() == null) {
            throw invalid("buyerCompanyId required");
        }
        if (req.buyerCompanyId().equals(actingSeller)) {
            throw OrderErrors.unprocessable(OrderErrors.ORDER_SELF_PURCHASE, "Buyer and seller are the same company");
        }
        String offerId = req.offerId() == null ? "" : req.offerId().trim();
        if (offerId.isEmpty() || offerId.length() > OFFER_ID_MAX) {
            throw invalid("offerId required (max " + OFFER_ID_MAX + " characters)");
        }
        BigDecimal price = req.agreedPriceNet();
        if (price == null || price.signum() <= 0 || price.compareTo(MAX_PRICE) > 0 || price.stripTrailingZeros().scale() > 2) {
            throw invalid("agreedPriceNet must be a positive amount with at most 2 decimals");
        }
        int minQty = req.minQty() == null ? 1 : req.minQty();
        if (minQty < 1) {
            throw invalid("minQty must be ≥ 1");
        }
        LocalDate from = req.validFrom() == null ? today : req.validFrom();
        if (req.validTo() != null && req.validTo().isBefore(from)) {
            throw invalid("validTo must not be before validFrom");
        }
        String ref = req.externalRef() == null || req.externalRef().isBlank() ? null : req.externalRef().trim();
        if (ref != null && ref.length() > EXTERNAL_REF_MAX) {
            throw invalid("externalRef max " + EXTERNAL_REF_MAX + " characters");
        }
        return new Valid(req.buyerCompanyId(), actingSeller, offerId, price.setScale(2, RoundingMode.UNNECESSARY),
                minQty, from, req.validTo(), ref);
    }

    private void requireSellersOffer(Valid v) {
        OfferInfo offer = catalog.findOffers(Set.of(v.offerId), v.buyer).get(v.offerId);
        if (offer == null) {
            throw OrderErrors.unprocessable(OrderErrors.CATALOG_OFFER_UNKNOWN, "Unknown offer " + v.offerId);
        }
        if (!v.seller.equals(offer.sellerId())) {
            throw OrderErrors.unprocessable(OrderErrors.PRICE_AGREEMENT_SELLER_MISMATCH,
                    "Offer " + v.offerId + " is not sold by the acting company");
        }
    }

    static boolean overlaps(PriceAgreementEn p, LocalDate from, LocalDate to) {
        boolean startsBeforeNewEnds = to == null || !p.getValidFrom().isAfter(to);
        boolean endsAfterNewStarts = p.getValidTo() == null || !p.getValidTo().isBefore(from);
        return startsBeforeNewEnds && endsAfterNewStarts;
    }

    private static View view(PriceAgreementEn a, LocalDate today) {
        return new View(a.getId(), a.getBuyerCompanyId(), a.getSellerCompanyId(), a.getOfferId(),
                a.getAgreedPriceNet().setScale(2, RoundingMode.HALF_UP).toPlainString(), a.getMinQty(),
                a.getValidFrom(), a.getValidTo(), a.getExternalRef(), a.activeOn(today));
    }

    private static RuntimeException invalid(String detail) {
        return OrderErrors.unprocessable(OrderErrors.PRICE_AGREEMENT_INVALID, detail);
    }
}
