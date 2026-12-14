package com.marianciuc.nexifly.logistic.courier.inpost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Duration;

import com.marianciuc.nexifly.logistic.courier.CarrierPort.Address;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ParcelRequest;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ProviderParcel;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.Receiver;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ServiceType;
import com.marianciuc.nexifly.logistic.courier.CourierProperties;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * WS-7: the real InPost ShipX sandbox. Excluded from {@code test}/{@code check}; run with {@code ./gradlew liveTest}.
 * Skipped unless {@code INPOST_SHIPX_TOKEN} and {@code INPOST_SHIPX_ORGANIZATION_ID} are in the environment (the host is
 * {@code INPOST_SHIPX_BASE_URL}, default the sandbox). Creates one courier shipment, reads it back and cancels it.
 */
@Tag("live")
class LiveInPostSmokeTest {

    @Test
    void createReadAndCancelAShipmentInTheSandbox() {
        String token = System.getenv("INPOST_SHIPX_TOKEN");
        String org = System.getenv("INPOST_SHIPX_ORGANIZATION_ID");
        assumeTrue(token != null && !token.isBlank() && org != null && !org.isBlank(),
                "INPOST_SHIPX_TOKEN / INPOST_SHIPX_ORGANIZATION_ID not set");
        String base = System.getenv().getOrDefault("INPOST_SHIPX_BASE_URL", "https://sandbox-api-shipx-pl.easypack24.net");
        InPostShipXCarrier carrier = new InPostShipXCarrier(new CourierProperties.InPost(base, token, org,
                Duration.ofSeconds(10), Duration.ofSeconds(30)));

        ProviderParcel created = carrier.createShipment(new ParcelRequest(ServiceType.COURIER, "A", 1000,
                new Receiver(null, "Jan", "Testowy", "test@example.pl", "600100200"), null,
                new Address("Cybernetyki", "10", "Warszawa", "02-677"), "NEXLIFY-LIVE-SMOKE", null));
        System.out.println("INPOST LIVE create: " + created);
        assertThat(created.providerId()).isNotBlank();

        ProviderParcel read = carrier.getStatus(created.providerId());
        System.out.println("INPOST LIVE status: " + read);
        assertThat(read.providerId()).isEqualTo(created.providerId());

        carrier.cancel(created.providerId());
    }
}
