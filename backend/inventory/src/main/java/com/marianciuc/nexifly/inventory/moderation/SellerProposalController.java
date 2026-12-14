package com.marianciuc.nexifly.inventory.moderation;

import java.util.List;

import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.Roles;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Seller side of the master catalog (SCR-206…212): search, own proposals, wizard submit (map §3.2). */
@RestController
public class SellerProposalController {

    private final MatchingEngine matching;
    private final ProposalSubmitService submit;
    private final ModerationService moderation;

    public SellerProposalController(MatchingEngine matching, ProposalSubmitService submit,
                                    ModerationService moderation) {
        this.matching = matching;
        this.submit = submit;
        this.moderation = moderation;
    }

    @GetMapping("/api/v1/catalog/master/search")
    @PreAuthorize(Roles.CATALOG_READ)
    public SellerDtos.CatalogSearchResult search(@RequestParam(required = false) String gtin,
                                                 @RequestParam(required = false) String q) {
        return matching.search(gtin, q);
    }

    @GetMapping("/api/v1/catalog/proposals/mine")
    @PreAuthorize(Roles.PROPOSAL_SUBMIT)
    public List<ModerationDtos.SellerProposal> mine() {
        return moderation.mine();
    }

    /** New product (mode 'proposal') → PROVISIONAL_CREATED or IN_REVIEW; emits ProductProposed. */
    @PostMapping("/api/v1/catalog/proposals")
    @PreAuthorize(Roles.PROPOSAL_SUBMIT)
    @ResponseStatus(HttpStatus.CREATED)
    public SellerDtos.SubmitNewProductResult propose(@RequestBody SellerDtos.NewProductDraft draft) {
        return submit.submitProposal(draft);
    }

    /** Offer on an existing master product (mode 'offer') → AUTO_LINKED. */
    @PostMapping("/api/v1/seller/offers")
    @PreAuthorize(Roles.OFFER_WRITE)
    @ResponseStatus(HttpStatus.CREATED)
    public SellerDtos.SubmitNewProductResult createOffer(@RequestBody SellerDtos.NewProductDraft draft) {
        return submit.submitOffer(draft);
    }
}
