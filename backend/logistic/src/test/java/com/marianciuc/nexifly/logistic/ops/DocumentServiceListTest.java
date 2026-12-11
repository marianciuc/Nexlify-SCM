package com.marianciuc.nexifly.logistic.ops;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Transport document register (SCR-416): numbering per kind, status changes, listing newest trip first. */
class DocumentServiceListTest {

    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final CarrierScope SCOPE = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);
    static final Instant NOW = Instant.parse("2026-11-27T08:00:00Z");

    final TransportDocumentRepository documents = mock(TransportDocumentRepository.class);
    final TripRepository trips = mock(TripRepository.class);
    final NumberSequences sequences = mock(NumberSequences.class);
    final LogisticsEventPublisher events = mock(LogisticsEventPublisher.class);
    final DocumentService service = new DocumentService(documents, trips, sequences, events,
            new LogisticsProperties(CARRIER, null, null, null, null, null), Clock.fixed(NOW, ZoneOffset.UTC));

    TripEn trip(String number, LocalDate date) {
        TripEn t = new TripEn();
        t.setId(UUID.randomUUID());
        t.setNumber(number);
        t.setCarrierCompanyId(CARRIER);
        t.setTripDate(date);
        t.setStatus(TripStatus.APPROVED);
        return t;
    }

    TransportDocumentEn doc(TripEn t, String number, Instant created) {
        TransportDocumentEn d = new TransportDocumentEn();
        d.setId(UUID.randomUUID());
        d.setNumber(number);
        d.setKind(DocumentKind.CMR);
        d.setTripId(t.getId());
        d.setStatus(DocumentStatus.ISSUED);
        d.setCreatedAt(created);
        return d;
    }

    @Test
    void everyKindHasItsOwnNumberPrefixAndTheStopIsRecorded() {
        when(sequences.next(any(), anyString(), anyLong())).thenReturn(3L);
        TripEn t = trip("TR-1", LocalDate.of(2026, 3, 9));
        TripStopEn stop = new TripStopEn();
        stop.setSeq(2);
        stop.setCompany("Agro-Pol");
        Map<DocumentKind, String> expected = Map.of(DocumentKind.CMR, "CMR/2026/03/0003",
                DocumentKind.LOAD_PLAN, "PLZ/2026/03/0003", DocumentKind.WZ, "WZ/2026/03/0003",
                DocumentKind.PACKING_LIST, "LP/2026/03/0003", DocumentKind.POD, "POD/2026/03/0003");
        expected.forEach((kind, number) -> {
            TransportDocumentEn d = service.issue(t, kind, stop, null, DocumentStatus.ISSUED);
            assertThat(d.getNumber()).isEqualTo(number);
            assertThat(d.getStopSeq()).isEqualTo(2);
            assertThat(d.getStopName()).isEqualTo("Agro-Pol");
            assertThat(d.getCreatedAt()).isEqualTo(NOW);
        });
        verify(sequences).next(any(), eq("LP/2026/03"), eq(300L));
        ArgumentCaptor<TransportDocumentEn> saved = ArgumentCaptor.forClass(TransportDocumentEn.class);
        verify(documents, org.mockito.Mockito.times(5)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(TransportDocumentEn::getKind).containsExactlyInAnyOrderElementsOf(
                Set.of(DocumentKind.values()));
    }

    @Test
    void setStatusChangesEveryDocumentOfTheKind() {
        UUID tripId = UUID.randomUUID();
        TransportDocumentEn a = new TransportDocumentEn();
        TransportDocumentEn b = new TransportDocumentEn();
        when(documents.findByTripIdAndKind(tripId, DocumentKind.CMR)).thenReturn(List.of(a, b));
        service.setStatus(tripId, DocumentKind.CMR, DocumentStatus.SIGNED);
        assertThat(a.getStatus()).isEqualTo(DocumentStatus.SIGNED);
        assertThat(b.getStatus()).isEqualTo(DocumentStatus.SIGNED);
    }

    @Test
    void listIsSortedByTripDateDescThenTripThenCreation() {
        TripEn older = trip("TR-1", LocalDate.of(2026, 11, 20));
        TripEn newerB = trip("TR-3", LocalDate.of(2026, 11, 27));
        TripEn newerA = trip("TR-2", LocalDate.of(2026, 11, 27));
        when(trips.findByCarrierCompanyIdAndStatusNotOrderByTripDateDescNumberAsc(CARRIER, TripStatus.DRAFT))
                .thenReturn(List.of(newerA, newerB, older));
        TransportDocumentEn d1 = doc(older, "CMR/1", NOW.minusSeconds(100));
        TransportDocumentEn d2 = doc(newerB, "CMR/2", NOW.minusSeconds(50));
        TransportDocumentEn d3 = doc(newerA, "CMR/3", NOW.minusSeconds(10));
        TransportDocumentEn d4 = doc(newerA, "WZ/4", NOW.minusSeconds(20));
        d4.setKind(DocumentKind.WZ);
        d4.setStopSeq(1);
        d4.setStopName("Agro-Pol");
        when(documents.findByTripIdInOrderByCreatedAt(any())).thenReturn(List.of(d1, d2, d4, d3));

        List<OpsDtos.TransportDocument> list = service.list(SCOPE, null);

        assertThat(list).extracting(OpsDtos.TransportDocument::number).containsExactly("WZ/4", "CMR/3", "CMR/2", "CMR/1");
        assertThat(list.getFirst()).isEqualTo(new OpsDtos.TransportDocument(d4.getId().toString(), "WZ/4", "WZ", "TR-2",
                "2026-11-27", 1, "Agro-Pol", NOW.minusSeconds(20).toString(), "ISSUED"));
    }

    @Test
    void listOfOneTripOrAnUnknownTrip() {
        TripEn t = trip("TR-5", LocalDate.of(2026, 11, 27));
        when(trips.findByCarrierCompanyIdAndNumber(CARRIER, "TR-5")).thenReturn(Optional.of(t));
        when(documents.findByTripIdInOrderByCreatedAt(eq(Set.of(t.getId())))).thenReturn(List.of(doc(t, "CMR/5", NOW)));
        assertThat(service.list(SCOPE, "TR-5")).extracting(OpsDtos.TransportDocument::tripId).containsExactly("TR-5");

        when(trips.findByCarrierCompanyIdAndNumber(CARRIER, "TR-404")).thenReturn(Optional.empty());
        assertThat(service.list(SCOPE, "TR-404")).isEmpty();
        assertThat(service.list(SCOPE, "  ")).isEmpty();
        verifyNoInteractions(events);
    }
}
