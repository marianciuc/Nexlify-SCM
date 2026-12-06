package com.marianciuc.nexifly.inventory.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import com.marianciuc.nexifly.inventory.common.TradePriceVisibility;

/**
 * Guards every later WS-2 DTO: each money-like record component of the {@code partner} and {@code trade} DTO/view
 * records must be cut by {@link TradePriceFieldsAdvice} or {@link CostFieldsAdvice}. An empty scan (packages not
 * created yet) passes.
 */
class EveryMoneyComponentOfTradeDtosIsGuardedTest {

    private static final String BASE = "com/marianciuc/nexifly/inventory/";
    private static final Pattern MONEY =
            Pattern.compile("(?i).*(price|net|gross|vat|amount|total|cost|margin|revenue|discount|turnover).*");
    private static final Set<String> ALLOWED = Set.of("vatRate", "paymentTermDays", "priceListId", "minQty");

    @Test
    void everyMoneyComponentIsInAGuardedSetOrAllowListed() throws Exception {
        Set<String> guarded = new HashSet<>(TradePriceVisibility.TRADE_PRICE_KEYS);
        guarded.addAll(CostFieldsAdvice.COST_KEYS);
        guarded.addAll(ALLOWED);
        List<String> unguarded = new ArrayList<>();
        for (Class<?> type : dtoRecords("partner", "trade")) {
            for (RecordComponent c : type.getRecordComponents()) {
                boolean money = c.getType() == BigDecimal.class || MONEY.matcher(c.getName()).matches();
                if (money && !guarded.contains(c.getName())) {
                    unguarded.add(type.getName() + "#" + c.getName());
                }
            }
        }
        assertThat(unguarded).as("money components outside TRADE_PRICE_KEYS, COST_KEYS and the allow-list").isEmpty();
    }

    private static List<Class<?>> dtoRecords(String... packages) throws IOException, ClassNotFoundException {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        List<Class<?>> out = new ArrayList<>();
        for (String pkg : packages) {
            for (Resource r : resolver.getResources("classpath*:" + BASE + pkg + "/**/*.class")) {
                String path = r.getURL().toString();
                String name = path.substring(path.indexOf(BASE)).replace('/', '.').replaceAll("\\.class$", "");
                Class<?> type = Class.forName(name, false, EveryMoneyComponentOfTradeDtosIsGuardedTest.class.getClassLoader());
                if (type.isRecord() && (name.contains("Dto") || name.contains("Views"))) {
                    out.add(type);
                }
            }
        }
        return out;
    }
}
