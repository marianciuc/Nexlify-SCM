package com.marianciuc.nexifly.inventory.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** SCR-205 markup rules and SCR-205.02 "Przelicz ceny" (reprice offers priced by rule). */
@Service
public class MarkupRuleService {

    private static final Set<String> SCOPES = Set.of("category", "product", "all");

    private final MarkupRuleRepository rules;
    private final OfferRepository offers;
    private final PricingSupport support;

    public MarkupRuleService(MarkupRuleRepository rules, OfferRepository offers, PricingSupport support) {
        this.rules = rules;
        this.offers = offers;
        this.support = support;
    }

    static PricingDtos.MarkupRuleDto toDto(MarkupRule r) {
        return new PricingDtos.MarkupRuleDto(r.getId().toString(), r.getScope(), r.getTarget(),
                r.getMarkupPct().doubleValue(), r.getMinMarginPct().doubleValue(), r.getRounding(),
                Dec.money(r.getExampleCost()));
    }

    @Transactional(readOnly = true)
    public List<PricingDtos.MarkupRuleDto> list() {
        return rules.findBySellerCompanyIdOrderByCreatedAtAscIdAsc(Caller.companyId()).stream()
                .map(MarkupRuleService::toDto).toList();
    }

    @Transactional
    public PricingDtos.MarkupRuleDto create(PricingDtos.SaveMarkupRuleInput input) {
        MarkupRule rule = new MarkupRule();
        rule.setId(UUID.randomUUID());
        rule.setSellerCompanyId(Caller.companyId());
        rule.setCreatedAt(support.now());
        apply(rule, input);
        return toDto(rules.save(rule));
    }

    @Transactional
    public PricingDtos.MarkupRuleDto update(String id, PricingDtos.SaveMarkupRuleInput input) {
        MarkupRule rule = rules.findByIdAndSellerCompanyId(Ids.uuid(id), Caller.companyId())
                .orElseThrow(() -> new NotFoundException("Markup rule not found"));
        apply(rule, input);
        return toDto(rules.save(rule));
    }

    private void apply(MarkupRule rule, PricingDtos.SaveMarkupRuleInput input) {
        if (input == null || input.scope() == null || !SCOPES.contains(input.scope())) {
            throw new ValidationException("MARKUP_RULE_INVALID", "scope must be category, product or all");
        }
        if (input.rounding() == null || !PricingMath.ROUNDINGS.contains(input.rounding())) {
            throw new ValidationException("MARKUP_RULE_INVALID", "rounding must be 0.01, 0.05, 0.10 or 1.00");
        }
        if (input.markupPct() == null || input.markupPct() < 0 || input.markupPct() > 10_000) {
            throw new ValidationException("MARKUP_RULE_INVALID", "markupPct must be ≥ 0");
        }
        if (input.minMarginPct() == null || input.minMarginPct() >= 100) {
            throw new ValidationException("MARKUP_RULE_INVALID", "minMarginPct is required (< 100)");
        }
        // DLG-205: the minimum margin cannot go below the platform minimum (5 %).
        if (BigDecimal.valueOf(input.minMarginPct()).compareTo(PricingMath.MIN_MARGIN_PCT) < 0) {
            throw new ValidationException("MARGIN_BELOW_MIN", "minMarginPct");
        }
        String target = input.target() == null || input.target().isBlank() ? null : input.target().strip();
        switch (input.scope()) {
            case "all" -> target = null;
            case "category" -> {
                if (target == null) {
                    throw new ValidationException("MARKUP_RULE_INVALID", "target (category) is required");
                }
            }
            case "product" -> target = support.ownOfferRef(target).getId().toString();
            default -> throw new IllegalStateException();
        }
        BigDecimal example = input.exampleCost() == null || input.exampleCost().isBlank()
                ? BigDecimal.ZERO : Dec.parse(input.exampleCost(), "exampleCost");
        rule.setScope(input.scope());
        rule.setTarget(target);
        rule.setMarkupPct(BigDecimal.valueOf(input.markupPct()).setScale(2, RoundingMode.HALF_UP));
        rule.setMinMarginPct(BigDecimal.valueOf(input.minMarginPct()).setScale(2, RoundingMode.HALF_UP));
        rule.setRounding(input.rounding());
        rule.setExampleCost(example.setScale(2, RoundingMode.HALF_UP));
        rule.setUpdatedAt(support.now());
    }

    /**
     * Offers priced by rule (price source MARKUP_RULE, not archived) get cost × (1 + k), never below the rule's
     * minimum margin. Returns the number of rule-priced offers processed (seller-pricing-queries.ts parity).
     */
    @Transactional
    public int reprice() {
        UUID seller = Caller.companyId();
        List<MarkupRule> sellerRules = rules.findBySellerCompanyIdOrderByCreatedAtAscIdAsc(seller);
        List<Offer> ruled = offers.findBySellerCompanyId(seller).stream()
                .filter(o -> "MARKUP_RULE".equals(o.getPriceSource()) && o.getStatus() != OfferStatus.ARCHIVED)
                .toList();
        if (ruled.isEmpty()) {
            return 0;
        }
        Map<UUID, PricingSupport.OfferInfo> infos = support.info(ruled);
        int count = 0;
        for (Offer offer : ruled) {
            MarkupRule rule = PricingMath.ruleFor(offer.getId().toString(), infos.get(offer.getId()).category(), sellerRules);
            if (rule == null) {
                continue;
            }
            BigDecimal price = PricingMath.applyMarkup(offer.getUnitCost(), rule.getMarkupPct(), rule.getRounding());
            if (BigDecimal.valueOf(PricingMath.marginPct(price, offer.getUnitCost())).compareTo(rule.getMinMarginPct()) < 0) {
                price = PricingMath.minPriceFor(offer.getUnitCost(), rule.getMinMarginPct());
            }
            if (price.compareTo(offer.getNetPrice()) != 0 || !"rule".equals(offer.getPriceMode())) {
                support.writeBasePrice(offer, price, "MARKUP_RULE", "rule", "rule");
            }
            count++;
        }
        return count;
    }
}
