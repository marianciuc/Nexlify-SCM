package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/** The CSV export cap ({@code billing.settlement.csv-max-rows}, 10 000 in production) at 3 rows. */
@Tag("integration")
@TestPropertySource(properties = "billing.settlement.csv-max-rows=3")
class PaymentJournalExportCapIT extends SettlementItBase {

    private static final LocalDate D7 = LocalDate.of(2026, 12, 7);

    private String[] csvLines(MockHttpServletResponse r) throws Exception {
        return new String(r.getContentAsByteArray(), StandardCharsets.UTF_8).substring(1).split("\r\n");
    }

    @Test
    void exportStopsAtTheCapAndSaysSo() throws Exception {
        today(D7);
        UUID party = counterparty(" =HYPERLINK(\"http://x\")", null, true, false);
        for (int i = 0; i < 3; i++) {
            paid(transfer("IN", party, "1.00", D7));
        }
        MockHttpServletResponse exact = send(get(BASE + "/payment-journal?format=csv"), null, FINANCE)
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("X-Export-Truncated"))
                .andReturn().getResponse();
        String[] lines = csvLines(exact);
        assertThat(lines).hasSize(4);
        // the counterparty name starts with a blank and "=": neutralised, then quoted for its quotes
        assertThat(lines[1]).contains(";\"' =HYPERLINK(\"\"http://x\"\")\";");

        paid(transfer("IN", party, "1.00", D7));
        MockHttpServletResponse cut = send(get(BASE + "/payment-journal?format=csv"), null, FINANCE)
                .andExpect(status().isOk())
                .andExpect(header().string("X-Export-Truncated", "true"))
                .andReturn().getResponse();
        lines = csvLines(cut);
        assertThat(lines).hasSize(4);
        assertThat(lines[1]).startsWith("PB/2026/00004;"); // newest first
        assertThat(body(send(get(BASE + "/payment-journal"), null, FINANCE)).get("totalElements").asLong())
                .isEqualTo(4);
    }
}
