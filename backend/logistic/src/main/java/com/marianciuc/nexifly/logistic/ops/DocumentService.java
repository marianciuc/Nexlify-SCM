package com.marianciuc.nexifly.logistic.ops;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.NumberSequences;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TransportDocumentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TransportDocumentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transport documents (vault 38 §6, flow 48): CMR + load plan on approval, WZ at pickup, packing list at start,
 * PoD at delivery. Numbers `CMR/yyyy/MM/nnnn`; each issue publishes {@code TransportDocumentIssued}.
 * PDF rendering is out of this lane's scope (numbers and statuses only).
 *
 * <p>The event is self-contained: it names the parties ({@code sellerCompanyIds[]}, {@code buyerCompanyIds[]}, and
 * {@code shipmentNumber} for a shipment document). CMR / load plan are written in the approval transaction right after
 * the trip's {@code ShipmentPlanned} rows, but they travel under another message key (trip vs. shipment), so a
 * consumer cannot rely on having seen {@code ShipmentPlanned} first.
 */
@Service
public class DocumentService {

    private final TransportDocumentRepository documents;
    private final TripRepository trips;
    private final NumberSequences sequences;
    private final LogisticsEventPublisher events;
    private final LogisticsProperties props;
    private final Clock clock;
    /** Setter-injected: keeps the constructor (and the frozen ArchUnit cycle descriptions) unchanged. */
    private ShipmentRepository shipments;

    public DocumentService(TransportDocumentRepository documents, TripRepository trips, NumberSequences sequences,
                           LogisticsEventPublisher events, LogisticsProperties props, Clock clock) {
        this.documents = documents;
        this.trips = trips;
        this.sequences = sequences;
        this.events = events;
        this.props = props;
        this.clock = clock;
    }

    @Autowired
    void setShipments(ShipmentRepository shipments) {
        this.shipments = shipments;
    }

    public TransportDocumentEn issue(TripEn trip, DocumentKind kind, TripStopEn stop, UUID shipmentId,
                                     DocumentStatus status) {
        String prefix = switch (kind) {
            case CMR -> "CMR";
            case LOAD_PLAN -> "PLZ";
            case WZ -> "WZ";
            case PACKING_LIST -> "LP";
            case POD -> "POD";
        };
        String key = String.format("%s/%d/%02d", prefix, trip.getTripDate().getYear(), trip.getTripDate().getMonthValue());
        TransportDocumentEn doc = new TransportDocumentEn();
        doc.setId(UUID.randomUUID());
        CarrierScope carrier = CarrierScope.ofCarrier(trip.getCarrierCompanyId(), props);
        // The platform's numbers continue after 300; a partner's own series starts at 0001.
        long serial = sequences.next(carrier, key, carrier.isPlatform() ? 300 : 0);
        doc.setNumber(key + "/" + String.format("%04d", serial));
        doc.setCarrierCompanyId(trip.getCarrierCompanyId());
        doc.setKind(kind);
        doc.setTripId(trip.getId());
        doc.setStopSeq(stop == null ? null : stop.getSeq());
        doc.setStopName(stop == null ? null : stop.getCompany());
        doc.setShipmentId(shipmentId);
        doc.setStatus(status);
        doc.setCreatedAt(clock.instant());
        documents.save(doc);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentId", doc.getId());
        payload.put("number", doc.getNumber());
        payload.put("kind", kind.name());
        payload.put("tripId", trip.getId());
        payload.put("tripNumber", trip.getNumber());
        payload.put("stop", doc.getStopSeq());
        payload.put("shipmentId", shipmentId);
        List<ShipmentEn> parties = parties(trip, shipmentId);
        payload.put("shipmentNumber", shipmentId == null || parties.isEmpty() ? null : parties.getFirst().getNumber());
        payload.put("sellerCompanyIds", parties.stream().map(ShipmentEn::getSellerCompanyId).filter(Objects::nonNull)
                .distinct().toList());
        payload.put("buyerCompanyIds", parties.stream().map(ShipmentEn::getBuyerCompanyId).filter(Objects::nonNull)
                .distinct().toList());
        payload.put("carrierCompanyId", trip.getCarrierCompanyId());
        events.publish("TransportDocumentIssued", "Trip", trip.getId(), payload);
        return doc;
    }

    /** The shipment of a shipment document, else every shipment on the trip (CMR, load plan). */
    private List<ShipmentEn> parties(TripEn trip, UUID shipmentId) {
        if (shipments == null) {
            return List.of();
        }
        // DIRECT shipments (a partner's own sales) are never recipients of the event: nobody is notified for them
        if (shipmentId != null) {
            return shipments.findById(shipmentId).filter(s -> s.getKind() != ShipmentKind.DIRECT).map(List::of)
                    .orElse(List.of());
        }
        return shipments.findByTripId(trip.getId()).stream().filter(s -> s.getKind() != ShipmentKind.DIRECT).sorted(Comparator.comparing(ShipmentEn::getNumber,
                Comparator.nullsLast(Comparator.naturalOrder()))).toList();
    }

    public void setStatus(UUID tripId, DocumentKind kind, DocumentStatus status) {
        documents.findByTripIdAndKind(tripId, kind).forEach(d -> d.setStatus(status));
    }

    @Transactional(readOnly = true)
    public List<OpsDtos.TransportDocument> list(CarrierScope scope, String tripNumber) {
        List<TripEn> own;
        if (tripNumber == null || tripNumber.isBlank()) {
            own = trips.findByCarrierCompanyIdAndStatusNotOrderByTripDateDescNumberAsc(scope.carrierId(),
                    TripStatus.DRAFT);
        } else {
            own = trips.findByCarrierCompanyIdAndNumber(scope.carrierId(), tripNumber).map(List::of)
                    .orElse(List.of());
        }
        Map<UUID, TripEn> byId = new LinkedHashMap<>();
        own.forEach(t -> byId.put(t.getId(), t));
        if (byId.isEmpty()) {
            return List.of();
        }
        List<OpsDtos.TransportDocument> result = new ArrayList<>();
        documents.findByTripIdInOrderByCreatedAt(byId.keySet()).stream()
                .sorted(Comparator.comparing((TransportDocumentEn d) -> byId.get(d.getTripId()).getTripDate()).reversed()
                        .thenComparing(d -> byId.get(d.getTripId()).getNumber())
                        .thenComparing(TransportDocumentEn::getCreatedAt))
                .forEach(d -> {
                    TripEn t = byId.get(d.getTripId());
                    result.add(new OpsDtos.TransportDocument(d.getId().toString(), d.getNumber(), d.getKind().name(),
                            t.getNumber(), t.getTripDate().toString(), d.getStopSeq(), d.getStopName(),
                            d.getCreatedAt().toString(), d.getStatus().name()));
                });
        return result;
    }
}
