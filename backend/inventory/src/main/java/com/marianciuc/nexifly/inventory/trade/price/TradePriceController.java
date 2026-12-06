package com.marianciuc.nexifly.inventory.trade.price;

import java.util.List;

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
import com.marianciuc.nexifly.inventory.partner.CounterpartyService;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.CounterpartyPriceInput;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.CounterpartyPriceView;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.PriceListInput;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.PriceListRow;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.PriceListView;

/** Trade price lists and the individual prices of a counterparty. Reads {@code TRADE_READ}, writes {@code SALES_WRITE}. */
@RestController
@RequestMapping("/api/v1/inventory")
public class TradePriceController {

    private final TradePriceListService lists;
    private final CounterpartyPriceService prices;

    public TradePriceController(TradePriceListService lists, CounterpartyPriceService prices) {
        this.lists = lists;
        this.prices = prices;
    }

    @GetMapping("/trade-price-lists")
    @PreAuthorize(Roles.TRADE_READ)
    public PageResponse<PriceListRow> list(@RequestParam(required = false) String q,
                                           @RequestParam(required = false) String status,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        Page<PriceListRow> found = lists.search(q, status,
                PageRequest.of(Math.max(0, page), Math.max(1, size), Sort.by("name").and(Sort.by("id"))));
        return new PageResponse<>(found.getContent(), found.getNumber(), found.getSize(), found.getTotalElements(),
                found.getTotalPages());
    }

    @GetMapping("/trade-price-lists/{id}")
    @PreAuthorize(Roles.TRADE_READ)
    public PriceListView get(@PathVariable String id) {
        return lists.get(TradePriceListService.id(id));
    }

    @PostMapping("/trade-price-lists")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.SALES_WRITE)
    public PriceListView create(@RequestBody PriceListInput input) {
        return lists.create(input);
    }

    @PutMapping("/trade-price-lists/{id}")
    @PreAuthorize(Roles.SALES_WRITE)
    public PriceListView update(@PathVariable String id, @RequestBody PriceListInput input) {
        return lists.update(TradePriceListService.id(id), input);
    }

    @PostMapping("/trade-price-lists/{id}/archive")
    @PreAuthorize(Roles.SALES_WRITE)
    public PriceListView archive(@PathVariable String id) {
        return lists.archive(TradePriceListService.id(id));
    }

    @GetMapping("/counterparties/{id}/prices")
    @PreAuthorize(Roles.TRADE_READ)
    public List<CounterpartyPriceView> prices(@PathVariable String id) {
        return prices.get(CounterpartyService.id(id));
    }

    @PutMapping("/counterparties/{id}/prices")
    @PreAuthorize(Roles.SALES_WRITE)
    public List<CounterpartyPriceView> replacePrices(@PathVariable String id,
                                                     @RequestBody List<CounterpartyPriceInput> input) {
        return prices.replace(CounterpartyService.id(id), input);
    }
}
