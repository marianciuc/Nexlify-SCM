package com.marianciuc.nexifly.logistic.courier.fake;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.courier.CarrierException;
import com.marianciuc.nexifly.logistic.courier.CarrierException.Kind;
import com.marianciuc.nexifly.logistic.courier.CourierStatus;
import com.marianciuc.nexifly.logistic.courier.SimulatableCarrier;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The carrier of the stand and of the tests (WS-7 spec §5.2). It behaves like ShipX: a created parcel has no tracking number
 * until it is "confirmed" (after {@code confirmDelay}), so the platform's asynchronous path is exercised too; later moves
 * are made by hand with {@link #simulate}. State lives in {@code fake_carrier_parcels}, so a restart loses nothing.
 */
public class FakeCarrier implements SimulatableCarrier {

    private static final Set<String> CANCELLABLE = Set.of("created", "offers_prepared", "confirmed");

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Duration confirmDelay;

    public FakeCarrier(JdbcTemplate jdbc, Clock clock, Duration confirmDelay) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.confirmDelay = confirmDelay;
    }

    @Override
    public String code() {
        return "FAKE";
    }

    @Override
    public ProviderParcel createShipment(ParcelRequest request) {
        String id = "fk-" + UUID.randomUUID();
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("INSERT INTO fake_carrier_parcels (provider_id, raw_status, created_at, updated_at) VALUES (?, 'created', ?, ?)",
                id, now, now);
        return new ProviderParcel(id, "created", null);
    }

    @Override
    public ProviderParcel getStatus(String providerShipmentId) {
        Row row = row(providerShipmentId);
        if ("created".equals(row.raw()) && !clock.instant().isBefore(row.createdAt().plus(confirmDelay))) {
            String tracking = "FK" + String.format("%022d", Math.abs(providerShipmentId.hashCode()) * 1000L + 7L);
            jdbc.update("UPDATE fake_carrier_parcels SET raw_status = 'confirmed', tracking_number = ?, updated_at = ? WHERE provider_id = ?",
                    tracking, Timestamp.from(clock.instant()), providerShipmentId);
            return new ProviderParcel(providerShipmentId, "confirmed", tracking);
        }
        return new ProviderParcel(providerShipmentId, row.raw(), row.tracking());
    }

    @Override
    public byte[] getLabel(String providerShipmentId, LabelFormat format) {
        ProviderParcel parcel = getStatus(providerShipmentId);
        if ("created".equals(parcel.rawStatus()) || "canceled".equals(parcel.rawStatus())) {
            throw new CarrierException(Kind.NOT_READY, "Label is not available in status " + parcel.rawStatus());
        }
        List<String> lines = List.of("FAKE CARRIER - TEST LABEL", "Tracking: " + parcel.trackingNumber(),
                "Format: " + format.extension(), "Not valid for transport");
        return switch (format) {
            case PDF -> LabelPdf.render("NEXLIFY TEST LABEL", lines);
            default -> String.join("\n", lines).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        };
    }

    @Override
    public void cancel(String providerShipmentId) {
        Row row = row(providerShipmentId);
        if (!CANCELLABLE.contains(row.raw())) {
            throw new CarrierException(Kind.REJECTED, "invalid_action: shipment is in status " + row.raw());
        }
        jdbc.update("UPDATE fake_carrier_parcels SET raw_status = 'canceled', updated_at = ? WHERE provider_id = ?",
                Timestamp.from(clock.instant()), providerShipmentId);
    }

    @Override
    public void simulate(String providerShipmentId, CourierStatus target) {
        String raw = switch (target) {
            case IN_TRANSIT -> "collected_from_sender";
            case OUT_FOR_DELIVERY -> "out_for_delivery";
            case READY_FOR_PICKUP -> "ready_to_pickup";
            case DELIVERED -> "delivered";
            case RETURNED -> "returned_to_sender";
            default -> throw new CarrierException(Kind.REJECTED, "Cannot simulate " + target);
        };
        // make sure the parcel is confirmed (tracking number assigned) before it moves on
        ProviderParcel current = getStatus(providerShipmentId);
        if ("created".equals(current.rawStatus())) {
            jdbc.update("UPDATE fake_carrier_parcels SET raw_status = 'confirmed', tracking_number = COALESCE(tracking_number, ?) WHERE provider_id = ?",
                    "FK" + String.format("%022d", Math.abs(providerShipmentId.hashCode()) * 1000L + 7L), providerShipmentId);
        }
        jdbc.update("UPDATE fake_carrier_parcels SET raw_status = ?, updated_at = ? WHERE provider_id = ?", raw,
                Timestamp.from(clock.instant()), providerShipmentId);
    }

    private Row row(String id) {
        return jdbc.query("SELECT raw_status, tracking_number, created_at FROM fake_carrier_parcels WHERE provider_id = ?",
                (rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant()), id).stream()
                .findFirst().orElseThrow(() -> new CarrierException(Kind.REJECTED, "Unknown fake parcel"));
    }

    private record Row(String raw, String tracking, Instant createdAt) {
    }
}
