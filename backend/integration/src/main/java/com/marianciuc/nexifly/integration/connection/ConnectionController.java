package com.marianciuc.nexifly.integration.connection;

import com.marianciuc.nexifly.integration.connection.ConnectionDtos.CreateConnectionInput;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.CreatedConnection;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.FieldMapping;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.IntegrationConnection;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.IntegrationsSummary;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.RotateKeyInput;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/integrations} — connections, API keys, mapping, summary (SCR-807/808). COMPANY_ADMIN only. */
@RestController
@RequestMapping("/api/v1/integrations")
@PreAuthorize("hasRole('COMPANY_ADMIN')")
public class ConnectionController {

    private final ConnectionService service;

    public ConnectionController(ConnectionService service) {
        this.service = service;
    }

    @GetMapping("/connections")
    public List<IntegrationConnection> list() {
        return service.list();
    }

    @GetMapping("/connections/{connectionId}")
    public IntegrationConnection get(@PathVariable String connectionId) {
        return service.get(connectionId);
    }

    @PostMapping("/connections")
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedConnection create(@Valid @RequestBody CreateConnectionInput input) {
        return service.create(input);
    }

    @PostMapping("/connections/{connectionId}/revoke")
    public IntegrationConnection revoke(@PathVariable String connectionId) {
        return service.revoke(connectionId);
    }

    /** WS-0b: new secret (shown once), optional grace period for the old one. */
    @PostMapping("/connections/{connectionId}/rotate")
    public CreatedConnection rotate(@PathVariable String connectionId,
                                    @Valid @RequestBody(required = false) RotateKeyInput input) {
        return service.rotate(connectionId, input);
    }

    @GetMapping("/connections/{connectionId}/mapping")
    public FieldMapping mapping(@PathVariable String connectionId) {
        return service.mapping(connectionId);
    }

    @PutMapping("/connections/{connectionId}/mapping")
    public FieldMapping saveMapping(@PathVariable String connectionId, @Valid @RequestBody FieldMapping mapping) {
        return service.saveMapping(connectionId, mapping);
    }

    @GetMapping("/summary")
    public IntegrationsSummary summary() {
        return service.summary();
    }
}
