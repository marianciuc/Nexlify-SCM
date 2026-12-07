package com.marianciuc.nexifly.inventory.trade.purchase;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The default purchase price of a product per base unit: the latest non-reversed purchase fact of this supplier, else
 * the latest of any supplier of the company. There is no other fallback (no sale price, no unit cost).
 */
@Component
public class LastPurchasePrice {

    private final NamedParameterJdbcTemplate jdbc;

    public LastPurchasePrice(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<BigDecimal> find(UUID companyId, UUID counterpartyId, UUID productId) {
        return jdbc.query("""
                SELECT amount_net, base_quantity FROM trade_line_facts
                WHERE company_id = :company AND product_id = :product AND kind = 'PURCHASE'
                  AND reversed_at IS NULL AND base_quantity > 0
                ORDER BY (counterparty_id = :cp) DESC, posted_at DESC, document_line_id
                LIMIT 1
                """, new MapSqlParameterSource("company", companyId).addValue("product", productId)
                .addValue("cp", counterpartyId), rs -> rs.next()
                ? Optional.of(rs.getBigDecimal("amount_net").divide(BigDecimal.valueOf(rs.getInt("base_quantity")), 4,
                        RoundingMode.HALF_EVEN))
                : Optional.empty());
    }
}
