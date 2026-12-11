package com.marianciuc.nexifly.logistic.planning;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.RunTrigger;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

/** Partner planning limits (WS-6 §5.14, §14.4) on a real database; the clock is ours, the solver can be scripted. */
@Import(PartnerPlanningLimitsIT.ClockConfig.class)
class PartnerPlanningLimitsIT extends LogisticIntegrationTestBase {

    static final Instant TUESDAY_10_00_WARSAW = Instant.parse("2026-12-08T09:00:00Z");
    static final LocalDate D1 = LocalDate.of(2026, 12, 9);
    static final LocalDate D2 = LocalDate.of(2026, 12, 10);

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(TUESDAY_10_00_WARSAW);
        }
    }

    @Autowired
    PlanningRunService planning;
    @Autowired
    MutableClock clock;
    @Autowired
    DepotRepository depots;
    @Autowired
    VehicleRepository vehicles;
    @Autowired
    ShipmentRepository shipments;
    @MockitoSpyBean
    VrpSolver solver;

    final String tag = suffix();
    final List<UUID> companies = new java.util.ArrayList<>();
    final AtomicInteger seq = new AtomicInteger();

    @BeforeEach
    void at10() {
        clock.advance(Duration.between(clock.instant(), TUESDAY_10_00_WARSAW));
    }

    @AfterEach
    void cleanUp() {
        for (UUID c : companies) {
            if (c.equals(CARRIER)) {
                continue;
            }
            jdbc.update("DELETE FROM dock_slots WHERE carrier_company_id = ?", c);
            jdbc.update("DELETE FROM transport_documents WHERE carrier_company_id = ?", c);
            jdbc.update("DELETE FROM trip_stops WHERE trip_id IN (SELECT id FROM trips WHERE carrier_company_id = ?)", c);
            jdbc.update("UPDATE shipments SET trip_id = NULL, planning_run_id = NULL WHERE carrier_company_id = ?", c);
            jdbc.update("DELETE FROM trips WHERE carrier_company_id = ?", c);
            jdbc.update("DELETE FROM shipments WHERE carrier_company_id = ?", c);
            jdbc.update("DELETE FROM planning_runs WHERE carrier_company_id = ?", c);
            jdbc.update("DELETE FROM planning_params WHERE carrier_company_id = ?", c);
            jdbc.update("DELETE FROM vehicles WHERE carrier_company_id = ?", c);
            jdbc.update("DELETE FROM depots WHERE carrier_company_id = ?", c);
        }
        // The platform carrier is shared with other tests: only the rows this test created (all carry the tag).
        jdbc.update("DELETE FROM planning_runs WHERE carrier_company_id = ? AND delivery_date IN (?, ?)", CARRIER, D1, D2);
        jdbc.update("DELETE FROM shipments WHERE carrier_company_id = ? AND number LIKE ?", CARRIER, "P-" + tag + "-%");
        jdbc.update("DELETE FROM vehicles WHERE carrier_company_id = ? AND plate LIKE ?", CARRIER, "WX " + tag + "%");
        jdbc.update("DELETE FROM depots WHERE carrier_company_id = ? AND code LIKE ?", CARRIER, "D" + tag + "%");
    }

    // ------------------------------------------------------------------------------------------- fixtures

    private UUID partnerWithFleet() {
        UUID company = UUID.randomUUID();
        companies.add(company);
        fleet(company);
        return company;
    }

    private void fleet(UUID company) {
        DepotEn depot = new DepotEn();
        depot.setId(UUID.randomUUID());
        depot.setCarrierCompanyId(company);
        depot.setCode("D" + tag + seq.incrementAndGet());
        depot.setName("Baza");
        depot.setAddress("ul. Bazowa 1");
        depot.setLat(53.42);
        depot.setLng(14.56);
        depots.save(depot);
        VehicleEn v = new VehicleEn();
        v.setId(UUID.randomUUID());
        v.setCarrierCompanyId(company);
        v.setPlate("WX " + tag + seq.get());
        v.setSlug(VehicleEn.slugOf(v.getPlate()));
        v.setTypeCode("VAN_3_5T");
        v.setDescription("Bus");
        v.setDepotCode(depot.getCode());
        v.setLastLat(53.0);
        v.setLastLng(14.0);
        vehicles.save(v);
    }

    private void pool(UUID company, LocalDate day, int count) {
        for (int i = 0; i < count; i++) {
            ShipmentEn s = new ShipmentEn();
            s.setId(UUID.randomUUID());
            s.setNumber("P-" + tag + "-" + seq.incrementAndGet());
            s.setKind(ShipmentKind.ORDER);
            s.setOrderId(UUID.randomUUID());
            s.setSellerCompanyId(company);
            s.setBuyerCompanyId(UUID.randomUUID());
            s.setCarrierCompanyId(company);
            s.setSenderName("Nadawca");
            s.setReceiverName("Odbiorca");
            s.setDropoffCity("Stargard");
            s.setPickupLat(53.43);
            s.setPickupLng(14.55);
            s.setDropoffLat(53.33);
            s.setDropoffLng(15.03);
            s.setWindowFrom(TimeSupport.at(day, "07:00"));
            s.setWindowTo(TimeSupport.at(day, "17:00"));
            s.setPoolDate(day);
            s.setHuCount(1);
            s.setWeightKg(20);
            s.setFloorUnits(1);
            s.setLdm(0.1);
            s.setVolumeM3(0.1);
            s.setMaxHuLengthMm(1200);
            s.setMaxHuHeightMm(1000);
            s.setStatus(ShipmentStatus.READY_FOR_PLANNING);
            shipments.save(s);
        }
        shipments.flush();
    }

    private static CarrierScope partner(UUID company) {
        return new CarrierScope(company, CarrierKind.PARTNER, UUID.fromString("00000000-0000-0000-0000-0000000000aa"),
                "flota@mega-trade.pl");
    }

    private CarrierScope platform() {
        return new CarrierScope(CARRIER, CarrierKind.PLATFORM, UUID.randomUUID(), "planner@nexlify.pl");
    }

    private void scriptedSolver(AtomicLong limitMs) {
        Mockito.doAnswer(inv -> {
            limitMs.set(((VrpModel.Problem) inv.getArgument(0)).timeLimitMs());
            return new VrpModel.Solution(List.of(), List.of(), 0, 1);
        }).when(solver).solve(any(VrpModel.Problem.class));
    }

    private String status(String runId) {
        return jdbc.queryForObject("SELECT status FROM planning_runs WHERE id = ?", String.class, Long.parseLong(runId));
    }

    private String awaitDone(String runId) throws InterruptedException {
        long end = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < end) {
            String s = status(runId);
            if (List.of("PROPOSED", "FAILED", "APPROVED", "REJECTED").contains(s)) {
                return s;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("run " + runId + " did not finish: " + status(runId));
    }

    private static DomainException error(Runnable r) {
        try {
            r.run();
        } catch (DomainException e) {
            return e;
        }
        throw new AssertionError("expected a DomainException");
    }

    // ------------------------------------------------------------------------------------------- limits

    @Test
    @DisplayName("example14_4RunTooSoon")
    void example14_4RunTooSoon() throws Exception {
        UUID company = partnerWithFleet();
        pool(company, D1, 1);
        pool(company, D2, 1);
        scriptedSolver(new AtomicLong());

        PlanningDtos.PlanningRun first = planning.start(partner(company), D1, RunTrigger.MANUAL);
        awaitDone(first.id());

        clock.advance(Duration.ofSeconds(90));
        DomainException tooSoon = error(() -> planning.start(partner(company), D2, RunTrigger.MANUAL));
        assertThat(tooSoon.getCode()).isEqualTo("PLANNING_RUN_TOO_SOON");
        assertThat(tooSoon.getProperties()).containsEntry("nextAllowedAt", "2026-12-08T10:02:00+01:00");

        clock.advance(Duration.ofSeconds(30));
        PlanningDtos.PlanningRun second = planning.start(partner(company), D2, RunTrigger.MANUAL);
        assertThat(awaitDone(second.id())).isEqualTo("PROPOSED");
    }

    @Test
    @DisplayName("poolOver80Is422")
    void poolOver80Is422() throws Exception {
        UUID company = partnerWithFleet();
        pool(company, D1, 81);
        pool(company, D2, 80);
        scriptedSolver(new AtomicLong());

        DomainException tooLarge = error(() -> planning.start(partner(company), D1, RunTrigger.MANUAL));
        assertThat(tooLarge.getCode()).isEqualTo("PLANNING_POOL_TOO_LARGE");
        assertThat(tooLarge.getProperties()).containsEntry("poolSize", 81L).containsEntry("max", 80);
        // the refused request is not a run: the interval does not start
        PlanningDtos.PlanningRun ok = planning.start(partner(company), D2, RunTrigger.MANUAL);
        assertThat(awaitDone(ok.id())).isEqualTo("PROPOSED");
    }

    @Test
    @DisplayName("partnerTimeLimitCappedAt10s")
    void partnerTimeLimitCappedAt10s() throws Exception {
        UUID company = partnerWithFleet();
        pool(company, D1, 2);
        planning.saveParams(partner(company), new PlanningDtos.PlanningParams(20, depotOf(company), List.of("VAN"), true));
        AtomicLong limit = new AtomicLong();
        scriptedSolver(limit);

        awaitDone(planning.start(partner(company), D1, RunTrigger.MANUAL).id());

        assertThat(limit.get()).isEqualTo(10_000L);
    }

    @Test
    @DisplayName("platformLimitsUnchanged")
    void platformLimitsUnchanged() throws Exception {
        CarrierScope platform = platform();
        fleet(CARRIER);
        String depot = depotOf(CARRIER);
        jdbc.update("DELETE FROM planning_params WHERE carrier_company_id = ?", CARRIER);
        planning.saveParams(platform, new PlanningDtos.PlanningParams(60, depot, List.of("VAN"), true));
        pool(CARRIER, D1, 3);
        pool(CARRIER, D2, 81);
        AtomicLong limit = new AtomicLong();
        scriptedSolver(limit);
        try {
            awaitDone(planning.start(platform, D1, RunTrigger.MANUAL).id());
            clock.advance(Duration.ofSeconds(90));
            PlanningDtos.PlanningRun big = planning.start(platform, D2, RunTrigger.MANUAL);
            assertThat(awaitDone(big.id())).isEqualTo("PROPOSED");
            assertThat(limit.get()).isEqualTo(20_000L);
        } finally {
            jdbc.update("DELETE FROM planning_params WHERE carrier_company_id = ?", CARRIER);
        }
    }

    @Test
    @DisplayName("runExistsIsPerCarrier")
    void runExistsIsPerCarrier() throws Exception {
        UUID company = partnerWithFleet();
        pool(company, D1, 1);
        scriptedSolver(new AtomicLong());
        Long run = jdbc.queryForObject("SELECT nextval('planning_run_seq')", Long.class);
        jdbc.update("INSERT INTO planning_runs (id, carrier_company_id, delivery_date, status, trigger_kind, params) "
                + "VALUES (?, ?, ?, 'SOLVING', 'MANUAL', '{}')", run, CARRIER, D1);
        try {
            PlanningDtos.PlanningRun mine = planning.start(partner(company), D1, RunTrigger.MANUAL);
            assertThat(awaitDone(mine.id())).isEqualTo("PROPOSED");
            // and the carrier's own open run still blocks the carrier itself
            assertThat(error(() -> planning.start(partner(company), D1, RunTrigger.MANUAL)).getCode())
                    .isIn("PLANNING_RUN_EXISTS", "PLANNING_RUN_TOO_SOON");
        } finally {
            jdbc.update("DELETE FROM planning_runs WHERE id = ?", run);
        }
    }

    @Test
    @DisplayName("defaultParamsCreatedOnFirstRead")
    void defaultParamsCreatedOnFirstRead() {
        UUID company = UUID.randomUUID();
        companies.add(company);
        assertThat(error(() -> planning.params(partner(company))).getCode()).isEqualTo("DEPOT_UNKNOWN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM planning_params WHERE carrier_company_id = ?", Integer.class,
                company)).isZero();

        fleet(company);
        fleet(company);     // second depot: the first by code wins
        PlanningDtos.PlanningParams params = planning.params(partner(company));

        assertThat(params.depot()).isEqualTo(jdbc.queryForObject(
                "SELECT min(code) FROM depots WHERE carrier_company_id = ?", String.class, company));
        assertThat(params.timeLimitS()).isEqualTo(10);
        assertThat(params.vehicleTypes()).containsExactly("VAN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM planning_params WHERE carrier_company_id = ? "
                + "AND time_limit_s = 10 AND vehicle_types = 'VAN'", Integer.class, company)).isEqualTo(1);
    }

    @Test
    @DisplayName("partnerTripsCreateNoDockSlots")
    void partnerTripsCreateNoDockSlots() throws Exception {
        UUID company = partnerWithFleet();
        pool(company, D1, 3);
        planning.saveParams(partner(company), new PlanningDtos.PlanningParams(2, depotOf(company), List.of("VAN"), true));

        PlanningDtos.PlanningRun run = planning.start(partner(company), D1, RunTrigger.MANUAL);
        assertThat(awaitDone(run.id())).isEqualTo("PROPOSED");
        planning.approve(partner(company), run.id());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM trips WHERE carrier_company_id = ? AND status = 'APPROVED'",
                Integer.class, company)).isPositive();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM dock_slots WHERE carrier_company_id = ?", Integer.class,
                company)).isZero();
        // a partner's own series starts at 0001 (platform floor 300 does not apply)
        assertThat(jdbc.queryForList("SELECT number FROM transport_documents WHERE carrier_company_id = ? "
                + "AND kind = 'CMR' ORDER BY number", String.class, company)).hasSize(1)
                .allSatisfy(n -> assertThat(n).isEqualTo("CMR/2026/12/0001"));
        assertThat(jdbc.queryForList("SELECT number FROM trips WHERE carrier_company_id = ?", String.class, company))
                .containsExactly("TW-0001");
    }

    @Test
    @DisplayName("runRecordsRequester")
    void runRecordsRequester() throws Exception {
        UUID company = partnerWithFleet();
        pool(company, D1, 1);
        scriptedSolver(new AtomicLong());

        PlanningDtos.PlanningRun run = planning.start(partner(company), D1, RunTrigger.MANUAL);
        awaitDone(run.id());

        var row = jdbc.queryForMap("SELECT requested_by_id, requested_by_email FROM planning_runs WHERE id = ?",
                Long.parseLong(run.id()));
        assertThat(row.get("requested_by_id").toString()).isEqualTo("00000000-0000-0000-0000-0000000000aa");
        assertThat(row.get("requested_by_email")).isEqualTo("flota@mega-trade.pl");
    }

    // ------------------------------------------------------------------------------------------- the gate

    @Test
    @DisplayName("secondPartnerRunStaysQueuedAndPlatformBypassesTheGate")
    void secondPartnerRunStaysQueuedAndPlatformBypassesTheGate() throws Exception {
        UUID a = partnerWithFleet();
        UUID b = partnerWithFleet();
        pool(a, D1, 1);
        pool(b, D1, 1);
        CountDownLatch inFirst = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Mockito.doAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                inFirst.countDown();
                release.await(30, TimeUnit.SECONDS);
            }
            return new VrpModel.Solution(List.of(), List.of(), 0, 1);
        }).when(solver).solve(any(VrpModel.Problem.class));

        PlanningDtos.PlanningRun first = planning.start(partner(a), D1, RunTrigger.MANUAL);
        assertThat(inFirst.await(30, TimeUnit.SECONDS)).isTrue();
        PlanningDtos.PlanningRun second = planning.start(partner(b), D1, RunTrigger.MANUAL);

        Thread.sleep(1500);
        assertThat(status(first.id())).isEqualTo("SOLVING");
        assertThat(status(second.id())).isEqualTo("QUEUED");
        // waiting for the permit holds no connection: the database stays usable and the run row readable
        assertThat(jdbc.queryForObject("SELECT progress FROM planning_runs WHERE id = ?", Integer.class,
                Long.parseLong(second.id()))).isZero();

        release.countDown();
        assertThat(awaitDone(first.id())).isEqualTo("PROPOSED");
        assertThat(awaitDone(second.id())).isEqualTo("PROPOSED");
    }

    @Test
    @DisplayName("platformBypassesGate")
    void platformBypassesGate() throws Exception {
        UUID a = partnerWithFleet();
        UUID b = partnerWithFleet();
        UUID c = partnerWithFleet();
        pool(a, D1, 1);
        pool(b, D1, 1);
        pool(c, D1, 1);
        CarrierScope platform = platform();
        fleet(CARRIER);
        planning.saveParams(platform, new PlanningDtos.PlanningParams(60, depotOf(CARRIER), List.of("VAN"), true));
        pool(CARRIER, D2, 1);
        CountDownLatch inFirst = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        // the first partner solve blocks; the platform's (and later ones) pass at once
        Mockito.doAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                inFirst.countDown();
                release.await(60, TimeUnit.SECONDS);
            }
            return new VrpModel.Solution(List.of(), List.of(), 0, 1);
        }).when(solver).solve(any(VrpModel.Problem.class));
        try {
            PlanningDtos.PlanningRun first = planning.start(partner(a), D1, RunTrigger.MANUAL);
            assertThat(inFirst.await(30, TimeUnit.SECONDS)).isTrue();
            PlanningDtos.PlanningRun second = planning.start(partner(b), D1, RunTrigger.MANUAL);
            PlanningDtos.PlanningRun third = planning.start(partner(c), D1, RunTrigger.MANUAL);

            PlanningDtos.PlanningRun platformRun = planning.start(platform, D2, RunTrigger.MANUAL);

            assertThat(awaitDone(platformRun.id())).isEqualTo("PROPOSED");
            assertThat(status(first.id())).isEqualTo("SOLVING");
            assertThat(status(second.id())).isEqualTo("QUEUED");
            assertThat(status(third.id())).isEqualTo("QUEUED");
            release.countDown();
            for (PlanningDtos.PlanningRun r : List.of(first, second, third)) {
                assertThat(awaitDone(r.id())).isEqualTo("PROPOSED");
            }
        } finally {
            release.countDown();
            jdbc.update("DELETE FROM planning_params WHERE carrier_company_id = ?", CARRIER);
        }
    }

    @Test
    @DisplayName("poolGrownWhileQueuedFailsThePartnerRunButNotThePlatform")
    void poolGrownWhileQueuedFailsThePartnerRunButNotThePlatform() throws Exception {
        UUID a = partnerWithFleet();
        UUID b = partnerWithFleet();
        pool(a, D1, 1);
        pool(b, D1, 80);
        CarrierScope platform = platform();
        fleet(CARRIER);
        planning.saveParams(platform, new PlanningDtos.PlanningParams(60, depotOf(CARRIER), List.of("VAN"), true));
        pool(CARRIER, D2, 81);
        CountDownLatch inFirst = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Mockito.doAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                inFirst.countDown();
                release.await(60, TimeUnit.SECONDS);
            }
            return new VrpModel.Solution(List.of(), List.of(), 0, 1);
        }).when(solver).solve(any(VrpModel.Problem.class));
        try {
            PlanningDtos.PlanningRun first = planning.start(partner(a), D1, RunTrigger.MANUAL);
            assertThat(inFirst.await(30, TimeUnit.SECONDS)).isTrue();
            PlanningDtos.PlanningRun queued = planning.start(partner(b), D1, RunTrigger.MANUAL);
            pool(b, D1, 1);     // 81 by the time the worker gets to it

            PlanningDtos.PlanningRun platformRun = planning.start(platform, D2, RunTrigger.MANUAL);
            release.countDown();

            assertThat(awaitDone(queued.id())).isEqualTo("FAILED");
            assertThat(jdbc.queryForObject("SELECT error FROM planning_runs WHERE id = ?", String.class,
                    Long.parseLong(queued.id()))).startsWith("PLANNING_POOL_TOO_LARGE");
            assertThat(awaitDone(first.id())).isEqualTo("PROPOSED");
            assertThat(awaitDone(platformRun.id())).isEqualTo("PROPOSED");
        } finally {
            release.countDown();
            jdbc.update("DELETE FROM planning_params WHERE carrier_company_id = ?", CARRIER);
        }
    }

    @Test
    @DisplayName("directShipmentsStayInThePoolWithoutBackhauls")
    void directShipmentsStayInThePoolWithoutBackhauls() throws Exception {
        UUID company = partnerWithFleet();
        pool(company, D1, 1);
        jdbc.update("UPDATE shipments SET kind = 'DIRECT', order_id = NULL, sales_order_id = ? WHERE carrier_company_id = ?",
                UUID.randomUUID(), company);
        planning.saveParams(partner(company), new PlanningDtos.PlanningParams(2, depotOf(company), List.of("VAN"), false));
        scriptedSolver(new AtomicLong());

        PlanningDtos.PlanningRun run = planning.start(partner(company), D1, RunTrigger.MANUAL);

        assertThat(run.shipmentsCount()).isEqualTo(1);
        assertThat(awaitDone(run.id())).isEqualTo("PROPOSED");
    }

    @Test
    @DisplayName("concurrentFirstReadsOfDefaultParamsDoNotFail")
    void concurrentFirstReadsOfDefaultParamsDoNotFail() throws Exception {
        UUID company = partnerWithFleet();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            List<java.util.concurrent.Future<PlanningDtos.PlanningParams>> reads = new java.util.ArrayList<>();
            for (int i = 0; i < 4; i++) {
                reads.add(pool.submit(() -> planning.params(partner(company))));
            }
            for (var f : reads) {
                assertThat(f.get(30, TimeUnit.SECONDS).depot()).isEqualTo(depotOf(company));
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM planning_params WHERE carrier_company_id = ?",
                Integer.class, company)).isEqualTo(1);
    }

    @Test
    @DisplayName("failedPartnerSolveReleasesThePermit")
    void failedPartnerSolveReleasesThePermit() throws Exception {
        UUID a = partnerWithFleet();
        UUID b = partnerWithFleet();
        pool(a, D1, 1);
        pool(b, D1, 1);
        AtomicInteger calls = new AtomicInteger();
        Mockito.doAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("jsprit failed");
            }
            return new VrpModel.Solution(List.of(), List.of(), 0, 1);
        }).when(solver).solve(any(VrpModel.Problem.class));

        PlanningDtos.PlanningRun failing = planning.start(partner(a), D1, RunTrigger.MANUAL);
        assertThat(awaitDone(failing.id())).isEqualTo("FAILED");
        PlanningDtos.PlanningRun next = planning.start(partner(b), D1, RunTrigger.MANUAL);

        assertThat(awaitDone(next.id())).isEqualTo("PROPOSED");
    }

    private String depotOf(UUID company) {
        return jdbc.queryForObject("SELECT min(code) FROM depots WHERE carrier_company_id = ?", String.class, company);
    }
}
