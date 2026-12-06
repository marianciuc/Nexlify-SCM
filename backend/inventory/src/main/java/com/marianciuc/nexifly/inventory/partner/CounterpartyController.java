package com.marianciuc.nexifly.inventory.partner;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.partner.CounterpartyDtos.CounterpartyInput;
import com.marianciuc.nexifly.inventory.partner.CounterpartyDtos.CounterpartyView;
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.RegistryLookupView;

/** The company's counterparties (customers and suppliers of direct sales and purchases). */
@RestController
@RequestMapping("/api/v1/inventory/counterparties")
public class CounterpartyController {

    private final CounterpartyService service;
    private final RegistryLookupService registries;

    public CounterpartyController(CounterpartyService service, RegistryLookupService registries) {
        this.service = service;
        this.registries = registries;
    }

    @GetMapping
    @PreAuthorize(Roles.TRADE_READ)
    public PageResponse<CounterpartyView> list(@RequestParam(required = false) String q,
                                               @RequestParam(required = false) String kind,
                                               @RequestParam(required = false) String status,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int size) {
        Page<CounterpartyView> found = service.search(q, kind, status,
                PageRequest.of(Math.max(0, page), Math.max(1, size), Sort.by("name").and(Sort.by("id"))));
        return new PageResponse<>(found.getContent(), found.getNumber(), found.getSize(), found.getTotalElements(),
                found.getTotalPages());
    }

    /** Registry data for a NIP (always 200; an unreachable registry is {@code UNAVAILABLE}). */
    @GetMapping("/lookup")
    @PreAuthorize(Roles.COUNTERPARTY_WRITE)
    public RegistryLookupView lookup(@RequestParam(required = false) String nip) {
        return registries.lookup(nip);
    }

    @GetMapping("/{id}")
    @PreAuthorize(Roles.TRADE_READ)
    public CounterpartyView get(@PathVariable String id) {
        return service.get(CounterpartyService.id(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.COUNTERPARTY_WRITE)
    public CounterpartyView create(@RequestBody CounterpartyInput input) {
        return service.create(input);
    }

    @PutMapping("/{id}")
    @PreAuthorize(Roles.COUNTERPARTY_WRITE)
    public CounterpartyView update(@PathVariable String id, @RequestBody CounterpartyInput input) {
        return service.update(CounterpartyService.id(id), input);
    }

    @PostMapping("/{id}/archive")
    @PreAuthorize(Roles.COUNTERPARTY_WRITE)
    public CounterpartyView archive(@PathVariable String id) {
        return service.archive(CounterpartyService.id(id));
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(Roles.COUNTERPARTY_WRITE)
    public CounterpartyView restore(@PathVariable String id) {
        return service.restore(CounterpartyService.id(id));
    }
}
