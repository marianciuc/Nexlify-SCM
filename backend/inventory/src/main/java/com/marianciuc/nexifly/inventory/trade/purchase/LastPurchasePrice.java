package com.marianciuc.nexifly.inventory.trade.purchase;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The default purchase price of a product per base unit: the latest live (non-reversed, positive) purchase fact of this
 * supplier, else the latest of any supplier of the company. Equal timestamps: the higher unit price, then the line id.
 * There is no other fallback (no sale price, no unit cost).
 */
@Component
public class LastPurchasePrice {

    private final NamedParameterJdbcTemplate jdbc;

    public LastPurchasePrice(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<BigDecimal> find(UUID companyId, UUID counterpartyId, UUID productId) {
        return Optional.ofNullable(findAll(companyId, counterpartyId, java.util.List.of(productId)).get(productId));
    }

    /** One query for all products; a product without history is absent from the result. */
    public Map<UUID, BigDecimal> findAll(UUID companyId, UUID counterpartyId, Collection<UUID> productIds) {
        Map<UUID, BigDecimal> out = new HashMap<>();
        if (productIds == null || productIds.isEmpty()) {
            return out;
        }
        jdbc.query("""
                SELECT DISTINCT ON (product_id) product_id, amount_net, base_quantity FROM trade_line_facts
                WHERE company_id = :company AND product_id IN (:products) AND kind = 'PURCHASE'
                  AND reversed_at IS NULL AND base_quantity > 0 AND amount_net > 0
                ORDER BY product_id, (counterparty_id = :cp) DESC, posted_at DESC,
                         amount_net / base_quantity DESC, document_line_id
                """, new MapSqlParameterSource("company", companyId).addValue("products", productIds)
                .addValue("cp", counterpartyId), rs -> {
                    out.put(rs.getObject("product_id", UUID.class), rs.getBigDecimal("amount_net")
                            .divide(BigDecimal.valueOf(rs.getInt("base_quantity")), 4, RoundingMode.HALF_EVEN));
                });
        return out;
    }
}
