package com.marianciuc.nexifly.inventory.trade;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService;
import com.marianciuc.nexifly.inventory.trade.CounterpartySummaryDtos.CounterpartySummary;
import com.marianciuc.nexifly.inventory.trade.CounterpartySummaryDtos.DocRef;
import com.marianciuc.nexifly.inventory.trade.CounterpartySummaryDtos.OrderRef;

/** Open orders, twelve-month turnover and the latest documents and orders of one counterparty of the caller's company. */
@Service
@Transactional(readOnly = true)
public class CounterpartySummaryService {

    private static final int LAST = 10;

    private final CounterpartyService counterparties;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public CounterpartySummaryService(CounterpartyService counterparties, NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.counterparties = counterparties;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public CounterpartySummary summary(UUID counterpartyId) {
        UUID company = Caller.companyId();
        counterparties.require(company, counterpartyId); // 404 for a foreign or unknown id
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("company", company)
                .addValue("cp", counterpartyId).addValue("last", LAST)
                .addValue("since", ZonedDateTime.now(clock.withZone(NexlifyTime.ZONE)).minusMonths(12).toOffsetDateTime());
        long openSales = jdbc.queryForObject("""
                SELECT count(*) FROM sales_orders WHERE company_id = :company AND counterparty_id = :cp
                AND status IN ('CONFIRMED','PARTIALLY_ISSUED')""", p, Long.class);
        long openPurchases = jdbc.queryForObject("""
                SELECT count(*) FROM purchase_orders WHERE company_id = :company AND counterparty_id = :cp
                AND status IN ('SENT','PARTIALLY_RECEIVED')""", p, Long.class);
        BigDecimal turnover = jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount_net), 0) FROM trade_line_facts WHERE company_id = :company
                AND counterparty_id = :cp AND kind = 'SALE' AND reversed_at IS NULL AND posted_at >= :since""", p,
                BigDecimal.class);
        List<DocRef> documents = jdbc.query("""
                SELECT id, number, type, status, doc_date FROM stock_documents
                WHERE owner_company_id = :company AND counterparty_id = :cp
                ORDER BY doc_date DESC, created_at DESC, id LIMIT :last""", p,
                (rs, i) -> new DocRef(rs.getString("id"), rs.getString("number"), rs.getString("type"),
                        rs.getString("status"), rs.getObject("doc_date", LocalDate.class)));
        List<OrderRef> orders = jdbc.query("""
                SELECT id, number, kind, status, order_date FROM (
                    SELECT id::text AS id, number, 'SALES' AS kind, status, order_date, created_at FROM sales_orders
                    WHERE company_id = :company AND counterparty_id = :cp
                    UNION ALL
                    SELECT id::text, number, 'PURCHASE', status, order_date, created_at FROM purchase_orders
                    WHERE company_id = :company AND counterparty_id = :cp) o
                ORDER BY order_date DESC, created_at DESC, id LIMIT :last""", p,
                (rs, i) -> new OrderRef(rs.getString("id"), rs.getString("number"), rs.getString("kind"),
                        rs.getString("status"), rs.getObject("order_date", LocalDate.class)));
        return new CounterpartySummary(counterpartyId, openSales, openPurchases, turnover, documents, orders);
    }
}
