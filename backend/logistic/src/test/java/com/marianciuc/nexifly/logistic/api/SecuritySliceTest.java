package com.marianciuc.nexifly.logistic.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.carrier.DriverAccounts;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.config.SecurityConfig;
import com.marianciuc.nexifly.logistic.domain.Enums;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.ops.DockService;
import com.marianciuc.nexifly.logistic.ops.DocumentService;
import com.marianciuc.nexifly.logistic.ops.FleetService;
import com.marianciuc.nexifly.logistic.ops.OperationsService;
import com.marianciuc.nexifly.logistic.ops.QuoteService;
import com.marianciuc.nexifly.logistic.ops.TrackingService;
import com.marianciuc.nexifly.logistic.planning.PlanningRunService;
import com.marianciuc.nexifly.logistic.routing.Gazetteer;
import com.marianciuc.nexifly.logistic.shipment.OrderShipments;
import com.marianciuc.nexifly.logistic.shipment.ShipmentService;
import com.marianciuc.nexifly.logistic.trip.DriverService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ADR-005 per controller family: no token → 401, forged/expired/wrong-issuer token → 401, client identity headers
 * mean nothing, wrong role → 403, foreign tenant → 404.
 */
@WebMvcTest(controllers = {OperationsController.class, PlanningController.class, DriverController.class,
        DockSlotController.class, ShipmentController.class, GeoController.class})
@Import({SecurityConfig.class, CarrierScopeResolver.class, OrderShipments.class, LogisticsProblemAdvice.class, Json.class})
@ImportAutoConfiguration({TestJwtDecoderAutoConfiguration.class, NexlifyJwtAutoConfiguration.class,
        NexlifySecurityAutoConfiguration.class, NexlifyWebAutoConfiguration.class})
class SecuritySliceTest {

    static final String USER = "11111111-1111-1111-1111-111111111111";
    static final String SELLER = "00000000-0000-0000-0000-000000000020";
    static final String BUYER = "00000000-0000-0000-0000-000000000010";
    static final String FOREIGN = "00000000-0000-0000-0000-000000000099";
    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Autowired
    MockMvc mvc;
    @MockitoBean
    LogisticEntitlements entitlements;
    @MockitoBean
    DriverAccounts driverAccounts;
    @MockitoBean
    OperationsService ops;
    @MockitoBean
    FleetService fleet;
    @MockitoBean
    DockService docks;
    @MockitoBean
    DocumentService documents;
    @MockitoBean
    PlanningRunService planning;
    @MockitoBean
    DriverService drivers;
    @MockitoBean
    TrackingService tracking;
    @MockitoBean
    QuoteService quotes;
    @MockitoBean
    ShipmentService shipmentService;
    @MockitoBean
    ShipmentRepository shipments;
    @MockitoBean
    LogisticsProperties props;
    @MockitoBean
    Gazetteer gazetteer;

