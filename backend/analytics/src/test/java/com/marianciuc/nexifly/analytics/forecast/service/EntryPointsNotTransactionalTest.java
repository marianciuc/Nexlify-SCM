package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

/** Plan decision 8: the snapshot HTTP call never runs inside a transaction, so the entry points are not transactional. */
class EntryPointsNotTransactionalTest {

    @Test
    void runServiceAndJobAreNotTransactional() {
        for (Class<?> c : List.of(ForecastRunService.class, ForecastJob.class, StockHealthService.class,
                PurchasePriceService.class, CostService.class, ProductSalesService.class)) {
            assertThat(c.isAnnotationPresent(Transactional.class)).as(c.getSimpleName()).isFalse();
            List<String> transactional = Arrays.stream(c.getDeclaredMethods())
                    .filter(m -> m.isAnnotationPresent(Transactional.class))
                    .map(Method::getName).toList();
            assertThat(transactional).as(c.getSimpleName()).isEmpty();
        }
    }
}
