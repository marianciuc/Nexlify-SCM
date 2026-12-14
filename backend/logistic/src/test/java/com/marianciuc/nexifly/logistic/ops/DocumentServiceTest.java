package com.marianciuc.nexifly.logistic.ops;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.NumberSequences;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TransportDocumentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code TransportDocumentIssued} is self-contained: it names the parties itself, so notification does not depend on
 * having consumed {@code ShipmentPlanned} (another message key) first.
 */
class DocumentServiceTest {

    static final UUID SELLER_1 = UUID.randomUUID();
    static final UUID SELLER_2 = UUID.randomUUID();
    static final UUID BUYER_1 = UUID.randomUUID();
    static final UUID BUYER_2 = UUID.randomUUID();

    TransportDocumentRepository documents = mock(TransportDocumentRepository.class);
    ShipmentRepository shipments = mock(ShipmentRepository.class);
    NumberSequences sequences = mock(NumberSequences.class);
    LogisticsEventPublisher events = mock(LogisticsEventPublisher.class);
    DocumentService service = new DocumentService(documents, mock(TripRepository.class), sequences, events,
            new LogisticsProperties(java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"), null, null, null, null, null),
            Clock.fixed(Instant.parse("2026-11-27T08:00:00Z"), ZoneOffset.UTC));
    TripEn trip = new TripEn();

    @BeforeEach
    void setUp() {
        trip.setCarrierCompanyId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        trip.setId(UUID.randomUUID());
        trip.setNumber("TR-0001");
        trip.setTripDate(LocalDate.of(2026, 11, 27));
        when(sequences.next(any(), anyString(), anyLong())).thenReturn(7L);
    }

    static ShipmentEn shipment(String number, UUID seller, UUID buyer) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber(number);
        s.setSellerCompanyId(seller);
        s.setBuyerCompanyId(buyer);
        return s;
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> published() {
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(events).publish(eq("TransportDocumentIssued"), eq("Trip"), eq(trip.getId()), captor.capture());
        return captor.getValue();
    }

    @Test
    void partnerNumbersStartAtZeroFloorPlatformKeeps300() {
        service.setShipments(shipments);
        when(shipments.findByTripId(trip.getId())).thenReturn(List.of());
        UUID partner = UUID.randomUUID();
        TripEn partnerTrip = new TripEn();
        partnerTrip.setId(UUID.randomUUID());
        partnerTrip.setNumber("TW-0001");
        partnerTrip.setCarrierCompanyId(partner);
        partnerTrip.setTripDate(LocalDate.of(2026, 12, 8));

        service.issue(partnerTrip, DocumentKind.CMR, null, null, DocumentStatus.ISSUED);
        service.issue(trip, DocumentKind.CMR, null, null, DocumentStatus.ISSUED);

        verify(sequences).next(org.mockito.ArgumentMatchers.argThat(sc -> sc.carrierId().equals(partner)),
                eq("CMR/2026/12"), eq(0L));
        verify(sequences).next(org.mockito.ArgumentMatchers.argThat(sc -> sc.isPlatform()), eq("CMR/2026/11"), eq(300L));
    }

    @Test
    void tripDocumentNamesEverySellerAndBuyerOfTheTrip() {
        service.setShipments(shipments);
        when(shipments.findByTripId(trip.getId())).thenReturn(List.of(shipment("SH-2", SELLER_2, BUYER_1),
                shipment("SH-1", SELLER_1, BUYER_1), shipment("SH-3", SELLER_1, BUYER_2), shipment("SH-4", null, null)));

        service.issue(trip, DocumentKind.CMR, null, null, DocumentStatus.ISSUED);

        Map<String, Object> p = published();
        assertThat(p).containsEntry("number", "CMR/2026/11/0007").containsEntry("kind", "CMR")
                .containsEntry("shipmentId", null).containsEntry("shipmentNumber", null)
                .containsEntry("sellerCompanyIds", List.of(SELLER_1, SELLER_2))
                .containsEntry("buyerCompanyIds", List.of(BUYER_1, BUYER_2));
    }

    @Test
    void directShipmentsAreNotRecipientsOfTripDocuments() {
        service.setShipments(shipments);
        ShipmentEn direct = shipment("SH-D", SELLER_2, BUYER_2);
        direct.setKind(com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind.DIRECT);
        ShipmentEn order = shipment("SH-O", SELLER_1, BUYER_1);
        order.setKind(com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind.ORDER);
        when(shipments.findByTripId(trip.getId())).thenReturn(List.of(direct, order));

        service.issue(trip, DocumentKind.CMR, null, null, DocumentStatus.ISSUED);

        assertThat(published()).containsEntry("sellerCompanyIds", List.of(SELLER_1))
                .containsEntry("buyerCompanyIds", List.of(BUYER_1));
    }

    @Test
    void pureDirectTripHasEmptyRecipientArrays() {
        service.setShipments(shipments);
        ShipmentEn direct = shipment("SH-D", SELLER_2, BUYER_2);
        direct.setKind(com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind.DIRECT);
        when(shipments.findById(direct.getId())).thenReturn(Optional.of(direct));

        service.issue(trip, DocumentKind.POD, null, direct.getId(), DocumentStatus.ISSUED);

        assertThat(published()).containsEntry("sellerCompanyIds", List.of()).containsEntry("buyerCompanyIds", List.of());
    }

    @Test
    void shipmentDocumentNamesItsShipmentOnly() {
        service.setShipments(shipments);
        ShipmentEn s = shipment("SH-9", SELLER_1, BUYER_2);
        when(shipments.findById(s.getId())).thenReturn(Optional.of(s));

        service.issue(trip, DocumentKind.POD, null, s.getId(), DocumentStatus.SIGNED);

        assertThat(published()).containsEntry("number", "POD/2026/11/0007").containsEntry("shipmentId", s.getId())
                .containsEntry("shipmentNumber", "SH-9").containsEntry("sellerCompanyIds", List.of(SELLER_1))
                .containsEntry("buyerCompanyIds", List.of(BUYER_2));
    }

    @Test
    void unknownShipmentOrNoRepositoryGivesEmptyParties() {
        UUID missing = UUID.randomUUID();
        service.issue(trip, DocumentKind.WZ, null, missing, DocumentStatus.APPROVED);
        assertThat(published()).containsEntry("sellerCompanyIds", List.of()).containsEntry("buyerCompanyIds", List.of())
                .containsEntry("shipmentNumber", null);

        service.setShipments(shipments);
        when(shipments.findById(missing)).thenReturn(Optional.empty());
        service.issue(trip, DocumentKind.LOAD_PLAN, null, missing, DocumentStatus.ISSUED);
        verify(shipments).findById(missing);
    }
}
