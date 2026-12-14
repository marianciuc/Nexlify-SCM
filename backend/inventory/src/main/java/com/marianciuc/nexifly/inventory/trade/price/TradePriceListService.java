package com.marianciuc.nexifly.inventory.trade.price;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductService;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.PriceItemInput;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.PriceItemView;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.PriceListInput;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.PriceListRow;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.PriceListView;

/** Price lists of the caller's company: tiers per product in base units, replaced as a set on every save. */
@Service
public class TradePriceListService {

    private static final int MAX_SIZE = 200;

    private final TradePriceListRepository lists;
    private final TradePriceListItemRepository items;
    private final ProductService products;
    private final Clock clock;

    public TradePriceListService(TradePriceListRepository lists, TradePriceListItemRepository items,
                                 ProductService products, Clock clock) {
        this.lists = lists;
        this.items = items;
        this.products = products;
        this.clock = clock;
    }

    /** {@code status}: ACTIVE (default), ARCHIVED or ALL. */
    @Transactional(readOnly = true)
    public Page<PriceListRow> search(String q, String status, Pageable pageable) {
        String wanted = status == null || status.isBlank() ? "ACTIVE" : status.trim().toUpperCase(Locale.ROOT);
        if ("ALL".equals(wanted)) {
            wanted = "";
        } else if (!"ACTIVE".equals(wanted) && !"ARCHIVED".equals(wanted)) {
            throw new BadRequestException("status must be ACTIVE, ARCHIVED or ALL");
        }
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_");
        Pageable bounded = PageRequest.of(Math.max(0, pageable.getPageNumber()),
                Math.min(MAX_SIZE, Math.max(1, pageable.getPageSize())), pageable.getSort());
        Page<TradePriceList> found = lists.search(Caller.companyId(), "%" + needle + "%", wanted, bounded);
        Map<UUID, Long> counts = items.findByPriceListIdIn(found.getContent().stream().map(TradePriceList::getId)
                .toList()).stream().collect(Collectors.groupingBy(TradePriceListItem::getPriceListId,
                Collectors.counting()));
        return new PageImpl<>(found.getContent().stream().map(l -> new PriceListRow(l.getId().toString(), l.getName(),
                l.getValidFrom(), l.getValidTo(), l.isActive(), counts.getOrDefault(l.getId(), 0L).intValue())).toList(),
                bounded, found.getTotalElements());
    }

    @Transactional(readOnly = true)
    public PriceListView get(UUID id) {
        return view(require(Caller.companyId(), id));
    }

    @Transactional
    public PriceListView create(PriceListInput in) {
        TradePriceList list = new TradePriceList();
        list.setId(UUID.randomUUID());
        list.setCompanyId(Caller.companyId());
        list.setCreatedAt(clock.instant());
        apply(list, in);
        return view(save(list, in));
    }

    @Transactional
    public PriceListView update(UUID id, PriceListInput in) {
        TradePriceList list = lists.findForUpdate(id, Caller.companyId()).orElseThrow(TradePriceListService::notFound);
        apply(list, in);
        return view(save(list, in));
    }

    @Transactional
    public PriceListView archive(UUID id) {
        TradePriceList list = require(Caller.companyId(), id);
        if (list.isActive()) {
            list.setActive(false);
            list.setUpdatedAt(clock.instant());
            lists.saveAndFlush(list);
        }
        return view(list);
    }

    /** The company's price list (any state); another company's id is 404 as well. */
    @Transactional(readOnly = true)
    public TradePriceList require(UUID companyId, UUID id) {
        return lists.findByIdAndCompanyId(id, companyId).orElseThrow(TradePriceListService::notFound);
    }

    /** Parses a path id: a malformed one cannot exist, so it is the same 404 as a foreign id. */
    public static UUID id(String raw) {
        try {
            return Ids.uuid(raw);
        } catch (NotFoundException e) {
            throw notFound();
        }
    }

    // ------------------------------------------------------------------------------------------ internals

