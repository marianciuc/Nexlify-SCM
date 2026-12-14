package com.marianciuc.nexifly.inventory.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.SellerProfile;
import com.marianciuc.nexifly.inventory.catalog.SellerProfileRepository;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.DocumentNumbering;
import com.marianciuc.nexifly.inventory.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** SCR-215/216 price contracts (umowy cenowe) and the buyer's read-only view SCR-124 (PriceAgreement). */
@Service
public class ContractService {

    /** A buyer agreement ending within this many days is shown as EXPIRING. */
    static final int EXPIRING_DAYS = 60;

    private final PriceContractRepository contracts;
    private final PricingBuyerRepository buyers;
    private final OfferRepository offers;
    private final SellerProfileRepository sellerProfiles;
    private final DocumentNumbering numbering;
    private final PricingSupport support;

    public ContractService(PriceContractRepository contracts, PricingBuyerRepository buyers, OfferRepository offers,
                           SellerProfileRepository sellerProfiles, DocumentNumbering numbering,
                           PricingSupport support) {
        this.contracts = contracts;
        this.buyers = buyers;
        this.offers = offers;
        this.sellerProfiles = sellerProfiles;
        this.numbering = numbering;
        this.support = support;
    }

    static PricingDtos.PriceContractDto toDto(PriceContract c) {
        List<PriceContract.HistoryEntry> history = new ArrayList<>(c.getHistory());
        history.sort(Comparator.comparing(PriceContract.HistoryEntry::getAt).reversed());
        return new PricingDtos.PriceContractDto(c.getId().toString(), c.getNumber(), c.getBuyerName(),
                c.getLines().stream().map(l -> new PricingDtos.ContractLine(l.getOfferId().toString(),
                        Dec.money(l.getNetPrice()), l.getMinQty())).toList(),
                c.getValidFrom().toString(), c.getValidTo().toString(), c.isEnded(),
                history.stream().map(h -> new PricingDtos.ContractHistoryEntry(h.getAt().toString(), h.getByUser(),
                        h.getEvent(), h.getSubject())).toList());
    }

    @Transactional(readOnly = true)
    public List<PricingDtos.PriceContractDto> list() {
        return contracts.findBySellerCompanyIdOrderByCreatedAtDescIdAsc(Caller.companyId()).stream()
                .map(ContractService::toDto).toList();
    }

    @Transactional(readOnly = true)
    public PricingDtos.PriceContractDto get(String id) {
        return toDto(own(id));
    }

    private PriceContract own(String id) {
        return contracts.findByIdAndSellerCompanyId(Ids.uuid(id), Caller.companyId())
                .orElseThrow(() -> new NotFoundException("Contract not found"));
    }

    /** DLG-210: creates a contract with one line (number UM/yyyy/MM/nnnn). */
    @Transactional
    public PricingDtos.PriceContractDto create(PricingDtos.SaveContractInput input) {
        Validated v = validate(input);
        if (input.buyer() == null || input.buyer().isBlank()) {
            throw new ValidationException("CONTRACT_INVALID", "buyer is required");
        }
        UUID seller = Caller.companyId();
        PricingBuyer buyer = resolveBuyer(input.buyer());
        PriceContract c = new PriceContract();
        c.setId(UUID.randomUUID());
        c.setSellerCompanyId(seller);
        c.setNumber(numbering.next(seller, "UM"));
        c.setBuyerName(buyer == null ? input.buyer().strip() : buyer.getName());
        c.setBuyerCompanyId(buyer == null ? null : buyer.getCompanyId());
        c.setValidFrom(v.from());
        c.setValidTo(v.to());
        c.setEnded(false);
        c.getLines().add(new PriceContract.Line(v.offer().getId(), v.price(), v.minQty()));
        c.getHistory().add(new PriceContract.HistoryEntry(support.now(), Caller.actor(), "created", null));
        c.setCreatedAt(support.now());
        c.setUpdatedAt(support.now());
        contracts.save(c);
        publish(c, "PriceContractSaved");
        return toDto(c);
    }

