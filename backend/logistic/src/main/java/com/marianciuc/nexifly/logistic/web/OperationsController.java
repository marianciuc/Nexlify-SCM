package com.marianciuc.nexifly.logistic.web;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import com.marianciuc.nexifly.logistic.common.Roles;
import com.marianciuc.nexifly.logistic.ops.DockService;
import com.marianciuc.nexifly.logistic.ops.DocumentService;
import com.marianciuc.nexifly.logistic.ops.FleetService;
import com.marianciuc.nexifly.logistic.ops.OperationsService;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Logistics operations (frontend-api-map §11.2, `api/logistics/ops-queries.ts`). */
@RestController
@RequestMapping("/api/v1/logistics")
@PreAuthorize(Roles.LOGISTICS)
public class OperationsController {

    private final OperationsService ops;
    private final FleetService fleet;
    private final DockService docks;
    private final DocumentService documents;

    public OperationsController(OperationsService ops, FleetService fleet, DockService docks, DocumentService documents) {
        this.ops = ops;
        this.fleet = fleet;
        this.docks = docks;
        this.documents = documents;
    }

    @GetMapping("/reports")
    public OpsDtos.LogisticsReport report(@RequestParam String month) {
        return ops.report(YearMonth.parse(month));
    }

    @GetMapping("/pool")
    public List<OpsDtos.PoolListShipment> pool() {
        return ops.poolList();
    }

    @GetMapping("/pool/transfers")
    public OpsDtos.TransfersOverview transfers() {
        return ops.transfers();
    }

    @GetMapping("/vehicles/live")
    public List<OpsDtos.LiveVehicle> live() {
        return ops.live();
    }

    @GetMapping("/vehicle-types")
    public List<OpsDtos.VehicleTypeSpec> vehicleTypes() {
        return fleet.vehicleTypes();
    }

    @PutMapping("/vehicle-types/{code}")
    public OpsDtos.VehicleTypeSpec saveVehicleType(@PathVariable String code, @Valid @RequestBody OpsDtos.VehicleTypeSpec body) {
        return fleet.saveVehicleType(code, body);
    }

    @GetMapping("/vehicles")
    public List<OpsDtos.FleetVehicle> vehicles() {
        return fleet.vehicles();
    }

    @GetMapping("/vehicles/{id}")
    public OpsDtos.VehicleDetail vehicle(@PathVariable String id) {
        return fleet.vehicle(id);
    }

    @PostMapping("/vehicles")
    public OpsDtos.FleetVehicle createVehicle(@Valid @RequestBody OpsDtos.VehicleInput body) {
        return fleet.saveVehicle(null, body);
    }

    @PutMapping("/vehicles/{id}")
    public OpsDtos.FleetVehicle updateVehicle(@PathVariable String id, @Valid @RequestBody OpsDtos.VehicleInput body) {
        return fleet.saveVehicle(id, body);
    }

    @GetMapping("/drivers")
    public List<OpsDtos.FleetDriver> drivers() {
        return fleet.drivers();
    }

    @PostMapping("/drivers/invitations")
    public OpsDtos.FleetDriver invite(@Valid @RequestBody OpsDtos.DriverInviteInput body) {
        return fleet.inviteDriver(body);
    }

    @GetMapping("/depots")
    public List<OpsDtos.DepotWithVehicles> depots() {
        return fleet.depots();
    }

    @PostMapping("/depots")
    public OpsDtos.Depot createDepot(@Valid @RequestBody OpsDtos.DepotInput body) {
        return fleet.saveDepot(null, body);
    }

    @PutMapping("/depots/{code}")
    public OpsDtos.Depot updateDepot(@PathVariable String code, @Valid @RequestBody OpsDtos.DepotInput body) {
        return fleet.saveDepot(code, body);
    }

    @GetMapping("/dock-board")
    public OpsDtos.DockBoard dockBoard(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return docks.board(date);
    }

    @PostMapping("/dock-board/remind")
    public OpsDtos.DockReminderResult remind(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return docks.remind(date);
    }

    @GetMapping("/shipments/at-risk")
    public List<OpsDtos.AtRiskShipment> atRisk() {
        return ops.atRisk();
    }

    @PostMapping("/shipments/{id}/at-risk-actions")
    public OpsDtos.AtRiskActionResult atRiskAction(@PathVariable String id, @Valid @RequestBody OpsDtos.AtRiskActionInput body) {
        return ops.atRiskAction(id, body);
    }

    @GetMapping("/documents")
    public List<OpsDtos.TransportDocument> documents(@RequestParam(required = false) String tripId) {
        return documents.list(tripId);
    }

    @GetMapping("/trips/{tripId}/documents")
    public List<OpsDtos.TransportDocument> tripDocuments(@PathVariable String tripId) {
        return documents.list(tripId);
    }

    @GetMapping("/planning/settings")
    public OpsDtos.PlanningSettings settings() {
        return ops.settings();
    }
}
