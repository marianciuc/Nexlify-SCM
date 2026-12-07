package com.marianciuc.nexifly.inventory.trade.price;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductService;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.CounterpartyPriceInput;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.CounterpartyPriceView;

/** Individual prices of one counterparty, per base unit; a save replaces the whole set. */
@Service
public class CounterpartyPriceService {

    private final CounterpartyPriceRepository prices;
    private final CounterpartyService counterparties;
    private final ProductService products;

    public CounterpartyPriceService(CounterpartyPriceRepository prices, CounterpartyService counterparties,
                                    ProductService products) {
        this.prices = prices;
        this.counterparties = counterparties;
        this.products = products;
    }

    @Transactional(readOnly = true)
    public List<CounterpartyPriceView> get(UUID counterpartyId) {
        UUID company = Caller.companyId();
        counterparties.require(company, counterpartyId);
        return views(company, prices.findByCounterpartyId(counterpartyId));
    }

    @Transactional
    public List<CounterpartyPriceView> replace(UUID counterpartyId, List<CounterpartyPriceInput> input) {
        UUID company = Caller.companyId();
        counterparties.requireLocked(company, counterpartyId); // concurrent replaces of one set queue up
        List<CounterpartyPriceInput> in = input == null ? List.of() : input;
        PriceRules.sizeOk(in.size());
        Set<String> seen = new HashSet<>();
        List<CounterpartyPrice> rows = new ArrayList<>(in.size());
        for (CounterpartyPriceInput item : in) {
            if (item == null) {
                throw new BadRequestException("prices must not contain null");
            }
            PriceRules.period(item.validFrom(), item.validTo());
            CounterpartyPrice row = new CounterpartyPrice();
            row.setId(UUID.randomUUID());
            row.setCounterpartyId(counterpartyId);
            row.setProductId(PriceRules.productId(item.productId()));
            row.setMinQty(PriceRules.minQty(item.minQty()));
            row.setNetPrice(PriceRules.netPrice(item.netPrice()));
            row.setValidFrom(item.validFrom());
            row.setValidTo(item.validTo());
            if (!seen.add(row.getProductId() + "/" + row.getMinQty() + "/" + row.getValidFrom())) {
                throw PriceRules.tier("minQty", "Two prices of one product share minQty " + row.getMinQty()
                        + " and validFrom");
            }
            rows.add(row);
        }
        PriceRules.products(products, company, rows.stream().map(CounterpartyPrice::getProductId).toList());
        prices.deleteByCounterpartyId(counterpartyId);
        prices.saveAll(rows);
        prices.flush();
        return views(company, rows);
    }

    private List<CounterpartyPriceView> views(UUID company, List<CounterpartyPrice> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, Product> byId = PriceRules.products(products, company,
                rows.stream().map(CounterpartyPrice::getProductId).toList());
        Comparator<CounterpartyPrice> order = Comparator
                .comparing((CounterpartyPrice r) -> byId.get(r.getProductId()).getSku())
                .thenComparing(CounterpartyPrice::getMinQty)
                .thenComparing(CounterpartyPrice::getValidFrom, Comparator.nullsFirst(Comparator.naturalOrder()));
        return rows.stream().sorted(order)
                .map(r -> new CounterpartyPriceView(r.getProductId().toString(), byId.get(r.getProductId()).getSku(),
                        byId.get(r.getProductId()).getName(), r.getMinQty(), r.getNetPrice(), r.getValidFrom(),
                        r.getValidTo())).toList();
    }
}
