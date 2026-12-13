package com.marianciuc.nexifly.logistic.api;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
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

/**
 * Logistics operations (frontend-api-map §11.2, `api/logistics/ops-queries.ts`). Every handler works on the fleet of the
 * caller's {@link CarrierScope}.
 */
@RestController
@RequestMapping("/api/v1/logistics")
@PreAuthorize(Roles.FLEET)
public class OperationsController {

    private final OperationsService ops;
    private final FleetService fleet;
    private final DockService docks;
    private final DocumentService documents;
    private final CarrierScopeResolver resolver;

    public OperationsController(OperationsService ops, FleetService fleet, DockService docks, DocumentService documents,
                                CarrierScopeResolver resolver) {
        this.ops = ops;
        this.fleet = fleet;
        this.docks = docks;
        this.documents = documents;
        this.resolver = resolver;
    }

    /** Functions of the platform carrier only: 403 {@code FLEET_ACCESS_DENIED} for a partner fleet. */
    private CarrierScope platform() {
        return resolver.current().requirePlatform();
    }

    @GetMapping("/reports")
    public OpsDtos.LogisticsReport report(@RequestParam String month) {
        return ops.report(resolver.current(), YearMonth.parse(month));
    }

    @GetMapping("/pool")
    public List<OpsDtos.PoolListShipment> pool() {
        return ops.poolList(resolver.current());
    }

    @GetMapping("/pool/transfers")
    public OpsDtos.TransfersOverview transfers() {
        return ops.transfers(platform());
    }

    @GetMapping("/vehicles/live")
    public List<OpsDtos.LiveVehicle> live() {
        return ops.live(resolver.current());
    }

    @GetMapping("/vehicle-types")
    public List<OpsDtos.VehicleTypeSpec> vehicleTypes() {
        resolver.current();
        return fleet.vehicleTypes();
    }

    @PutMapping("/vehicle-types/{code}")
    public OpsDtos.VehicleTypeSpec saveVehicleType(@PathVariable String code, @Valid @RequestBody OpsDtos.VehicleTypeSpec body) {
        platform();
        return fleet.saveVehicleType(code, body);
    }

    @GetMapping("/vehicles")
    public List<OpsDtos.FleetVehicle> vehicles() {
        return fleet.vehicles(resolver.current());
    }

    @GetMapping("/vehicles/{id}")
    public OpsDtos.VehicleDetail vehicle(@PathVariable String id) {
        return fleet.vehicle(resolver.current(), id);
    }

    @PostMapping("/vehicles")
    public OpsDtos.FleetVehicle createVehicle(@Valid @RequestBody OpsDtos.VehicleInput body) {
        return fleet.createVehicle(resolver.current(), body);
    }

    @PutMapping("/vehicles/{id}")
    public OpsDtos.FleetVehicle updateVehicle(@PathVariable String id, @Valid @RequestBody OpsDtos.VehicleInput body) {
        return fleet.updateVehicle(resolver.current(), id, body);
    }

    @PostMapping("/vehicles/{slug}/retire")
    public OpsDtos.FleetVehicle retireVehicle(@PathVariable String slug) {
        return fleet.retire(resolver.current(), slug);
    }

    @GetMapping("/drivers")
    public List<OpsDtos.FleetDriver> drivers() {
        return fleet.drivers(resolver.current());
    }

    @PutMapping("/drivers/{slug}")
    public OpsDtos.FleetDriver updateDriver(@PathVariable String slug, @RequestBody OpsDtos.DriverCardInput body) {
        return fleet.updateDriverCard(resolver.current(), slug, body);
    }

    /** Platform fleet only: a partner's drivers come from user accounts (users invitation with FLEET_DRIVER). */
    @PostMapping("/drivers/invitations")
    public OpsDtos.FleetDriver invite(@Valid @RequestBody OpsDtos.DriverInviteInput body) {
        return fleet.inviteDriver(platform(), body);
    }

    @GetMapping("/depots")
    public List<OpsDtos.DepotWithVehicles> depots() {
        return fleet.depots(resolver.current());
    }

    @PostMapping("/depots")
    public OpsDtos.Depot createDepot(@Valid @RequestBody OpsDtos.DepotInput body) {
        return fleet.saveDepot(resolver.current(), null, body);
    }

    @PutMapping("/depots/{code}")
    public OpsDtos.Depot updateDepot(@PathVariable String code, @Valid @RequestBody OpsDtos.DepotInput body) {
        return fleet.saveDepot(resolver.current(), code, body);
    }

    @GetMapping("/dock-board")
    public OpsDtos.DockBoard dockBoard(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return docks.board(platform(), date);
    }

    @PostMapping("/dock-board/remind")
    public OpsDtos.DockReminderResult remind(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return docks.remind(platform(), date);
    }

    @GetMapping("/shipments/at-risk")
    public List<OpsDtos.AtRiskShipment> atRisk() {
        return ops.atRisk(platform());
    }

    @PostMapping("/shipments/{id}/at-risk-actions")
    public OpsDtos.AtRiskActionResult atRiskAction(@PathVariable String id, @Valid @RequestBody OpsDtos.AtRiskActionInput body) {
        return ops.atRiskAction(platform(), id, body);
    }

    @GetMapping("/documents")
    public List<OpsDtos.TransportDocument> documents(@RequestParam(required = false) String tripId) {
        return documents.list(resolver.current(), tripId);
    }

    @GetMapping("/trips/{tripId}/documents")
    public List<OpsDtos.TransportDocument> tripDocuments(@PathVariable String tripId) {
        return documents.list(resolver.current(), tripId);
    }

    @GetMapping("/planning/settings")
    public OpsDtos.PlanningSettings settings() {
        return ops.settings(platform());
    }
}
