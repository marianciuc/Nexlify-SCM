package com.marianciuc.nexifly.inventory.trade.price;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Request/response shapes of the trade price lists and the individual prices of a counterparty. */
public final class TradePriceDtos {

    private TradePriceDtos() {
    }

    /** {@code active}: null keeps the stored flag (true on create); {@code items} replaces the whole tier set. */
    public record PriceListInput(String name, LocalDate validFrom, LocalDate validTo, Boolean active,
                                 List<PriceItemInput> items) {
    }

    /** {@code minQty} and {@code netPrice} are per base unit of the product; a null {@code minQty} means 1. */
    public record PriceItemInput(UUID productId, Integer minQty, BigDecimal netPrice) {
    }

    public record PriceItemView(String productId, String sku, String name, int minQty, BigDecimal netPrice) {
    }

    public record PriceListView(String id, String name, LocalDate validFrom, LocalDate validTo, boolean active,
                                List<PriceItemView> items) {
    }

    /** A list row without its tiers. */
    public record PriceListRow(String id, String name, LocalDate validFrom, LocalDate validTo, boolean active,
                               int itemCount) {
    }

    public record CounterpartyPriceInput(UUID productId, Integer minQty, BigDecimal netPrice, LocalDate validFrom,
                                         LocalDate validTo) {
    }

    public record CounterpartyPriceView(String productId, String sku, String name, int minQty, BigDecimal netPrice,
                                        LocalDate validFrom, LocalDate validTo) {
    }

    /** {@code date} null = today; {@code unit} blank = the base unit. */
    public record ResolveRequest(UUID counterpartyId, LocalDate date, List<ResolveLineInput> lines) {
    }

    public record ResolveLineInput(UUID productId, String unit, Integer quantity) {
    }

    /**
     * {@code unitNetPrice} is per line unit (base price x factor), null for MANUAL; {@code unitCost} and
     * {@code belowCost} are filled for cost roles only.
     */
    public record ResolvedLine(UUID productId, String unit, int quantity, int baseQuantity, BigDecimal unitNetPrice,
                               String priceSource, BigDecimal discountPct, String vatRate, BigDecimal unitCost,
                               Boolean belowCost) {
    }
}
