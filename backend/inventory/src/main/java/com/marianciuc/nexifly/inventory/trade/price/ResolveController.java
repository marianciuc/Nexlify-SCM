package com.marianciuc.nexifly.inventory.trade.price;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.ResolveRequest;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.ResolvedLine;

/** Price resolution for order lines; readable by {@code TRADE_READ}, the price keys are cut for a plain operator. */
@RestController
@RequestMapping("/api/v1/inventory/trade-prices")
public class ResolveController {

    private final TradePriceService service;

    public ResolveController(TradePriceService service) {
        this.service = service;
    }

    @PostMapping("/resolve")
    @PreAuthorize(Roles.TRADE_READ)
    public List<ResolvedLine> resolve(@RequestBody ResolveRequest request) {
        if (request == null) {
            throw new BadRequestException("Request body is required");
        }
        return service.resolve(request.counterpartyId(), request.date(), request.lines());
    }
}
