package com.marianciuc.nexifly.orders.imports;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.orders.config.ActingCompanyFilter;
import com.marianciuc.nexifly.orders.web.Roles;

import tools.jackson.databind.JsonNode;

/**
 * Internal endpoint for the integration service (note 08 §7, flow 44): system identity ({@code SYSTEM_INTERNAL},
 * a verified {@code nexlify-internal} client-credentials JWT) + {@code X-Acting-Company-Id} = buyer (see
 * {@code ActingCompanyFilter}). The header is mandatory: the system token's own {@code company_id} is the platform
 * company and must never become the buyer. End users get 403 (role), the gateway strips the header anyway.
 * 201 + {@code outcome=CREATED} for a new order, 200 + {@code outcome=EXISTING} for a repeated {@code externalRef}.
 */
@RestController
public class OrderImportController {

    private final OrderImportService imports;

    public OrderImportController(OrderImportService imports) {
        this.imports = imports;
    }

    @PostMapping("/api/v1/orders/imports")
    @PreAuthorize(Roles.SYSTEM_IMPORT)
    public ResponseEntity<OrderImportService.ImportResult> importOrder(@RequestBody JsonNode body,
            @RequestHeader(value = ActingCompanyFilter.HEADER, required = false) String acting) {
        CurrentUser caller = TenantContext.require();
        if (acting == null || acting.isBlank()) {
            throw new DomainException(ErrorCodes.AUTH_REQUIRED, HttpStatus.UNAUTHORIZED,
                    ActingCompanyFilter.HEADER + " required");
        }
        OrderImportService.Outcome r = imports.importOrder(caller, TenantContext.requireCompanyId(), body);
        return ResponseEntity.status(r.created() ? HttpStatus.CREATED : HttpStatus.OK).body(r.body());
    }
}
