package com.marianciuc.nexifly.orders.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.orders.contract.EventContractCatalog.FieldSpec;

import tools.jackson.databind.json.JsonMapper;

/** CT-ORD (vault note 16 §2): the contract docs parse, and the parser reads the required-field notation correctly. */
class EventContractCatalogTest {

    static final Path DOCS = Path.of("../../docs/contracts/events");

    @Test
    void producerTablesOfOrdersAreParsed() {
        var catalog = EventContractCatalog.load(DOCS, OrderEventContractIT.FILES);
        assertThat(catalog.contracts()).containsKeys("OrderSubmitted", "OrderStatusChanged", "OrderCancelled",
                "OrderCompleted", "ReserveStock", "ConfirmReservation", "ConsumeStock", "ReleaseReservation",
                "IssueInvoices", "CancelInvoices", "RefundPayment", "CreateShipments");
        // reply tables (consumer view) are not producer contracts of orders
        assertThat(catalog.contracts()).doesNotContainKeys("StockReserved", "InvoiceIssued", "ShipmentDelivered");

        List<FieldSpec> submitted = catalog.contracts().get("OrderSubmitted");
        assertThat(submitted).filteredOn(FieldSpec::required).extracting(FieldSpec::name)
                .contains("orderId", "orderNumber", "buyerCompanyId", "sellerCompanyId", "source", "lines", "totalGross")
                .doesNotContain("checkoutGroupId", "riskTier");
        FieldSpec lines = submitted.stream().filter(f -> f.name().equals("lines")).findFirst().orElseThrow();
        assertThat(lines.kind()).isEqualTo(FieldSpec.Kind.ARRAY);
        assertThat(lines.nested()).filteredOn(FieldSpec::required).extracting(FieldSpec::name)
                .containsExactly("offerId", "qty", "unitPriceNet", "vatRate", "lineNet", "priceSource");
    }

    @Test
    void violationsReportMissingNestedAndNullRequiredFields() {
        var spec = EventContractCatalog.parseFields(
                "`orderId*`, `reason*` (`A\\|B`), `seller*{companyId*}`, `lines*[{offerId*, sku}]`, `note`");
        var payload = new JsonMapper().readTree("""
                {"orderId": "o-1", "reason": null, "seller": {}, "lines": [{"offerId": "x"}, {"sku": "s"}]}""");
        assertThat(EventContractCatalog.violations("$", spec, payload)).containsExactly(
                "$.reason is required", "$.seller.companyId is required", "$.lines[1].offerId is required");
    }
}
