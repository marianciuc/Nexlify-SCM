package com.marianciuc.nexifly.integration.opening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.http.InternalAuthInterceptor;
import com.marianciuc.nexifly.commons.http.InternalTokenProvider;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.opening.InventoryOpeningStockClient.Response;
import com.marianciuc.nexifly.integration.importing.ImportJobEn;
import com.marianciuc.nexifly.integration.importing.ImportJobRepository;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.ApplyResult;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.FileInput;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.Report;
import java.nio.charset.Charset;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class OpeningStockServiceTest {

    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final String CSV = "sku;name;warehouse;quantity;unit_cost\nOS-TEST-1;Mleko;MAG-1;12;2,5\nOS-TEST-2;Ser;;;\n";
    static final String OK = """
            {"valid":true,"productsToCreate":2,"productsExisting":0,"stockLines":1,"documentNumbers":["PW/MAG-1/2026/12/1"],
             "issues":[],"truncated":false}""";
    static final String BAD = """
            {"valid":false,"productsToCreate":1,"productsExisting":0,"stockLines":1,"documentNumbers":[],
             "issues":[{"rowNo":2,"column":"quantity","code":"INVALID_NUMBER","message":"x"}],"truncated":false}""";

    final JsonMapper json = JsonMapper.builder().build();
    final InventoryOpeningStockClient gateway = mock(InventoryOpeningStockClient.class);
    final ImportJobRepository jobs = mock(ImportJobRepository.class);
    final StubTransactions txManager = new StubTransactions();
    final IntegrationProperties props = new IntegrationProperties("http://inventory", "http://orders",
            "http://billing", "http://users", null, null, null, null, null);
    OpeningStockService service;

    @BeforeEach
    void setUp() {
        service = new OpeningStockService(gateway, jobs, json,
                Clock.fixed(Instant.parse("2026-12-06T10:00:00Z"), ZoneOffset.UTC), props, txManager);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), COMPANY, Set.of("COMPANY_ADMIN"), Set.of()), null, List.of()));
        when(jobs.saveAndFlush(any())).thenAnswer(i -> {
            ImportJobEn j = i.getArgument(0);
            j.setId(3100L);
            return j;
        });
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    static FileInput csv(String content, String key) {
        return new FileInput("start.csv", content, null, null, key);
    }

    @Test
    void forwardsUserJwtNotSystemToken() {
        InternalTokenProvider tokens = mock(InternalTokenProvider.class);
        when(tokens.accessToken()).thenReturn("SERVICE-TOKEN");
        RestClient.Builder builder = RestClient.builder()
                .requestInterceptor(new InternalAuthInterceptor(tokens, InternalAuthInterceptor.Mode.PROPAGATE));
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OpeningStockService real = new OpeningStockService(
                new InventoryOpeningStockClient(props, builder.build()), jobs, json, Clock.systemUTC(), props, txManager);
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                Jwt.withTokenValue("USER-TOKEN").header("alg", "none").claim("sub", "u").build()));
        server.expect(requestTo("http://inventory/api/v1/inventory/opening-stock?dryRun=true"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer USER-TOKEN"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"sku\":\"OS-TEST-1\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"unitCost\":\"2,5\"")))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body(OK));

        Report report = real.validate(csv(CSV, null));

        assertThat(report.valid()).isTrue();
        assertThat(report.documentNumbers()).containsExactly("PW/MAG-1/2026/12/1");
        server.verify();
        verify(tokens, never()).accessToken(); // the service token was never even fetched
    }

    @Test
    void rejectedApplyStoresNothingAndTheSameKeyAndFileAppliesOnceTheCauseIsFixed() {
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "key-r")).thenReturn(Optional.empty());
        when(gateway.send(eq(false), anyString(), eq("key-r"))).thenReturn(new Response(422, BAD),
                new Response(200, OK));

        ApplyResult first = service.apply(csv(CSV, "key-r"), null);
        assertThat(first.status()).isEqualTo("REJECTED");
        assertThat(first.jobId()).isNull();
        verify(jobs, never()).saveAndFlush(any());

        ApplyResult second = service.apply(csv(CSV, "key-r"), null);
        assertThat(second.jobId()).isEqualTo("3100");
        assertThat(second.report().valid()).isTrue();
        verify(gateway, org.mockito.Mockito.times(2)).send(eq(false), anyString(), eq("key-r"));
    }

    @Test
    void timeoutStoresNoJobAndTheRetryCallsInventoryAgainWithTheSameKey() {
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "key-t")).thenReturn(Optional.empty());
        when(gateway.send(eq(false), anyString(), eq("key-t"))).thenReturn(new Response(0, ""), new Response(200, OK));

        assertThatThrownBy(() -> service.apply(csv(CSV, "key-t"), null)).isInstanceOfSatisfying(DomainException.class,
                e -> {
                    assertThat(e.getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getDetail()).contains("unknown").contains("same idempotencyKey");
                });
        verify(jobs, never()).saveAndFlush(any());

        assertThat(service.apply(csv(CSV, "key-t"), null).jobId()).isEqualTo("3100");
        verify(gateway, org.mockito.Mockito.times(2)).send(eq(false), anyString(), eq("key-t"));
    }

    @Test
    void applyHeaderIsSentOnlyForApply() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        InventoryOpeningStockClient client = new InventoryOpeningStockClient(props, builder.build());
        server.expect(requestTo("http://inventory/api/v1/inventory/opening-stock?dryRun=false"))
                .andExpect(header("X-Opening-Stock-Key", "k-9"))
                .andExpect(headerDoesNotExist("Idempotency-Key"))
                .andRespond(withStatus(HttpStatus.OK).body(OK));
        server.expect(requestTo("http://inventory/api/v1/inventory/opening-stock?dryRun=true"))
                .andExpect(headerDoesNotExist("Idempotency-Key"))
                .andRespond(withStatus(HttpStatus.OK).body(OK));
        client.send(false, "{}", "k-9");
        client.send(true, "{}", "k-9");
        server.verify();
    }

    String hashOf(String csvText) {
        return com.marianciuc.nexifly.integration.support.Hashing.sha256Hex(json.writeValueAsString(service.rows(csv(csvText, null))));
    }

    /** Transactions that only record whether one is active, so a test can see where one is open. */
    static final class StubTransactions extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }

    @Test
    void noTransactionIsOpenWhileInventoryWorksButTheJobIsStoredInOne() {
        boolean[] activeDuringCall = new boolean[1];
        boolean[] activeDuringStore = new boolean[1];
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "key-n")).thenReturn(Optional.empty());
        when(gateway.send(eq(false), anyString(), eq("key-n"))).thenAnswer(i -> {
            activeDuringCall[0] = TransactionSynchronizationManager.isActualTransactionActive();
            return new Response(200, OK);
        });
        org.mockito.Mockito.doAnswer(i -> {
            activeDuringStore[0] = TransactionSynchronizationManager.isActualTransactionActive();
            ImportJobEn j = i.getArgument(0);
            j.setId(1L);
            return j;
        }).when(jobs).saveAndFlush(any());

        service.apply(csv(CSV, "key-n"), null);

        assertThat(activeDuringCall[0]).as("no transaction (and so no lock or connection) while inventory works").isFalse();
        assertThat(activeDuringStore[0]).isTrue();
    }

    @Test
    void sameKeyWithAnotherFileIs409() {
        ImportJobEn stored = new ImportJobEn();
        stored.setKind("OPENING_STOCK");
        stored.setFileSha256(hashOf(CSV));
        stored.setResultJson(OK);
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "key-x")).thenReturn(Optional.of(stored));
        assertThatThrownBy(() -> service.apply(csv(CSV + "OS-TEST-3;Jogurt;MAG-1;1;1\n", "key-x"), null))
                .isInstanceOf(ConflictException.class).extracting("code").isEqualTo("IDEMPOTENCY_CONFLICT");
        verify(gateway, never()).send(anyBoolean(), anyString(), any());
    }

    @Test
    void raceOnStoreReturnsTheJobTheOtherRequestStored() {
        ImportJobEn winner = new ImportJobEn();
        winner.setId(77L);
        winner.setKind("OPENING_STOCK");
        winner.setFileSha256(hashOf(CSV));
        winner.setResultJson(OK);
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "key-r")).thenReturn(Optional.empty(), Optional.of(winner));
        when(gateway.send(eq(false), anyString(), eq("key-r"))).thenReturn(new Response(200, OK));
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataIntegrityViolationException("uq"))
                .when(jobs).saveAndFlush(any());
        assertThat(service.apply(csv(CSV, "key-r"), null).jobId()).isEqualTo("77");
    }

    @Test
    void keysOutsideTheAlphabetAreBadRequests() {
        for (String bad : List.of("with space", "klucz-\u0142", "a/b", "k".repeat(129), "tab\tkey", "a\nb")) {
            assertThatThrownBy(() -> service.apply(csv(CSV, bad), null)).as(bad).isInstanceOf(BadRequestException.class);
        }
        verify(gateway, never()).send(anyBoolean(), anyString(), any());
    }

    @Test
    void csvWindows1250Decoded() {
        String text = "sku;name;warehouse;quantity\nOS-TEST-9;Żurek śliwkowy;MAG-1;3\n";
        String base64 = Base64.getEncoder().encodeToString(text.getBytes(Charset.forName("windows-1250")));
        FileInput file = new FileInput("start.csv", null, base64, "windows-1250", null);

        List<OpeningStockDtos.Row> rows = service.rows(file);

        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().name()).isEqualTo("Żurek śliwkowy");
        assertThat(rows.getFirst().rowNo()).isEqualTo(2);
        assertThatThrownBy(() -> service.rows(new FileInput("a.csv", null, base64, "no-such-charset", null)))
                .isInstanceOf(ValidationException.class).extracting("code").isEqualTo("IMPORT_ENCODING_UNSUPPORTED");
        assertThatThrownBy(() -> service.rows(new FileInput("a.csv", null, "%%%", null, null)))
                .isInstanceOf(ValidationException.class).extracting("code").isEqualTo("IMPORT_CONTENT_INVALID");
    }

    @Test
    void headersAreCaseInsensitiveAndBlankRowsSkipped() {
        List<OpeningStockDtos.Row> rows = service.rows(csv(
                "﻿ SKU ,Name,Unit Cost,Batch-No\n,,,\nX1,Nazwa,\"3,5\",PA\n", null));
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().sku()).isEqualTo("X1");
        assertThat(rows.getFirst().unitCost()).isEqualTo("3,5");
        assertThat(rows.getFirst().batchNo()).isEqualTo("PA");
    }

    @Test
    void headersDifferingOnlyInCaseAreRejected() {
        assertThatThrownBy(() -> service.rows(csv("SKU;sku;name\n1;2;3\n", null)))
                .isInstanceOf(ValidationException.class).hasMessageContaining("więcej niż raz");
    }

    @Test
    void aValueOverTheCharacterCapIsRejectedBeforeItIsSerialised() {
        assertThat(service.rows(csv("sku;name\nA;" + "n".repeat(1024) + "\n", null))).hasSize(1);
        assertThatThrownBy(() -> service.rows(csv("sku;name\nA;" + "n".repeat(1025) + "\n", null)))
                .isInstanceOf(ValidationException.class).extracting("code").isEqualTo("IMPORT_FILE_REJECTED");
    }

    @Test
    void fileProblemsAreImportFileRejected() {
        for (FileInput bad : List.of(csv("name;quantity\nx;1\n", null), csv("sku;name\n", null),
                new FileInput("x.csv", null, null, null, null), new FileInput("s.xlsx", "text", null, null, null),
                new FileInput("s.xlsx", null, Base64.getEncoder().encodeToString("not a zip".getBytes()), null, null))) {
            assertThatThrownBy(() -> service.rows(bad)).isInstanceOf(ValidationException.class)
                    .extracting("code").isEqualTo("IMPORT_FILE_REJECTED");
        }
        StringBuilder many = new StringBuilder("sku;name\n");
        for (int i = 0; i < 5001; i++) {
            many.append("S").append(i).append(";N\n");
        }
        assertThatThrownBy(() -> service.rows(csv(many.toString(), null))).hasMessageContaining("5000");
    }

    @Test
    void xlsxFileIsReadByName() {
        String base64 = Base64.getEncoder().encodeToString(OpeningStockTemplate.xlsx());
        List<OpeningStockDtos.Row> rows = service.rows(new FileInput("Start.XLSX", null, base64, null, null));
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().gtin()).isEqualTo("5901234123457");
        assertThat(rows.getFirst().unitCost()).isEqualTo("12,50");
    }

    @Test
    void oversizedFileIsTooLarge() {
        IntegrationProperties tiny = new IntegrationProperties(null, null, null, null, null, null,
                new IntegrationProperties.Import(10L, null, null, null), null, null);
        OpeningStockService small = new OpeningStockService(gateway, jobs, json, Clock.systemUTC(), tiny, txManager);
        assertThatThrownBy(() -> small.rows(csv(CSV, null))).isInstanceOf(DomainException.class)
                .extracting("code").isEqualTo("IMPORT_FILE_TOO_LARGE");
    }

    @Test
    void validateStoresNothing() {
        when(gateway.send(eq(true), anyString(), any())).thenReturn(new Response(200, OK));
        service.validate(csv(CSV, null));
        verifyNoInteractions(jobs);
    }

    @Test
    void applyStoresJobWithoutConnection() {
        when(gateway.send(eq(false), anyString(), any())).thenReturn(new Response(200, OK));
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "key-1")).thenReturn(Optional.empty());

        ApplyResult result = service.apply(csv(CSV, "key-1"), null);

        ArgumentCaptor<ImportJobEn> saved = ArgumentCaptor.forClass(ImportJobEn.class);
        verify(jobs).saveAndFlush(saved.capture());
        ImportJobEn job = saved.getValue();
        assertThat(job.getKind()).isEqualTo("OPENING_STOCK");
        assertThat(job.getConnectionId()).isNull();
        assertThat(job.getCompanyId()).isEqualTo(COMPANY);
        assertThat(job.getIdempotencyKey()).isEqualTo("key-1");
        assertThat(job.getStatus()).isEqualTo("COMPLETED");
        assertThat(job.isDryRun()).isFalse();
        assertThat(job.getTotalRows()).isEqualTo(2);
        assertThat(job.getCreatedCount()).isEqualTo(2);
        assertThat(job.getResultJson()).contains("PW/MAG-1/2026/12/1");
        assertThat(UUID.fromString(job.getCreatedBy())).isNotNull();
        assertThat(result.jobId()).isEqualTo("3100");
        assertThat(result.report().documentNumbers()).containsExactly("PW/MAG-1/2026/12/1");
    }

    @Test
    void sameIdempotencyKeyReturnsStoredJob() {
        ImportJobEn stored = new ImportJobEn();
        stored.setId(3050L);
        stored.setKind("OPENING_STOCK");
        stored.setFileName("old.csv");
        stored.setStatus("COMPLETED");
        stored.setCreatedAt(Instant.parse("2026-12-05T08:00:00Z"));
        stored.setResultJson(OK);
        stored.setFileSha256(hashOf(CSV));
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "key-1")).thenReturn(Optional.of(stored));

        ApplyResult result = service.apply(csv(CSV, "key-1"), null);

        assertThat(result.jobId()).isEqualTo("3050");
        assertThat(result.fileName()).isEqualTo("old.csv");
        assertThat(result.report().productsToCreate()).isEqualTo(2);
        verify(gateway, never()).send(anyBoolean(), anyString(), any());
        verify(jobs, never()).saveAndFlush(any());
    }

    @Test
    void keyOfAnotherCompanyIsAnotherJobAndKeyOfAnotherKindIsRefused() {
        // the lookup is by (company, key): another company's job is never seen, so this one calls inventory
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "shared-key")).thenReturn(Optional.empty());
        when(gateway.send(eq(false), anyString(), any())).thenReturn(new Response(200, OK));
        service.apply(csv(CSV, "shared-key"), null);
        verify(gateway).send(eq(false), anyString(), any());

        ImportJobEn other = new ImportJobEn();
        other.setKind("OFFERS");
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "offers-key")).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.apply(csv(CSV, "offers-key"), null)).isInstanceOf(ConflictException.class)
                .extracting("code").isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    @Test
    void applyNeedsAKeyAndTakesTheHeaderAsFallback() {
        assertThatThrownBy(() -> service.apply(csv(CSV, " "), null)).isInstanceOf(BadRequestException.class);
        when(gateway.send(eq(false), anyString(), any())).thenReturn(new Response(200, OK));
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "from-header")).thenReturn(Optional.empty());
        assertThat(service.apply(csv(CSV, null), "from-header").jobId()).isEqualTo("3100");
    }

    @Test
    void inventory422IsReturnedAsReport() {
        when(gateway.send(eq(true), anyString(), any())).thenReturn(new Response(422, BAD));
        Report report = service.validate(csv(CSV, null));
        assertThat(report.valid()).isFalse();
        assertThat(report.issues()).singleElement().satisfies(i -> {
            assertThat(i.rowNo()).isEqualTo(2);
            assertThat(i.code()).isEqualTo("INVALID_NUMBER");
        });

        when(gateway.send(eq(false), anyString(), any())).thenReturn(new Response(422, BAD));
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "k2")).thenReturn(Optional.empty());
        ApplyResult applied = service.apply(csv(CSV, "k2"), null);
        assertThat(applied.report().valid()).isFalse();
        assertThat(applied.jobId()).isNull();
        verify(jobs, never()).saveAndFlush(any());
    }

    @Test
    void inventoryProblemsKeepTheirCodeAndStatus() {
        when(gateway.send(eq(false), anyString(), any())).thenReturn(new Response(402,
                "{\"code\":\"PLAN_LIMIT_EXCEEDED\",\"detail\":\"Plan limit\",\"limit\":\"DOCUMENTS_PER_MONTH\",\"max\":50,\"current\":50}"));
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "k3")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.apply(csv(CSV, "k3"), null)).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.getCode()).isEqualTo("PLAN_LIMIT_EXCEEDED");
            assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
            assertThat(e.getProperties()).containsEntry("limit", "DOCUMENTS_PER_MONTH").containsEntry("max", 50);
        });
        verify(jobs, never()).saveAndFlush(any());

        // no code in the body: the code of the status, never DEPENDENCY_UNAVAILABLE with a foreign status
        when(gateway.send(eq(true), anyString(), any())).thenReturn(new Response(403, "not json"));
        assertThatThrownBy(() -> service.validate(csv(CSV, null))).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(e.getCode()).isEqualTo("FORBIDDEN_ROLE");
        });
        when(gateway.send(eq(true), anyString(), any())).thenReturn(new Response(409, "{\"detail\":\"x\"}"),
                new Response(400, "{\"code\":\"DEPENDENCY_UNAVAILABLE\"}"));
        assertThatThrownBy(() -> service.validate(csv(CSV, null))).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getCode()).isEqualTo("HTTP_409");
        });
        assertThatThrownBy(() -> service.validate(csv(CSV, null))).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
            assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        });
    }

    @Test
    void unreachableOrBrokenInventoryIs503() {
        when(gateway.send(eq(true), anyString(), any())).thenReturn(new Response(0, ""));
        assertThatThrownBy(() -> service.validate(csv(CSV, null))).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        when(gateway.send(eq(true), anyString(), any())).thenReturn(new Response(500, "boom"));
        assertThatThrownBy(() -> service.validate(csv(CSV, null))).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