    private static NotFoundException notFound() {
        return new NotFoundException("PRICE_LIST_NOT_FOUND", "Price list not found");
    }

    private void apply(TradePriceList list, PriceListInput in) {
        String name = in.name() == null ? "" : in.name().trim();
        if (name.isEmpty()) {
            throw new BadRequestException("name is required");
        }
        if (name.length() > 128) {
            throw new BadRequestException("name is longer than 128 characters");
        }
        PriceRules.period(in.validFrom(), in.validTo());
        if (lists.existsByCompanyIdAndNameAndIdNot(list.getCompanyId(), name, list.getId())) {
            throw nameExists(name);
        }
        list.setName(name);
        list.setValidFrom(in.validFrom());
        list.setValidTo(in.validTo());
        if (in.active() != null) {
            list.setActive(in.active());
        }
    }

    private TradePriceList save(TradePriceList list, PriceListInput in) {
        List<TradePriceListItem> rows = rows(list, in.items());
        list.setUpdatedAt(clock.instant());
        try {
            lists.saveAndFlush(list);
        } catch (DataIntegrityViolationException e) {
            if (isNameDuplicate(e)) {
                throw nameExists(list.getName());
            }
            throw e;
        }
        items.deleteByPriceListId(list.getId());
        items.saveAll(rows);
        items.flush();
        return list;
    }

    /** A unique violation of the name constraint: by the constraint name Hibernate reports, or SQLState 23505 below it. */
    static boolean isNameDuplicate(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof org.hibernate.exception.ConstraintViolationException cve
                    && "uq_trade_price_lists_company_name".equalsIgnoreCase(cve.getConstraintName())) {
                return true;
            }
            if (t instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    private List<TradePriceListItem> rows(TradePriceList list, List<PriceItemInput> input) {
        List<PriceItemInput> in = input == null ? List.of() : input;
        PriceRules.sizeOk(in.size());
        Set<String> seen = new HashSet<>();
        List<TradePriceListItem> rows = new ArrayList<>(in.size());
        for (PriceItemInput item : in) {
            if (item == null) {
                throw new BadRequestException("items must not contain null");
            }
            TradePriceListItem row = new TradePriceListItem();
            row.setId(UUID.randomUUID());
            row.setPriceListId(list.getId());
            row.setProductId(PriceRules.productId(item.productId()));
            row.setMinQty(PriceRules.minQty(item.minQty()));
            row.setNetPrice(PriceRules.netPrice(item.netPrice()));
            if (!seen.add(row.getProductId() + "/" + row.getMinQty())) {
                throw PriceRules.tier("minQty", "Two tiers of one product share minQty " + row.getMinQty());
            }
            rows.add(row);
        }
        PriceRules.products(products, list.getCompanyId(), rows.stream().map(TradePriceListItem::getProductId)
                .toList());
        return rows;
    }

    private static ConflictException nameExists(String name) {
        return new ConflictException("PRICE_LIST_NAME_EXISTS", "A price list named " + name + " already exists");
    }

    private PriceListView view(TradePriceList list) {
        List<TradePriceListItem> rows = items.findByPriceListIdOrderByMinQtyAsc(list.getId());
        Map<UUID, Product> byId = rows.isEmpty() ? Map.of()
                : PriceRules.products(products, list.getCompanyId(), rows.stream().map(TradePriceListItem::getProductId)
                        .toList());
        List<PriceItemView> views = rows.stream()
                .sorted(Comparator.comparing((TradePriceListItem r) -> byId.get(r.getProductId()).getSku())
                        .thenComparing(TradePriceListItem::getMinQty))
                .map(r -> new PriceItemView(r.getProductId().toString(), byId.get(r.getProductId()).getSku(),
                        byId.get(r.getProductId()).getName(), r.getMinQty(), r.getNetPrice())).toList();
        return new PriceListView(list.getId().toString(), list.getName(), list.getValidFrom(), list.getValidTo(),
                list.isActive(), views);
    }
}
