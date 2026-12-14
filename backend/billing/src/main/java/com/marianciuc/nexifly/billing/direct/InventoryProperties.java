package com.marianciuc.nexifly.billing.direct;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** inventory service, source of the sales-order snapshot invoices are issued from. Timeouts: {@code nexlify.http.*}. */
@ConfigurationProperties("billing.inventory")
public record InventoryProperties(@DefaultValue("http://localhost:8083") String baseUrl) {
}
