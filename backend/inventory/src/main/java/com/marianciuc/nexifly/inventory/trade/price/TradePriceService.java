package com.marianciuc.nexifly.inventory.trade.price;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.CostVisibility;
import com.marianciuc.nexifly.inventory.partner.Counterparty;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductService;
import com.marianciuc.nexifly.inventory.product.UnitService;
import com.marianciuc.nexifly.inventory.trade.price.PriceResolver.ResolveInput;
import com.marianciuc.nexifly.inventory.trade.price.PriceResolver.Resolved;
import com.marianciuc.nexifly.inventory.trade.price.PriceResolver.Tier;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.ResolveLineInput;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.ResolvedLine;

/** Looks up the prices a counterparty gets for products on a date; the order itself is {@link PriceResolver}. */
@Service
public class TradePriceService {

    public static final String PRICE_QUANTITY_INVALID = "PRICE_QUANTITY_INVALID";

    private final CounterpartyPriceRepository individual;
    private final TradePriceListRepository lists;
    private final TradePriceListItemRepository items;
    private final CounterpartyService counterparties;
    private final ProductService products;
    private final UnitService units;
    private final Clock clock;

    public TradePriceService(CounterpartyPriceRepository individual, TradePriceListRepository lists,
                             TradePriceListItemRepository items, CounterpartyService counterparties,
                             ProductService products, UnitService units, Clock clock) {
        this.individual = individual;
        this.lists = lists;
        this.items = items;
        this.counterparties = counterparties;
        this.products = products;
        this.units = units;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<ResolvedLine> resolve(UUID counterpartyId, LocalDate date, List<ResolveLineInput> lines) {
        UUID company = Caller.companyId();
        if (counterpartyId == null) {
            throw new BadRequestException("counterpartyId is required");
        }
        Counterparty counterparty = counterparties.require(company, counterpartyId);
        List<ResolveLineInput> in = lines == null ? List.of() : lines;
        if (in.isEmpty()) {
            return List.of();
        }
        PriceRules.sizeOk(in.size());
        for (ResolveLineInput line : in) {
            if (line == null) {
                throw new BadRequestException("lines must not contain null");
            }
            PriceRules.productId(line.productId());
            if (line.quantity() == null || line.quantity() <= 0) {
                throw new ValidationException(PRICE_QUANTITY_INVALID, "quantity must be greater than 0",
                        List.of(new FieldViolation("quantity", PRICE_QUANTITY_INVALID, "quantity must be greater than 0")));
            }
        }
        LocalDate on = date == null ? LocalDate.now(clock) : date;
        Set<UUID> ids = in.stream().map(ResolveLineInput::productId).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<UUID, Product> found = PriceRules.products(products, company, ids);
        Map<UUID, List<Tier>> own = tiers(individual.findByCounterpartyIdAndProductIdIn(counterpartyId, ids).stream(),
                ids, CounterpartyPrice::getProductId, p -> new Tier(p.getMinQty(), p.getNetPrice(), p.getValidFrom(),
                        p.getValidTo()));
        Map<UUID, List<Tier>> listed = listTiers(company, counterparty, on, ids);
        boolean cost = CostVisibility.canSeeCost();

        List<ResolvedLine> out = new ArrayList<>(in.size());
        Map<UUID, String> labels = new HashMap<>();
        Map<String, Integer> factors = new HashMap<>(); // one conversion per distinct (product, unit) pair
        for (ResolveLineInput line : in) {
            Product product = found.get(line.productId());
            int factor = factors.computeIfAbsent(product.getId() + "/" + line.unit(),
                    k -> factor(product, line.unit(), labels.computeIfAbsent(product.getId(),
                            id -> products.unitLabel(product.getBaseUnit()))));
            int baseQuantity = baseQuantity(line.quantity(), factor);
            Resolved r = PriceResolver.resolve(new ResolveInput(on, baseQuantity, counterparty.getDiscountPct(),
                    own.getOrDefault(product.getId(), List.of()), listed.getOrDefault(product.getId(), List.of()),
                    product.getSalePriceNet()));
            BigDecimal unitPrice = r.unitNetPrice() == null ? null : perLineUnit(r.unitNetPrice(), factor);
            BigDecimal unitCost = null;
            Boolean below = null;
            if (cost && product.getUnitCost() != null && product.getUnitCost().signum() > 0) {
                unitCost = perLineUnit(product.getUnitCost(), factor);
                below = unitPrice == null ? null : unitPrice.compareTo(unitCost) < 0;
            }
            out.add(new ResolvedLine(product.getId(), line.unit(), line.quantity(), baseQuantity, unitPrice,
                    r.priceSource(), r.discountPct(), product.getVatRate(), unitCost, below));
        }
        return out;
    }

    private int factor(Product product, String unit, String label) {
        // probed with one unit: the factor is the same for every quantity of the pair
        return units.toBase(product.getId(), product.getBaseUnit(), label, unit, 1, null).baseQuantity();
    }

    /** Quantity in base units; an overflow is a conversion error, never a 500. */
    private static int baseQuantity(int quantity, int factor) {
        try {
            return Math.multiplyExact(quantity, factor);
        } catch (ArithmeticException e) {
            throw new ValidationException(UnitService.UNIT_CONVERSION_INVALID,
                    "Quantity " + quantity + " is above the supported stock quantity");
        }
    }

    private static BigDecimal perLineUnit(BigDecimal basePrice, int factor) {
        return basePrice.multiply(BigDecimal.valueOf(factor)).setScale(4, RoundingMode.HALF_EVEN);
    }

    /** The tiers of the counterparty's list; empty when it has none, is archived, foreign or out of period. */
    private Map<UUID, List<Tier>> listTiers(UUID company, Counterparty counterparty, LocalDate on, Collection<UUID> ids) {
        if (counterparty.getPriceListId() == null) {
            return Map.of();
        }
        TradePriceList list = lists.findByIdAndCompanyId(counterparty.getPriceListId(), company).orElse(null);
        if (list == null || !list.isActive()
                || list.getValidFrom() != null && list.getValidFrom().isAfter(on)
                || list.getValidTo() != null && list.getValidTo().isBefore(on)) {
            return Map.of();
        }
        return tiers(items.findByPriceListIdAndProductIdIn(list.getId(), ids).stream(), ids,
                TradePriceListItem::getProductId, i -> new Tier(i.getMinQty(), i.getNetPrice(), null, null));
    }

    private static <T> Map<UUID, List<Tier>> tiers(java.util.stream.Stream<T> rows, Collection<UUID> ids,
                                                   java.util.function.Function<T, UUID> product,
                                                   java.util.function.Function<T, Tier> tier) {
        return rows.collect(Collectors.groupingBy(product, Collectors.mapping(tier, Collectors.toList())));
    }
}
