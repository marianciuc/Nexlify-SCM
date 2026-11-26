package com.marianciuc.nexifly.inventory.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** SCR-204 price lists (DLG-204: every line is margin-checked against the offer unit cost). */
@Service
public class PriceListService {

    private final PriceListRepository priceLists;
    private final PricingSupport support;

    public PriceListService(PriceListRepository priceLists, PricingSupport support) {
        this.priceLists = priceLists;
        this.support = support;
    }

    static PricingDtos.PriceListDto toDto(PriceList l) {
        return new PricingDtos.PriceListDto(l.getId().toString(), l.getName(), l.buyers(), l.getValidFrom().toString(),
                l.getValidTo() == null ? null : l.getValidTo().toString(), l.isDraft(),
                l.getItems().stream().map(i -> new PricingDtos.PriceListItem(i.getOfferId().toString(),
                        Dec.money(i.getNetPrice()))).toList());
    }

    @Transactional(readOnly = true)
    public List<PricingDtos.PriceListDto> list() {
        return priceLists.findBySellerCompanyIdOrderByCreatedAtAscIdAsc(Caller.companyId()).stream()
                .map(PriceListService::toDto).toList();
    }

    @Transactional
    public PricingDtos.PriceListDto create(PricingDtos.SavePriceListInput input) {
        PriceList list = new PriceList();
        list.setId(UUID.randomUUID());
        list.setSellerCompanyId(Caller.companyId());
        list.setCreatedAt(support.now());
        return save(list, input);
    }

    @Transactional
    public PricingDtos.PriceListDto update(String id, PricingDtos.SavePriceListInput input) {
        PriceList list = priceLists.findByIdAndSellerCompanyId(Ids.uuid(id), Caller.companyId())
                .orElseThrow(() -> new NotFoundException("Price list not found"));
        return save(list, input);
    }

    private PricingDtos.PriceListDto save(PriceList list, PricingDtos.SavePriceListInput input) {
        if (input == null || input.name() == null || input.name().isBlank()) {
            throw new ValidationException("PRICE_LIST_INVALID", "name is required");
        }
        LocalDate from = PricingSupport.date(input.validFrom(), "validFrom", true);
        LocalDate to = PricingSupport.date(input.validTo(), "validTo", false);
        if (to != null && to.isBefore(from)) {
            throw new ValidationException("PRICE_LIST_INVALID", "validTo is before validFrom");
        }
        Map<Offer, BigDecimal> prices = new LinkedHashMap<>();
        Set<UUID> seen = new LinkedHashSet<>();
        List<PriceList.Item> items = new ArrayList<>();
        for (PricingDtos.PriceListItem item : input.items() == null ? List.<PricingDtos.PriceListItem>of() : input.items()) {
            Offer offer = support.ownOfferRef(item.offerId());
            if (!seen.add(offer.getId())) {
                throw new ValidationException("PRICE_LIST_INVALID", "Duplicate offer " + offer.getId());
            }
            BigDecimal price = PricingSupport.price(item.netPrice(), "netPrice");
            prices.put(offer, price);
            items.add(new PriceList.Item(offer.getId(), price));
        }
        List<PricingDtos.MarginViolation> violations = support.violations(prices);
        if (!violations.isEmpty()) {
            throw PricingSupport.marginError(violations);
        }
        list.setName(input.name().strip());
        list.buyers(input.buyers() == null ? List.of()
                : input.buyers().stream().filter(b -> b != null && !b.isBlank()).map(String::strip).distinct().toList());
        list.setValidFrom(from);
        list.setValidTo(to);
        list.setDraft(Boolean.TRUE.equals(input.draft()));
        list.getItems().clear();
        list.getItems().addAll(items);
        list.setUpdatedAt(support.now());
        priceLists.save(list);
        // Offers in an active price list carry the "Cennik" price source (SCR-202).
        if ("ACTIVE".equals(PricingMath.priceListStatus(to, list.isDraft(), support.today()))) {
            for (Offer offer : prices.keySet()) {
                if ("MANUAL".equals(offer.getPriceSource())) {
                    offer.setPriceSource("PRICE_LIST");
                    support.touch(offer, null, null, null);
                }
            }
        }
        return toDto(list);
    }
}