    /** DLG-210 with id: updates the period and adds / replaces the line of the chosen product. */
    @Transactional
    public PricingDtos.PriceContractDto update(String id, PricingDtos.SaveContractInput input) {
        PriceContract c = own(id);
        if (c.isEnded()) {
            throw new ConflictException("CONTRACT_ENDED", "The contract has ended");
        }
        Validated v = validate(input);
        PriceContract.Line existing = c.getLines().stream().filter(l -> l.getOfferId().equals(v.offer().getId()))
                .findFirst().orElse(null);
        if (existing == null) {
            c.getLines().add(new PriceContract.Line(v.offer().getId(), v.price(), v.minQty()));
        } else {
            existing.setNetPrice(v.price());
            existing.setMinQty(v.minQty());
        }
        c.setValidFrom(v.from());
        c.setValidTo(v.to());
        c.getHistory().add(new PriceContract.HistoryEntry(support.now(), Caller.actor(),
                existing == null ? "lineAdded" : "updated", support.info(v.offer()).productName()));
        c.setUpdatedAt(support.now());
        contracts.save(c);
        publish(c, "PriceContractSaved");
        return toDto(c);
    }

    /** SCR-216.02: ends the contract today (validTo is cut to today when later). Idempotent. */
    @Transactional
    public PricingDtos.PriceContractDto end(String id) {
        PriceContract c = own(id);
        if (c.isEnded()) {
            return toDto(c);
        }
        LocalDate today = support.today();
        c.setEnded(true);
        if (c.getValidTo().isAfter(today)) {
            c.setValidTo(today.isBefore(c.getValidFrom()) ? c.getValidFrom() : today);
        }
        c.getHistory().add(new PriceContract.HistoryEntry(support.now(), Caller.actor(), "ended", null));
        c.setUpdatedAt(support.now());
        contracts.save(c);
        publish(c, "PriceContractEnded");
        return toDto(c);
    }

    private record Validated(Offer offer, BigDecimal price, int minQty, LocalDate from, LocalDate to) {
    }

    private Validated validate(PricingDtos.SaveContractInput input) {
        if (input == null) {
            throw new ValidationException("CONTRACT_INVALID", "body is required");
        }
        Offer offer = support.ownOfferRef(input.offerId());
        BigDecimal price = PricingSupport.price(input.netPrice(), "netPrice");
        int minQty = input.minQty() == null ? 1 : input.minQty();
        if (minQty < 1) {
            throw new ValidationException("CONTRACT_INVALID", "minQty must be ≥ 1");
        }
        LocalDate from = PricingSupport.date(input.validFrom(), "validFrom", true);
        LocalDate to = PricingSupport.date(input.validTo(), "validTo", true);
        if (to.isBefore(from)) {
            throw new ValidationException("CONTRACT_INVALID", "validTo is before validFrom");
        }
        Map<Offer, BigDecimal> check = new LinkedHashMap<>();
        check.put(offer, price);
        List<PricingDtos.MarginViolation> violations = support.violations(check);
        if (!violations.isEmpty()) {
            throw PricingSupport.marginError(violations);
        }
        return new Validated(offer, price, minQty, from, to);
    }

    /** Buyer directory match: exact name, or one name a prefix of the other ("Hurtownia Bałtyk" ↔ "… sp. z o.o."). */
    PricingBuyer resolveBuyer(String name) {
        String n = name.strip().toLowerCase(Locale.ROOT);
        List<PricingBuyer> all = buyers.findAll();
        for (PricingBuyer b : all) {
            if (b.getName().toLowerCase(Locale.ROOT).equals(n)) {
                return b;
            }
        }
        List<PricingBuyer> partial = all.stream().filter(b -> {
            String bn = b.getName().toLowerCase(Locale.ROOT);
            return bn.startsWith(n) || n.startsWith(bn);
        }).toList();
        return partial.size() == 1 ? partial.getFirst() : null;
    }