    final UUID shipmentId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(props.platformCarrierId()).thenReturn(CARRIER);
        ShipmentEn s = new ShipmentEn();
        s.setId(shipmentId);
        s.setBuyerCompanyId(UUID.fromString(BUYER));
        s.setSellerCompanyId(UUID.fromString(SELLER));
        s.setCarrierCompanyId(CARRIER);
        s.setPoolDate(LocalDate.now());
        s.setStatus(Enums.ShipmentStatus.AWAITING_READINESS);
        when(shipments.findById(shipmentId)).thenReturn(Optional.of(s));
        when(fleet.vehicleTypes()).thenReturn(List.of());
    }

    // ------------------------------------------------------------------ 401

    @Test
    void everyFamilyRequiresAToken() throws Exception {
        mvc.perform(get("/api/v1/logistics/vehicle-types")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/logistics/driver/trip/today")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/dock-slots/today")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/logistics/shipments/{id}/ready", shipmentId)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/geo/geocode").param("city", "Gdańsk")).andExpect(status().isUnauthorized());
    }

    @Test
    void forgedExpiredOrWrongIssuerTokensAre401() throws Exception {
        String forged = TestJwts.builder().userId(USER).companyId(SELLER).roles("WAREHOUSE_OPERATOR")
                .signedWithForeignKey().bearer();
        String expired = TestJwts.builder().userId(USER).companyId(SELLER).roles("WAREHOUSE_OPERATOR")
                .expired().bearer();
        String wrongIssuer = TestJwts.builder().userId(USER).companyId(SELLER).roles("WAREHOUSE_OPERATOR")
                .issuer("http://evil.test/realms/nexlify").bearer();
        for (String token : List.of(forged, expired, wrongIssuer, "Bearer opq_acc_not-a-jwt")) {
            mvc.perform(get("/api/v1/dock-slots/today").header("Authorization", token))
                    .andExpect(status().isUnauthorized());
            mvc.perform(get("/api/v1/logistics/vehicle-types").header("Authorization", token))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void legacyIdentityHeadersAloneAreIgnored() throws Exception {
        mvc.perform(get("/api/v1/dock-slots/today")
                        .header("X-User-Id", USER).header("X-Tenant-Id", SELLER)
                        .header("X-User-Roles", "WAREHOUSE_OPERATOR").header("X-Internal-Auth", "v1:0:x"))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ 403

    @Test
    void wrongRoleIs403PerFamily() throws Exception {
        String purchaser = TestJwts.bearer(USER, BUYER, "PURCHASER", "BUY");
        mvc.perform(get("/api/v1/logistics/vehicle-types").header("Authorization", purchaser))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/logistics/driver/trip/today").header("Authorization", purchaser))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/dock-slots/today").header("Authorization", purchaser))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/dock-slots/today")
                        .header("Authorization", TestJwts.bearer(USER, CARRIER.toString(), "DRIVER", "CARRY")))
                .andExpect(status().isForbidden());
    }

    @Test
    void rightRolePasses() throws Exception {
        mvc.perform(get("/api/v1/dock-slots/today")
                        .header("Authorization", TestJwts.bearer(USER, SELLER, "WAREHOUSE_OPERATOR", "SELL")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/logistics/vehicle-types")
                        .header("Authorization", TestJwts.bearer(USER, CARRIER.toString(), "LOGISTICS_PLANNER", "CARRY")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/logistics/driver/trip/today")
                        .header("Authorization", TestJwts.bearer(USER, CARRIER.toString(), "DRIVER", "CARRY")))
                .andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ 404 foreign tenant

    @Test
    void foreignTenantGets404OnShipments() throws Exception {
        mvc.perform(post("/api/v1/logistics/shipments/{id}/ready", shipmentId)
                        .header("Authorization", TestJwts.bearer(USER, FOREIGN, "WAREHOUSE_OPERATOR", "SELL")))
                .andExpect(status().isNotFound());
        // the tenant comes only from the company_id claim, not from a client header
        mvc.perform(post("/api/v1/logistics/shipments/{id}/ready", shipmentId)
                        .header("Authorization", TestJwts.bearer(USER, FOREIGN, "WAREHOUSE_OPERATOR", "SELL"))
                        .header("X-Tenant-Id", SELLER))
                .andExpect(status().isNotFound());
        verify(shipmentService, never()).markReady(any());

        mvc.perform(post("/api/v1/logistics/shipments/{id}/ready", shipmentId)
                        .header("Authorization", TestJwts.bearer(USER, SELLER, "WAREHOUSE_OPERATOR", "SELL")))
                .andExpect(status().isOk());
    }

    @Test
    void buyerCannotDeclareTheShipmentReady() throws Exception {
        // the buyer sees the shipment but readiness is the seller warehouse's (or the carrier's) decision
        mvc.perform(post("/api/v1/logistics/shipments/{id}/ready", shipmentId)
                        .header("Authorization", TestJwts.bearer(USER, BUYER, "PURCHASER", "BUY")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/logistics/shipments/{id}/ready", shipmentId)
                        .header("Authorization", TestJwts.bearer(USER, BUYER, "COMPANY_ADMIN", "BUY")))
                .andExpect(status().isNotFound());
        verify(shipmentService, never()).markReady(any());

        mvc.perform(post("/api/v1/logistics/shipments/{id}/ready", shipmentId)
                        .header("Authorization", TestJwts.bearer(USER, CARRIER.toString(), "LOGISTICS_OPERATOR", "CARRY")))
                .andExpect(status().isOk());
    }

    @Test
    void directShipmentIsNotDeclaredReadyOverRest() throws Exception {
        // WS-6 §5.11: a DIRECT shipment is ready only when the sales order's WZ is issued (DirectDeliveryReady)
        UUID direct = UUID.randomUUID();
        ShipmentEn s = new ShipmentEn();
        s.setId(direct);
        s.setKind(Enums.ShipmentKind.DIRECT);
        s.setSellerCompanyId(UUID.fromString(SELLER));
        s.setCarrierCompanyId(UUID.fromString(SELLER));
        s.setPoolDate(LocalDate.now());
        s.setStatus(Enums.ShipmentStatus.AWAITING_READINESS);
        when(shipments.findById(direct)).thenReturn(Optional.of(s));
        mvc.perform(post("/api/v1/logistics/shipments/{id}/ready", direct)
                        .header("Authorization", TestJwts.bearer(USER, SELLER, "COMPANY_ADMIN", "CARRY,SELL")))
                .andExpect(status().isConflict())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
                        .value("SHIPMENT_INVALID_TRANSITION"));
        verify(shipmentService, never()).markReady(any());
    }
}
