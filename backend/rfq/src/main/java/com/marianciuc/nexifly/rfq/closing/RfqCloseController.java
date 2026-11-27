package com.marianciuc.nexifly.rfq.closing;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.rfq.service.BuyerRfqService;
import com.marianciuc.nexifly.rfq.web.Dto;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * {@code POST /api/v1/rfq/{id}/close} — early close by the author (flow 43): PUBLISHED → CLOSED before the deadline,
 * new bids are refused with {@code RFQ_NOT_OPEN}, sellers get {@code RfqClosed{reason=BUYER}}. 409
 * {@code RFQ_INVALID_TRANSITION} in any other status, 404 for a foreign tender. Kept out of {@code web} so that it
 * does not grow the frozen service ↔ web package cycle (T-ARCH-01).
 */
@RestController
@RequestMapping("/api/v1/rfq")
public class RfqCloseController {

    private final BuyerRfqService buyer;

    public RfqCloseController(BuyerRfqService buyer) {
        this.buyer = buyer;
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','PURCHASER')")
    public Dto.BuyerRfq close(@PathVariable String id) {
        UUID rfqId;
        try {
            rfqId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw new NotFoundException("RFQ not found");
        }
        return buyer.get(buyer.closeEarly(TenantContext.requireCompanyId(), rfqId));
    }
}
