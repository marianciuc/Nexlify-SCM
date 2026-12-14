package com.marianciuc.nexifly.orders.agreement;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.orders.config.ActingCompanyFilter;
import com.marianciuc.nexifly.orders.web.Roles;

/**
 * {@code /api/v1/orders/price-agreements} (note 08 §7, vault 24 §5.3).
 * <ul>
 *   <li>{@code POST} — upsert for the integration PRICE import: {@code SYSTEM_INTERNAL} + mandatory
 *       {@code X-Acting-Company-Id} = seller (see {@link ActingCompanyFilter}; the system token's own company must
 *       never become a party). 201 {@code CREATED}, 200 {@code UPDATED}/{@code UNCHANGED}; naturally idempotent by
 *       {@code (buyer, seller, offer, validFrom)}, so no {@code Idempotency-Key}.</li>
 *   <li>{@code GET} — the caller company's agreements (buyer or seller side); also for the system identity with an
 *       acting company.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/orders/price-agreements")
public class PriceAgreementController {

    static final String READERS = "hasAnyRole('SYSTEM_INTERNAL','PURCHASER','COMPANY_ADMIN','SALES_MANAGER')";

    private final PriceAgreementService service;

    public PriceAgreementController(PriceAgreementService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize(Roles.SYSTEM_IMPORT)
    public ResponseEntity<PriceAgreementService.Result> upsert(@RequestBody PriceAgreementService.UpsertRequest body,
            @RequestHeader(value = ActingCompanyFilter.HEADER, required = false) String acting) {
        requireActing(acting);
        PriceAgreementService.Result r = service.upsert(TenantContext.requireCompanyId(), body);
        return ResponseEntity.status(r.outcome() == PriceAgreementService.Outcome.CREATED ? HttpStatus.CREATED
                : HttpStatus.OK).body(r);
    }

    @GetMapping
    @PreAuthorize(READERS)
    public List<PriceAgreementService.View> list(@RequestParam(required = false) String offerId,
            @RequestHeader(value = ActingCompanyFilter.HEADER, required = false) String acting) {
        if (TenantContext.require().hasRole(ActingCompanyFilter.SYSTEM_ROLE)) {
            requireActing(acting);
        }
        return service.ofParty(TenantContext.requireCompanyId(), offerId);
    }

    private static void requireActing(String acting) {
        if (acting == null || acting.isBlank()) {
            throw new DomainException(ErrorCodes.AUTH_REQUIRED, HttpStatus.UNAUTHORIZED,
                    ActingCompanyFilter.HEADER + " required");
        }
    }
}
