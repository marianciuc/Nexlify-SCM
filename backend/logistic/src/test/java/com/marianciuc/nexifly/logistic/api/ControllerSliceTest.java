package com.marianciuc.nexifly.logistic.api;

import java.util.List;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.carrier.DriverAccounts;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.config.SecurityConfig;
import com.marianciuc.nexifly.logistic.ops.DockService;
import com.marianciuc.nexifly.logistic.ops.DocumentService;
import com.marianciuc.nexifly.logistic.ops.FleetService;
import com.marianciuc.nexifly.logistic.ops.OperationsService;
import com.marianciuc.nexifly.logistic.planning.PlanningRunService;
import com.marianciuc.nexifly.logistic.trip.ConstraintViolationException;
import com.marianciuc.nexifly.logistic.trip.DriverService;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Web slice: TS field names, role checks, problem codes (frontend-api-map §11). */
@WebMvcTest(controllers = {OperationsController.class, PlanningController.class, DriverController.class})
@EnableConfigurationProperties(LogisticsProperties.class)
@Import({SecurityConfig.class, CarrierScopeResolver.class, LogisticsProblemAdvice.class, Json.class})
@ImportAutoConfiguration({TestJwtDecoderAutoConfiguration.class, NexlifyJwtAutoConfiguration.class,
        NexlifySecurityAutoConfiguration.class, NexlifyWebAutoConfiguration.class})
class ControllerSliceTest {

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

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, String role) {
        return req.header("Authorization", TestJwts.bearer("11111111-1111-1111-1111-111111111111",
                "00000000-0000-0000-0000-000000000001", role, "CARRY"));
    }

    @Test
    void vehicleTypesHaveTheTsShape() throws Exception {
        when(fleet.vehicleTypes()).thenReturn(List.of(new OpsDtos.VehicleTypeSpec("VAN_3_5T", "VAN 3,5 t", 1100, 8,
                4.2, "car", 2.1, 55, 0.24, false, null)));

        mvc.perform(as(get("/api/v1/logistics/vehicle-types"), "LOGISTICS_PLANNER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("VAN_3_5T"))
                .andExpect(jsonPath("$[0].payloadKg").value(1100))
                .andExpect(jsonPath("$[0].ratePerKm").value(2.1))
                .andExpect(jsonPath("$[0].sealRequired").value(false))
                .andExpect(jsonPath("$[0].optional").doesNotExist());
    }

    @Test
    void plannerEndpointsRejectOtherRoles() throws Exception {
        mvc.perform(as(get("/api/v1/logistics/vehicle-types"), "PURCHASER")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/logistics/vehicle-types")).andExpect(status().isUnauthorized());
        mvc.perform(as(get("/api/v1/logistics/driver/trip/today"), "LOGISTICS_PLANNER")).andExpect(status().isForbidden());
    }

    @Test
    void vehicleClashIs409WithJsonDetail() throws Exception {
        when(planning.assign(any(), eq("TR-0418"), any())).thenThrow(new ConflictException("VEHICLE_ALREADY_ASSIGNED",
                "{\"plate\":\"ZS 4521K\",\"date\":\"21.11\",\"trip\":\"TR-0415\"}"));

        mvc.perform(as(post("/api/v1/logistics/trips/TR-0418/assignment"), "LOGISTICS_OPERATOR")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":null,\"driver\":\"Adam Krawczyk\",\"plate\":\"ZS 4521K\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VEHICLE_ALREADY_ASSIGNED"))
                .andExpect(jsonPath("$.detail").value("{\"plate\":\"ZS 4521K\",\"date\":\"21.11\",\"trip\":\"TR-0415\"}"));
    }

    @Test
    void reorderViolationIs422WithConstraint() throws Exception {
        when(planning.reorder(any(), eq("1188"), eq("TR-0412"), anyInt(), anyString())).thenThrow(new ConstraintViolationException(
                new PlanningDtos.ConstraintViolation(3, "Delikatesy Centrum", "Hotel Radisson", "Delikatesy Centrum",
                        "14:07", "10:00", "12:10", 117)));

        mvc.perform(as(post("/api/v1/logistics/planning/runs/1188/trips/TR-0412/reorder"), "LOGISTICS_PLANNER")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"index\":2,\"direction\":\"down\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CONSTRAINT_VIOLATION"))
                .andExpect(jsonPath("$.violation.lateMin").value(117))
                .andExpect(jsonPath("$.violation.movedCompany").value("Hotel Radisson"));
    }

    @Test
    void driverEventReturnsTripAndScan() throws Exception {
        DriverDtos.DriverTrip trip = new DriverDtos.DriverTrip("id", "TR-0412", "2026-11-26", "ZS 4521K", "SEMI",
                "PL4402117", "SZC1", "06:00", 618, 640, "IN_PROGRESS", 412300, null, null, null, 412300, List.of(), List.of());
        // e-mail comes from the JWT claim (TestJwts default), a client X-User-Email header is ignored
        when(drivers.handle(any(), eq("test@nexlify.test"), eq("TR-0412"), any())).thenReturn(new DriverDtos.DriverEventResult(trip,
                new DriverDtos.DriverScanResult(false, null, "HU_WRONG_STOP", "00359012340000008910", 2)));

        mvc.perform(as(post("/api/v1/logistics/driver/trips/TR-0412/events"), "DRIVER")
                        .header("X-User-Email", "spoofed@evil.test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"act-1\",\"type\":\"HU_SCANNED\",\"payload\":{\"stopId\":\"s\",\"sscc\":\"x\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trip.number").value("TR-0412"))
                .andExpect(jsonPath("$.trip.vehicleType").value("SEMI"))
                .andExpect(jsonPath("$.scan.ok").value(false))
                .andExpect(jsonPath("$.scan.code").value("HU_WRONG_STOP"))
                .andExpect(jsonPath("$.scan.stop").value(2))
                .andExpect(jsonPath("$.scan.unit").doesNotExist());
    }
}
