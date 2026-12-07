package com.marianciuc.nexifly.inventory.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import com.marianciuc.nexifly.inventory.common.TradePriceVisibility;

/**
 * Guards every later WS-2 DTO: each money-like component of EVERY record in {@code partner} and {@code trade} must be
 * cut by {@link TradePriceFieldsAdvice} or {@link CostFieldsAdvice}. An empty scan (packages not created yet) passes;
 * {@link #scannerFindsRecordsWithMoneyInAnExistingPackage()} proves the scanner itself works.
 */
class EveryMoneyComponentOfTradeDtosIsGuardedTest {

    private static final String BASE = "com/marianciuc/nexifly/inventory/";
    private static final Set<String> MONEY_TOKENS = Set.of("price", "net", "gross", "vat", "amount", "total", "cost",
            "margin", "revenue", "discount", "turnover");
    private static final Set<String> ALLOWED =
            Set.of("vatRate", "vatStatus", "paymentTermDays", "priceListId", "minQty", "totalElements", "totalPages");
    /**
     * Fully qualified names of records that are never serialised to a client (internal carriers). Every entry needs a
     * reason in a comment next to it.
     */
    private static final Set<String> NEVER_SERIALISED = Set.of(
            // pure input of PriceResolver, built inside TradePriceService and never a request or response body
            "com.marianciuc.nexifly.inventory.trade.price.PriceResolver$ResolveInput",
            // sums read from one SQL row inside TradeReportService and turned into the report totals; never returned
            "com.marianciuc.nexifly.inventory.trade.report.TradeReportService$Totals",
            // payload of a billing event read from Kafka by InvoiceEventsListener (WS-4: its gross moves advance_gross);
            // only ever deserialised, never a response body
            "com.marianciuc.nexifly.inventory.trade.sales.InvoiceEventsListener$Payload");

    @Test
    void everyMoneyComponentIsInAGuardedSetOrAllowListed() throws Exception {
        Set<String> guarded = new HashSet<>(TradePriceVisibility.TRADE_PRICE_KEYS);
        guarded.addAll(CostFieldsAdvice.COST_KEYS);
        guarded.addAll(ALLOWED);
        List<String> unguarded = new ArrayList<>();
        for (Class<?> type : records("partner", "trade")) {
            if (NEVER_SERIALISED.contains(type.getName())) {
                continue;
            }
            for (RecordComponent c : type.getRecordComponents()) {
                String name = c.getName();
                boolean forbidden = name.equals("price") || name.equals("value");
                boolean money = c.getType() == BigDecimal.class || hasMoneyToken(name);
                if (forbidden || money && !guarded.contains(name)) {
                    unguarded.add(type.getName() + "#" + name);
                }
            }
        }
        assertThat(unguarded)
                .as("money components outside TRADE_PRICE_KEYS, COST_KEYS and the allow-list, or named price/value")
                .isEmpty();
    }

    @Test
    void scannerFindsRecordsWithMoneyInAnExistingPackage() throws Exception {
        List<Class<?>> found = records("product", "stock");
        assertThat(found).isNotEmpty();
        assertThat(found).anyMatch(t -> {
            for (RecordComponent c : t.getRecordComponents()) {
                if (c.getType() == BigDecimal.class) {
                    return true;
                }
            }
            return false;
        });
    }

    @Test
    void moneyTokenMatchingIsCamelCaseAware() {
        assertThat(hasMoneyToken("netPrice")).isTrue();
        assertThat(hasMoneyToken("vatStatus")).isTrue();
        assertThat(hasMoneyToken("activated")).isFalse();
        assertThat(hasMoneyToken("internalNote")).isFalse();
    }

    private static boolean hasMoneyToken(String name) {
        for (String token : name.split("(?<=[a-z0-9])(?=[A-Z])")) {
            if (MONEY_TOKENS.contains(token.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    private static List<Class<?>> records(String... packages) throws IOException, ClassNotFoundException {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        List<Class<?>> out = new ArrayList<>();
        for (String pkg : packages) {
            for (Resource r : resolver.getResources("classpath*:" + BASE + pkg + "/**/*.class")) {
                String path = r.getURL().toString();
                String name = path.substring(path.indexOf(BASE)).replace('/', '.').replaceAll("\\.class$", "");
                Class<?> type = Class.forName(name, false,
                        EveryMoneyComponentOfTradeDtosIsGuardedTest.class.getClassLoader());
                if (type.isRecord()) {
                    out.add(type);
                }
            }
        }
        return out;
    }
}
