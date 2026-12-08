package com.marianciuc.nexifly.analytics.forecast.web;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.analytics.forecast.service.AnalysisRange;
import com.marianciuc.nexifly.analytics.forecast.service.CostService;
import com.marianciuc.nexifly.analytics.forecast.service.ProductSalesService;
import com.marianciuc.nexifly.analytics.forecast.service.PurchasePriceService;
import com.marianciuc.nexifly.analytics.forecast.service.StockHealthService;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.CostsView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductPrices;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSales;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.PurchasePriceList;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.StockHealthView;
import com.marianciuc.nexifly.commons.context.TenantContext;

/**
 * Stock health, product sales, purchase prices and costs (spec §7.3): on every plan, so there is no FORECAST gate —
 * only the roles. Not transactional; the company always comes from the token.
 */
@RestController
@RequestMapping("/api/v1/analytics")
public class AnalysisController {

    private final StockHealthService stockHealth;
    private final ProductSalesService sales;
    private final PurchasePriceService prices;
    private final CostService costs;

    public AnalysisController(StockHealthService stockHealth, ProductSalesService sales, PurchasePriceService prices,
                              CostService costs) {
        this.stockHealth = stockHealth;
        this.sales = sales;
        this.prices = prices;
        this.costs = costs;
    }

    @GetMapping("/stock-health")
    @PreAuthorize(ForecastRoles.READ)
    public StockHealthView stockHealth(@RequestParam(required = false) Integer deadDays) {
        return CostMask.of(stockHealth.view(TenantContext.requireCompanyId(), deadDays));
    }

    @GetMapping("/products/{productId}/sales")
    @PreAuthorize(ForecastRoles.READ)
    public ProductSales sales(@PathVariable UUID productId, @RequestParam(defaultValue = "52") int weeks) {
        return sales.sales(TenantContext.requireCompanyId(), productId, weeks);
    }

    @GetMapping("/purchase-prices")
    @PreAuthorize(ForecastRoles.READ)
    public PurchasePriceList purchasePrices(@RequestParam(required = false) String from,
                                            @RequestParam(required = false) String to,
                                            @RequestParam(required = false) UUID supplierId) {
        return prices.list(TenantContext.requireCompanyId(), AnalysisRange.parse(from), AnalysisRange.parse(to),
                supplierId);
    }

    @GetMapping("/purchase-prices/{productId}")
    @PreAuthorize(ForecastRoles.READ)
    public ProductPrices purchasePrices(@PathVariable UUID productId) {
        return prices.product(TenantContext.requireCompanyId(), productId);
    }

    @GetMapping("/costs")
    @PreAuthorize(ForecastRoles.COST_READ)
    public CostsView costs(@RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        return costs.costs(TenantContext.requireCompanyId(), AnalysisRange.parse(from), AnalysisRange.parse(to));
    }
}
