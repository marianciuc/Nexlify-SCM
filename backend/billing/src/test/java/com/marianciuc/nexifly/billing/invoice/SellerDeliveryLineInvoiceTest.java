package com.marianciuc.nexifly.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.billing.commission.CommissionCalculator;
import com.marianciuc.nexifly.billing.messaging.Commands;

import tools.jackson.databind.json.JsonMapper;

/**
 * WS-6 §5.13 / example §14.2, billing side (billing code unchanged): the IssueInvoices orders sends for a seller-carried
 * order gives one GOODS invoice netto 258,48 / VAT 59,45 / brutto 317,93 with the delivery line at 0 % commission,
 * and no TRANSPORT invoice.
 */
class SellerDeliveryLineInvoiceTest {

    static final String PAYLOAD = """
            {"orderId":"00000000-0000-0000-00a0-202612000142","orderNumber":"ZAM/2026/12/0142",
             "seller":{"companyId":"00000000-0000-0000-0000-000000000030"},"buyer":{"companyId":"00000000-0000-0000-0000-000000000010"},
             "lines":[{"offerId":"off-cement","name":"Cement CEM II 25 kg","qty":10,"unit":"szt.",
                       "unitPriceNet":{"amount":"18.00","currency":"PLN"},"vatRate":23,"lineNet":{"amount":"180.00","currency":"PLN"},
                       "commissionRatePct":5,"commissionNet":{"amount":"9.00","currency":"PLN"},"lineVat":{"amount":"41.40","currency":"PLN"}},
                      {"offerId":"DELIVERY","productId":null,"sku":null,
                       "name":"Dostawa transportem sprzedawcy — zamówienie ZAM/2026/12/0142","qty":1,
                       "unitPriceNet":{"amount":"78.48","currency":"PLN"},"vatRate":23,"lineNet":{"amount":"78.48","currency":"PLN"},
                       "priceSource":null,"unit":"usł.","commissionRatePct":0,"commissionNet":{"amount":"0.00","currency":"PLN"},
                       "lineVat":{"amount":"18.05","currency":"PLN"}}],
             "delivery":{"priceNet":{"amount":"0.00","currency":"PLN"},"vatRate":23},
             "goodsNet":{"amount":"180.00","currency":"PLN"},"vat":{"amount":"59.45","currency":"PLN"},
             "totalGross":{"amount":"317.93","currency":"PLN"},"commission":{"ratePct":5,"net":{"amount":"9.00","currency":"PLN"}},
             "saleDate":"2026-12-10","paymentDueAt":"2026-12-12T10:00:00Z","expectedInvoiceKinds":["GOODS"],
             "deliveryMode":"SELLER"}
            """;

    @Test
    void example14_2GoodsInvoiceWithSellerDeliveryLine() {
        Commands.IssueInvoices cmd = Commands.issueInvoices(JsonMapper.builder().build().readTree(PAYLOAD));

        assertThat(cmd.expectsTransport()).isFalse();
        assertThat(cmd.deliveryPriceNet()).isEqualByComparingTo("0.00");
        assertThat(cmd.lines()).hasSize(2);
        Commands.Line delivery = cmd.lines().get(1);
        assertThat(delivery.unit()).isEqualTo("usł.");
        assertThat(delivery.commissionRatePct()).isEqualByComparingTo("0");

        List<InvoiceCalculator.LineInput> in = cmd.lines().stream()
                .map(l -> new InvoiceCalculator.LineInput(l.sku(), l.name(), l.quantity(), l.unit(), l.unitPriceNet(),
                        l.vatRate(), l.categoryId(), l.commissionRatePct()))
                .toList();
        InvoiceCalculator.Totals goods = InvoiceCalculator.calculate(in);
        assertThat(goods.net()).isEqualByComparingTo("258.48");
        assertThat(goods.vat()).isEqualByComparingTo("59.45");
        assertThat(goods.gross()).isEqualByComparingTo("317.93");
        assertThat(goods.gross()).isEqualByComparingTo(cmd.totalGross()); // no "totalGross ≠ billing gross" warning

        // commission: orders' net wins; billing's own computation agrees (delivery line at 0 %)
        assertThat(cmd.commissionNet()).isEqualByComparingTo("9.00");
        CommissionCalculator.Result c = CommissionCalculator.forOrder(cmd.lines().stream()
                .map(l -> new CommissionCalculator.Line(l.quantity().multiply(l.unitPriceNet()), l.commissionRatePct()))
                .toList(), new BigDecimal("3.00"), new BigDecimal("1.00"));
        assertThat(c.commission()).isEqualByComparingTo("9.00");
    }
}
