package com.marianciuc.nexifly.integration.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.connection.ConnectionEn;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.connection.MappingStore;
import com.marianciuc.nexifly.integration.domain.DomainGateway;
import com.marianciuc.nexifly.integration.domain.DomainResult;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** T-INT-02/03: idempotency levels, 4xx vs 5xx handling, retry backoff and the domain-unavailable circuit. */
class ImportProcessorTest {

    private final Map<ImportRowEn.Key, ImportRowEn> rowStore = new HashMap<>();
    private final Map<ExternalRefEn.Key, ExternalRefEn> refStore = new HashMap<>();
    private final ImportJobRepository jobs = mock(ImportJobRepository.class);
    private final ImportRowRepository rows = mock(ImportRowRepository.class);
    private final ExternalRefRepository refs = mock(ExternalRefRepository.class);
    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final MappingStore mappings = mock(MappingStore.class);
    private final DomainGateway gateway = mock(DomainGateway.class);
    private final IntegrationEvents events = mock(IntegrationEvents.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final List<Duration> slept = new ArrayList<>();
    private ImportProcessor processor;
    private ConnectionEn connection;
    private ImportJobEn job;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<Object>) inv.getArgument(0)).doInTransaction(null));
        org.mockito.Mockito.doAnswer(inv -> {
            ((java.util.function.Consumer<Object>) inv.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
        when(jobs.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(rows.save(any())).thenAnswer(inv -> {
            ImportRowEn r = inv.getArgument(0);
            rowStore.put(new ImportRowEn.Key(r.getJobId(), r.getRowNo()), r);
            return r;
        });
        when(rows.saveAll(anyList())).thenAnswer(inv -> {
            List<ImportRowEn> list = inv.getArgument(0);
            list.forEach(r -> rowStore.put(new ImportRowEn.Key(r.getJobId(), r.getRowNo()), r));
            return list;
        });
        when(rows.findByJobIdOrderByRowNo(anyLong())).thenAnswer(inv -> sortedRows());
        when(rows.findByJobIdAndStatusInOrderByRowNo(anyLong(), anyList())).thenAnswer(inv -> {
            List<String> statuses = inv.getArgument(1);
            return sortedRows().stream().filter(r -> statuses.contains(r.getStatus())).toList();
        });
        when(refs.findById(any())).thenAnswer(inv -> Optional.ofNullable(refStore.get(inv.<ExternalRefEn.Key>getArgument(0))));
        when(refs.save(any())).thenAnswer(inv -> {
            ExternalRefEn r = inv.getArgument(0);
            refStore.put(new ExternalRefEn.Key(r.getConnectionId(), r.getEntity(), r.getExternalId()), r);
            return r;
        });
        when(mappings.latest(any(), anyString())).thenReturn(Optional.empty());

        connection = new ConnectionEn();
        connection.setId(UUID.randomUUID());
        connection.setCompanyId(UUID.randomUUID());
        connection.setStatus(ConnectionEn.ACTIVE);
        connection.setScopes("OFFERS");
        connection.setCapabilities("SELL");
        when(connections.findById(connection.getId())).thenReturn(Optional.of(connection));

        processor = new ImportProcessor(jobs, rows, refs, connections, mappings, gateway, events, tx,
                Clock.fixed(Instant.parse("2026-11-26T10:00:00Z"), ZoneOffset.UTC), JsonMapper.builder().build(),
                new IntegrationProperties.Import(null, null, List.of(Duration.ofSeconds(2), Duration.ofSeconds(10)), 2),
                slept::add);
    }

    private List<ImportRowEn> sortedRows() {
        return rowStore.values().stream().sorted(Comparator.comparingInt(ImportRowEn::getRowNo)).toList();
    }

    private void newJob(String content, boolean dryRun) {
        newJob("OFFERS", content, dryRun);
    }

    private void newJob(String kind, String content, boolean dryRun) {
        rowStore.clear();
        job = new ImportJobEn();
        job.setId(42L);
        job.setCompanyId(connection.getCompanyId());
        job.setConnectionId(connection.getId());
        job.setKind(kind);
        job.setFileName("oferty.csv");
        job.setContent(content);
        job.setDryRun(dryRun);
        job.setStatus(ImportJobEn.RECEIVED);
        when(jobs.findById(42L)).thenReturn(Optional.of(job));
    }

    private static final String FILE = """
            sku;nazwa;ean;cena_netto;moq
            A-1;Folia;5901234123457;17,20;40
            A-2;Taśma;;bad;40
            A-3;Karton;;2,35;45
            """;

    @Test
    void appliesValidRowsAndReportsDomainRejectionsWithoutRetry() {
        newJob(FILE, false);
        when(gateway.apply(eq("OFFERS"), any(), eq("A-1"), any(), anyString())).thenReturn(DomainResult.applied(201, true, "off-1"));
        when(gateway.apply(eq("OFFERS"), any(), eq("A-3"), any(), anyString())).thenReturn(
                new DomainResult(DomainResult.Status.REJECTED, 422, false, null, "MOQ_STEP", "MOQ 45 nie jest wielokrotnością kroku 40"));

        processor.process(42L);

        assertThat(job.getStatus()).isEqualTo(ImportJobEn.COMPLETED_WITH_ERRORS);
        assertThat(job.getCreatedCount()).isEqualTo(1);
        assertThat(job.getErrorCount()).isEqualTo(2);
        assertThat(job.getTotalRows()).isEqualTo(3);
        assertThat(job.getProgress()).isEqualTo(100);
        ImportRowEn moq = rowStore.get(new ImportRowEn.Key(42L, 4));
        assertThat(moq.getStatus()).isEqualTo(ImportRowEn.FAILED_DOMAIN);
        assertThat(moq.getErrorCode()).isEqualTo("MOQ_STEP");
        assertThat(moq.getErrorColumn()).isEqualTo("moq");
        assertThat(moq.getAttempts()).isEqualTo(1);
        assertThat(slept).isEmpty();
        verify(events).importJobCompleted(42L, connection.getCompanyId(), "OFFERS", 1, 2);
    }

    @Test
    void unchangedContentIsSkippedOnTheSecondImport() {
        newJob(FILE, false);
        when(gateway.apply(any(), any(), anyString(), any(), anyString())).thenReturn(DomainResult.applied(200, false, "x"));
        processor.process(42L);
        newJob(FILE + "", false);

        processor.process(42L);

        assertThat(job.getSkippedCount()).isEqualTo(2);
        assertThat(job.getUpdatedCount()).isZero();
        verify(gateway, times(2)).apply(any(), any(), anyString(), any(), anyString());
    }

    @Test
    void serverErrorIsRetriedWithBackoffThenApplied() {
        newJob("sku;cena_netto\nA-1;1,00\n", false);
        when(gateway.apply(any(), any(), eq("A-1"), any(), anyString()))
                .thenReturn(DomainResult.unavailable(503, "HTTP 503"))
                .thenReturn(DomainResult.applied(200, false, "x"));

        processor.process(42L);

        assertThat(slept).containsExactly(Duration.ofSeconds(2));
        assertThat(job.getStatus()).isEqualTo(ImportJobEn.COMPLETED);
        assertThat(job.getUpdatedCount()).isEqualTo(1);
        assertThat(rowStore.get(new ImportRowEn.Key(42L, 2)).getAttempts()).isEqualTo(2);
    }

    @Test
    void unreachableDomainFailsTheJobGracefullyWithErrorRows() {
        newJob("sku;cena_netto\nA-1;1,00\nA-2;2,00\nA-3;3,00\nA-4;4,00\n", false);
        when(gateway.apply(any(), any(), anyString(), any(), anyString()))
                .thenReturn(DomainResult.unavailable(0, "Connection refused"));

        processor.process(42L);

        assertThat(job.getStatus()).isEqualTo(ImportJobEn.FAILED);
        assertThat(job.getFailureMessage()).contains("niedostępna");
        assertThat(job.getErrorCount()).isEqualTo(4);
        assertThat(sortedRows()).allMatch(r -> IssueCatalog.DOMAIN_UNAVAILABLE.equals(r.getErrorCode()));
        // First row uses the retry budget (2 s, 10 s); the next fails fast and opens the circuit (threshold 2).
        assertThat(slept).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(10));
        verify(gateway, times(4)).apply(any(), any(), anyString(), any(), anyString());
        verify(events).importJobFailed(eq(42L), any(), eq("DOMAIN_UNAVAILABLE"), anyString());
    }

    @Test
    void dryRunValidatesOnlyAndNeverCallsTheDomain() {
        newJob(FILE, true);
        processor.process(42L);
        assertThat(job.getStatus()).isEqualTo(ImportJobEn.COMPLETED_WITH_ERRORS);
        assertThat(job.getSkippedCount()).isEqualTo(2);
        assertThat(job.getErrorCount()).isEqualTo(1);
        verify(gateway, never()).apply(any(), any(), anyString(), any(), anyString());
    }

    @Test
    void fileNotMatchingTheMappingIsRejected() {
        newJob("kod,cena\nA,1\n", false);
        processor.process(42L);
        assertThat(job.getStatus()).isEqualTo(ImportJobEn.REJECTED);
        assertThat(job.getFailureMessage()).contains("mapowania");
        verify(events).importJobFailed(eq(42L), any(), eq("IMPORT_FILE_REJECTED"), anyString());
        verify(events, never()).importJobCompleted(anyLong(), any(), anyString(), anyInt(), anyInt());
    }

    // ------------------------------------------------------------------ PRICE / LOCATION / EDIFACT (note 24 §5.3–5.4)

    @Test
    void priceListRepricesExistingOffersAndReportsUnknownSkuOnTheSkuColumn() {
        newJob("PRICE", "Indeks;Cena netto\nA-1;17,20\nA-9;1,00\nA-2;abc\n", false);
        when(gateway.apply(eq("PRICE"), any(), eq("A-1"), any(), anyString())).thenReturn(DomainResult.applied(200, false, "of-1"));
        when(gateway.apply(eq("PRICE"), any(), eq("A-9"), any(), anyString())).thenReturn(
                new DomainResult(DomainResult.Status.REJECTED, 422, false, null, IssueCatalog.PRICE_OFFER_UNKNOWN, null));

        processor.process(42L);

        assertThat(job.getStatus()).isEqualTo(ImportJobEn.COMPLETED_WITH_ERRORS);
        assertThat(job.getUpdatedCount()).isEqualTo(1);
        assertThat(job.getErrorCount()).isEqualTo(2);
        ImportRowEn unknown = rowStore.get(new ImportRowEn.Key(42L, 3));
        assertThat(unknown.getStatus()).isEqualTo(ImportRowEn.FAILED_DOMAIN);
        assertThat(unknown.getErrorColumn()).isEqualTo("Indeks");
        assertThat(unknown.getErrorMessage()).isEqualTo("Brak oferty o SKU A-9");
        assertThat(rowStore.get(new ImportRowEn.Key(42L, 4)).getErrorCode()).isEqualTo(IssueCatalog.PRICE_FORMAT);
        assertThat(refStore).containsKey(new ExternalRefEn.Key(connection.getId(), "PRICE", "A-1"));
        verify(events).importJobCompleted(42L, connection.getCompanyId(), "PRICE", 1, 2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void locationReimportUpdatesTheLocationLinkedByExternalRef() {
        String header = "kod_adresu;nazwa;ulica;kod_pocztowy;miasto;szerokosc;dlugosc\n";
        newJob("LOCATION", header + "MAG-1;Magazyn;ul. A 1;00-001;Warszawa;52,23;21,01\n", false);
        when(gateway.apply(eq("LOCATION"), any(), eq("MAG-1"), any(), anyString()))
                .thenReturn(DomainResult.applied(200, true, "loc-1"))
                .thenReturn(DomainResult.applied(200, false, "loc-1"));

        processor.process(42L);
        assertThat(job.getCreatedCount()).isEqualTo(1);

        newJob("LOCATION", header + "MAG-1;Magazyn główny;ul. A 1;00-001;Warszawa;52,23;21,01\n", false);
        processor.process(42L);

        assertThat(job.getUpdatedCount()).isEqualTo(1);
        org.mockito.ArgumentCaptor<Map<String, String>> sent = org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(gateway, times(2)).apply(eq("LOCATION"), any(), eq("MAG-1"), sent.capture(), anyString());
        assertThat(sent.getAllValues().get(0)).doesNotContainKey(DomainGateway.KNOWN_INTERNAL_ID);
        assertThat(sent.getAllValues().get(1)).containsEntry(DomainGateway.KNOWN_INTERNAL_ID, "loc-1")
                .containsEntry("name", "Magazyn główny");
        // the known id is a call argument only: the stored row and its hash stay content-only
        assertThat(rowStore.get(new ImportRowEn.Key(42L, 2)).getNormalizedJson()).doesNotContain("@internalId");
    }

    private void ref(String entity, String externalId, String internalId) {
        ExternalRefEn r = new ExternalRefEn();
        r.setConnectionId(connection.getId());
        r.setEntity(entity);
        r.setExternalId(externalId);
        r.setInternalId(internalId);
        r.setContentHash("-");
        r.setUpdatedAt(Instant.parse("2026-11-01T00:00:00Z"));
        refStore.put(new ExternalRefEn.Key(connection.getId(), entity, externalId), r);
    }

    @Test
    @SuppressWarnings("unchecked")
    void edifactOrdersBecomeDraftOrdersWithOffersResolvedThroughExternalRef() {
        ref(EdifactOrders.REF_GTIN, "5901234123457", "offer-a");
        ref(EdifactOrders.REF_GTIN, "5901234123464", "offer-b");
        ref("LOCATION", "5901234000109", "loc-dp");
        newJob("ORDERS", EdifactOrdersTest.sample("orders_d96a_valid.edi"), false);
        when(gateway.apply(eq("ORDERS"), any(), anyString(), any(), anyString()))
                .thenReturn(DomainResult.applied(201, true, "order-1"));

        processor.process(42L);

        assertThat(job.getStatus()).isEqualTo(ImportJobEn.COMPLETED);
        assertThat(job.getCreatedCount()).isEqualTo(2);
        org.mockito.ArgumentCaptor<Map<String, String>> sent = org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(gateway).apply(eq("ORDERS"), any(), eq("ZAM/2026/11/0457"), sent.capture(), anyString());
        assertThat(sent.getValue()).containsEntry("requiresReview", "true")
                .containsEntry("deliveryLocationId", "loc-dp");
        assertThat(sent.getValue().get("lines")).contains("\"offerId\":\"offer-a\"").contains("\"offerId\":\"offer-b\"");
        assertThat(rowStore.get(new ImportRowEn.Key(42L, 1)).getSku()).isEqualTo("ZAM/2026/11/0457");
    }

    @Test
    void edifactWithUnmappedProductsReportsRowErrorsWithoutCallingTheDomain() {
        newJob("ORDERS", EdifactOrdersTest.sample("orders_d96a_row_errors.edi"), false);

        processor.process(42L);

        assertThat(job.getStatus()).isEqualTo(ImportJobEn.COMPLETED_WITH_ERRORS);
        assertThat(job.getErrorCount()).isEqualTo(8);
        assertThat(rowStore.get(new ImportRowEn.Key(42L, 1)).getErrorCode()).isEqualTo(IssueCatalog.EDI_PRODUCT_UNMAPPED);
        verify(gateway, never()).apply(any(), any(), anyString(), any(), anyString());
    }

    @Test
    void edifactIsAcceptedOnlyForOrdersAndABrokenEnvelopeRejectsTheFile() {
        newJob("OFFERS", EdifactOrdersTest.sample("orders_d96a_valid.edi"), false);
        processor.process(42L);
        assertThat(job.getStatus()).isEqualTo(ImportJobEn.REJECTED);
        assertThat(job.getFailureMessage()).contains("tylko jako zamówienia");

        newJob("ORDERS", "UNB+UNOC:3+S+R+261127:1030+1'UNH+1+ORDERS:D:96A:UN'UNT+2+1'UNZ+3+1'", false);
        processor.process(42L);
        assertThat(job.getStatus()).isEqualTo(ImportJobEn.REJECTED);
        assertThat(job.getFailureMessage()).contains("UNZ deklaruje 3");
        verify(gateway, never()).apply(any(), any(), anyString(), any(), anyString());
    }
}
