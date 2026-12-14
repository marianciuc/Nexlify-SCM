package com.marianciuc.nexifly.inventory.pricing;

import java.util.List;

import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.Roles;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Seller pricing (PF-14, note 35 §7): offer card extras, price lists, markup rules, price contracts. */
@RestController
@RequestMapping("/api/v1/seller")
public class SellerPricingController {

    private final OfferPricingService offerPricing;
    private final PriceListService priceLists;
    private final MarkupRuleService markupRules;
    private final ContractService contracts;

    public SellerPricingController(OfferPricingService offerPricing, PriceListService priceLists,
                                   MarkupRuleService markupRules, ContractService contracts) {
        this.offerPricing = offerPricing;
        this.priceLists = priceLists;
        this.markupRules = markupRules;
        this.contracts = contracts;
    }

    // ---------------------------------------------------------------- offer card (SCR-203)

    @GetMapping("/offers/{offerId}")
    @PreAuthorize(Roles.OFFER_READ)
    public PricingDtos.OfferDetail offerDetail(@PathVariable String offerId) {
        return offerPricing.detail(offerId);
    }

    @PutMapping("/offers/{offerId}/price")
    @PreAuthorize(Roles.OFFER_WRITE)
    public SellerDtos.SellerOffer savePrice(@PathVariable String offerId,
                                            @RequestBody PricingDtos.SaveOfferPriceInput body) {
        return offerPricing.savePrice(offerId, body);
    }

    @PutMapping("/offers/{offerId}/tiers")
    @PreAuthorize(Roles.OFFER_WRITE)
    public SellerDtos.SellerOffer saveTiers(@PathVariable String offerId, @RequestBody PricingDtos.SaveTiersInput body) {
        return offerPricing.saveTiers(offerId, body);
    }

    @PostMapping("/offers/{offerId}/margin-override")
    @PreAuthorize(Roles.MARGIN_OVERRIDE)
    public SellerDtos.SellerOffer overrideMargin(@PathVariable String offerId,
                                                 @RequestBody PricingDtos.OverrideMarginInput body) {
        return offerPricing.overrideMargin(offerId, body);
    }

    @PutMapping("/offers/{offerId}/packaging")
    @PreAuthorize(Roles.OFFER_WRITE)
    public SellerDtos.SellerOffer savePackaging(@PathVariable String offerId,
                                                @RequestBody PricingDtos.SavePackagingInput body) {
        return offerPricing.savePackaging(offerId, body);
    }

    // ---------------------------------------------------------------- price lists (SCR-204)

    @GetMapping("/price-lists")
    @PreAuthorize(Roles.OFFER_READ)
    public List<PricingDtos.PriceListDto> priceLists() {
        return priceLists.list();
    }

    @PostMapping("/price-lists")
    @PreAuthorize(Roles.OFFER_WRITE)
    public PricingDtos.PriceListDto createPriceList(@RequestBody PricingDtos.SavePriceListInput body) {
        return priceLists.create(body);
    }

    @PutMapping("/price-lists/{id}")
    @PreAuthorize(Roles.OFFER_WRITE)
    public PricingDtos.PriceListDto updatePriceList(@PathVariable String id,
                                                    @RequestBody PricingDtos.SavePriceListInput body) {
        return priceLists.update(id, body);
    }

    // ---------------------------------------------------------------- markup rules (SCR-205)

    @GetMapping("/markup-rules")
    @PreAuthorize(Roles.OFFER_READ)
    public List<PricingDtos.MarkupRuleDto> markupRules() {
        return markupRules.list();
    }

    @PostMapping("/markup-rules")
    @PreAuthorize(Roles.OFFER_WRITE)
    public PricingDtos.MarkupRuleDto createMarkupRule(@RequestBody PricingDtos.SaveMarkupRuleInput body) {
        return markupRules.create(body);
    }

    @PutMapping("/markup-rules/{id}")
    @PreAuthorize(Roles.OFFER_WRITE)
    public PricingDtos.MarkupRuleDto updateMarkupRule(@PathVariable String id,
                                                      @RequestBody PricingDtos.SaveMarkupRuleInput body) {
        return markupRules.update(id, body);
    }

    /** Google-style custom verb; returns the number of offers repriced (bare JSON number). */
    @PostMapping("/markup-rules:reprice")
    @PreAuthorize(Roles.OFFER_WRITE)
    public int reprice() {
        return markupRules.reprice();
    }

    // ---------------------------------------------------------------- contracts (SCR-215/216)

    @GetMapping("/contracts")
    @PreAuthorize(Roles.OFFER_READ)
    public List<PricingDtos.PriceContractDto> contracts() {
        return contracts.list();
    }

    @GetMapping("/contracts/{contractId}")
    @PreAuthorize(Roles.OFFER_READ)
    public PricingDtos.PriceContractDto contract(@PathVariable String contractId) {
        return contracts.get(contractId);
    }

    @PostMapping("/contracts")
    @PreAuthorize(Roles.OFFER_WRITE)
    public PricingDtos.PriceContractDto createContract(@RequestBody PricingDtos.SaveContractInput body) {
        return contracts.create(body);
    }

    @PutMapping("/contracts/{id}")
    @PreAuthorize(Roles.OFFER_WRITE)
    public PricingDtos.PriceContractDto updateContract(@PathVariable String id,
                                                      @RequestBody PricingDtos.SaveContractInput body) {
        return contracts.update(id, body);
    }

    @PostMapping("/contracts/{id}/end")
    @PreAuthorize(Roles.OFFER_WRITE)
    public PricingDtos.PriceContractDto endContract(@PathVariable String id) {
        return contracts.end(id);
    }
}
