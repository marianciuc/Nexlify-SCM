package com.marianciuc.nexifly.logistic.api;

import java.time.LocalDate;
import java.util.List;

import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.common.Roles;
import com.marianciuc.nexifly.logistic.domain.Enums.RunTrigger;
import com.marianciuc.nexifly.logistic.planning.PlanningRunService;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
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

/** Route planner (frontend-api-map §11.1, `api/logistics/planning-queries.ts`). */
@RestController
@RequestMapping("/api/v1/logistics")
@PreAuthorize(Roles.FLEET)
public class PlanningController {

    private final PlanningRunService planning;
    private final CarrierScopeResolver resolver;

    public PlanningController(PlanningRunService planning, CarrierScopeResolver resolver) {
        this.planning = planning;
        this.resolver = resolver;
    }

    @GetMapping("/planning/pool")
    public List<PlanningDtos.PoolShipment> pool(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return planning.pool(resolver.current(), date);
    }

    @GetMapping("/planning/runs")
    public List<PlanningDtos.PlanningRun> runs() {
        return planning.runs(resolver.current());
    }

    @GetMapping("/planning/runs/{runId}")
    public PlanningDtos.PlanningRun run(@PathVariable String runId) {
        return planning.run(resolver.current(), runId);
    }

    @PostMapping("/planning/runs")
    public PlanningDtos.PlanningRun start(@Valid @RequestBody PlanningDtos.StartRunRequest body) {
        return planning.start(resolver.current(), LocalDate.parse(body.date()), RunTrigger.MANUAL);
    }

    @PostMapping("/planning/runs/{runId}/approve")
    public PlanningDtos.ApproveResult approve(@PathVariable String runId) {
        return planning.approve(resolver.current(), runId);
    }

    @PostMapping("/planning/runs/{runId}/reject")
    public PlanningDtos.PlanningRun reject(@PathVariable String runId, @RequestBody PlanningDtos.RejectRunRequest body) {
        return planning.reject(resolver.current(), runId, body.reason(), body.comment());
    }

    @PostMapping("/planning/runs/{runId}/trips/{tripId}/reorder")
    public PlanningDtos.PlanTrip reorder(@PathVariable String runId, @PathVariable String tripId,
                                         @Valid @RequestBody PlanningDtos.ReorderRequest body) {
        return planning.reorder(resolver.current(), runId, tripId, body.index(), body.direction());
    }

    @GetMapping("/planning/fleet")
    public PlanningDtos.PlanningFleet fleet(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return planning.fleet(resolver.current(), date);
    }

    @GetMapping("/planning/params")
    public PlanningDtos.PlanningParams params() {
        return planning.params(resolver.current());
    }

    @PutMapping("/planning/params")
    public PlanningDtos.PlanningParams saveParams(@Valid @RequestBody PlanningDtos.PlanningParams body) {
        return planning.saveParams(resolver.current(), body);
    }

    @GetMapping("/trips")
    public List<PlanningDtos.Trip> trips() {
        return planning.trips(resolver.current());
    }

    @GetMapping("/trips/{tripId}")
    public PlanningDtos.Trip trip(@PathVariable String tripId) {
        return planning.tripView(resolver.current(), tripId);
    }

    @PostMapping("/trips/{tripId}/assignment")
    public PlanningDtos.AssignTripResult assign(@PathVariable String tripId,
                                                @Valid @RequestBody PlanningDtos.AssignTripRequest body) {
        return planning.assign(resolver.current(), tripId, body);
    }

    @PostMapping("/trips/{tripId}/cancel")
    public PlanningDtos.Trip cancel(@PathVariable String tripId) {
        return planning.cancel(resolver.current(), tripId);
    }
}