    private void publish(PriceContract c, String eventType) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("contractId", c.getId().toString());
        payload.put("number", c.getNumber());
        payload.put("sellerCompanyId", c.getSellerCompanyId().toString());
        payload.put("buyerCompanyId", c.getBuyerCompanyId() == null ? null : c.getBuyerCompanyId().toString());
        payload.put("validFrom", c.getValidFrom().toString());
        payload.put("validTo", c.getValidTo().toString());
        payload.put("ended", c.isEnded());
        payload.put("lines", c.getLines().stream().map(l -> Map.of("offerId", l.getOfferId().toString(),
                "netPrice", Dec.money(l.getNetPrice()), "minQty", l.getMinQty())).toList());
        support.publish("PriceContract", c.getId(), eventType, payload);
    }

    // ---------------------------------------------------------------- GET /pricing/agreements

    /** One agreement per contract line; role=buyer → contracts of the caller as buyer, role=seller → as seller. */
    @Transactional(readOnly = true)
    public List<PricingDtos.PriceAgreement> agreements(String role) {
        UUID company = Caller.companyId();
        List<PriceContract> list = "seller".equalsIgnoreCase(role)
                ? contracts.findBySellerCompanyIdOrderByCreatedAtDescIdAsc(company)
                : contracts.findByBuyerCompanyIdOrderByValidFromDescIdAsc(company);
        if (list.isEmpty()) {
            return List.of();
        }
        Set<UUID> offerIds = list.stream().flatMap(c -> c.getLines().stream()).map(PriceContract.Line::getOfferId)
                .collect(Collectors.toSet());
        Map<UUID, Offer> offerMap = offers.findAllById(offerIds).stream()
                .collect(Collectors.toMap(Offer::getId, Function.identity()));
        Map<UUID, PricingSupport.OfferInfo> infos = support.info(offerMap.values());
        Map<UUID, String> sellerNames = new HashMap<>();
        for (SellerProfile p : sellerProfiles.findAllById(list.stream().map(PriceContract::getSellerCompanyId)
                .collect(Collectors.toSet()))) {
            sellerNames.put(p.getCompanyId(), p.getName());
        }
        LocalDate today = support.today();
        List<PricingDtos.PriceAgreement> result = new ArrayList<>();
        for (PriceContract c : list) {
            String status = agreementStatus(c, today);
            for (PriceContract.Line line : c.getLines()) {
                Offer offer = offerMap.get(line.getOfferId());
                if (offer == null) {
                    continue;
                }
                PricingSupport.OfferInfo info = infos.getOrDefault(offer.getId(), new PricingSupport.OfferInfo("", ""));
                String terms = c.getTerms() == null || c.getTerms().isBlank()
                        ? "Cena stała netto przy zamówieniu od %d %s.".formatted(line.getMinQty(), offer.getUnit())
                        : c.getTerms();
                result.add(new PricingDtos.PriceAgreement(
                        c.getId() + ":" + offer.getId(),
                        c.getNumber(),
                        sellerNames.getOrDefault(c.getSellerCompanyId(), ""),
                        offer.getMasterProductId().toString(),
                        info.productName(),
                        Dec.money(line.getNetPrice()),
                        Dec.money(offer.getNetPrice()),
                        line.getMinQty(),
                        offer.getUnit(),
                        c.getValidFrom().toString(),
                        c.getValidTo().toString(),
                        status,
                        c.getSignedBy() == null ? "" : c.getSignedBy(),
                        terms));
            }
        }
        return result;
    }

    static String agreementStatus(PriceContract c, LocalDate today) {
        if (c.isEnded() || c.getValidTo().isBefore(today)) {
            return "EXPIRED";
        }
        return c.getValidTo().isAfter(today.plusDays(EXPIRING_DAYS)) ? "ACTIVE" : "EXPIRING";
    }
}
