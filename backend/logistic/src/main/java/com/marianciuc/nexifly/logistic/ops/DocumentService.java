package com.marianciuc.nexifly.logistic.ops;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.NumberSequences;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.TransportDocumentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.repo.TransportDocumentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transport documents (vault 38 §6, flow 48): CMR + load plan on approval, WZ at pickup, packing list at start,
 * PoD at delivery. Numbers `CMR/yyyy/MM/nnnn`; each issue publishes {@code TransportDocumentIssued}.
 * PDF rendering is out of this lane's scope (numbers and statuses only).
 */
@Service
public class DocumentService {

    private final TransportDocumentRepository documents;
    private final TripRepository trips;
    private final NumberSequences sequences;
    private final LogisticsEventPublisher events;
    private final LogisticsProperties props;
    private final Clock clock;

    public DocumentService(TransportDocumentRepository documents, TripRepository trips, NumberSequences sequences,
                           LogisticsEventPublisher events, LogisticsProperties props, Clock clock) {
        this.documents = documents;
        this.trips = trips;
        this.sequences = sequences;
        this.events = events;
        this.props = props;
        this.clock = clock;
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
        doc.setNumber(key + "/" + String.format("%04d", sequences.next(key, 300)));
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
        events.publish("TransportDocumentIssued", "Trip", trip.getId(), payload);
        return doc;
    }

    public void setStatus(UUID tripId, DocumentKind kind, DocumentStatus status) {
        documents.findByTripIdAndKind(tripId, kind).forEach(d -> d.setStatus(status));
    }

    @Transactional(readOnly = true)
    public List<OpsDtos.TransportDocument> list(String tripNumber) {
        List<TripEn> scope;
        if (tripNumber == null || tripNumber.isBlank()) {
            scope = trips.findByCarrierCompanyIdAndStatusNotOrderByTripDateDescNumberAsc(props.carrierCompanyId(),
                    TripStatus.DRAFT);
        } else {
            scope = trips.findByNumber(tripNumber).map(List::of).orElse(List.of());
        }
        Map<UUID, TripEn> byId = new LinkedHashMap<>();
        scope.forEach(t -> byId.put(t.getId(), t));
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
