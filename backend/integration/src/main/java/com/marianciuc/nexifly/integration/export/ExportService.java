package com.marianciuc.nexifly.integration.export;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.integration.domain.ActingCompany;
import com.marianciuc.nexifly.integration.domain.DomainGateway;
import com.marianciuc.nexifly.integration.export.ExportDtos.CreateExportInput;
import com.marianciuc.nexifly.integration.export.ExportDtos.ExportJob;
import com.marianciuc.nexifly.integration.support.Actor;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;

/** Exports read the domains' public APIs on behalf of the caller (spec 24 §6), never a local copy of their data. */
@Service
public class ExportService {

    private static final Logger log = LoggerFactory.getLogger(ExportService.class);
    static final Map<String, String> FILE_PREFIX = Map.of("INVOICES", "faktury", "ORDERS", "zamowienia",
            "STOCK", "stany");
    /** Date fields used to keep only rows of the requested month. */
    static final List<String> DATE_FIELDS = List.of("issuedAt", "issueDate", "createdAt", "placedAt", "saleDate",
            "orderedAt", "date");

    private final ExportJobRepository exports;
    private final DomainGateway gateway;
    private final TenantGuard tenantGuard;
    private final Clock clock;

    public ExportService(ExportJobRepository exports, DomainGateway gateway, TenantGuard tenantGuard, Clock clock) {
        this.exports = exports;
        this.gateway = gateway;
        this.tenantGuard = tenantGuard;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<ExportJob> list() {
        return exports.findByCompanyIdOrderByCreatedAtDesc(Actor.companyId()).stream().map(ExportService::toDto).toList();
    }

    @Transactional
    public ExportJob create(CreateExportInput input) {
        CurrentUser user = Actor.user();
        ActingCompany acting = new ActingCompany(user.companyId(), user.userId(), List.copyOf(user.roles()),
                List.copyOf(user.capabilities()));
        List<Map<String, Object>> source;
        try {
            source = gateway.fetch(input.kind(), acting);
        } catch (RestClientException e) {
            log.warn("Export {} failed: {}", input.kind(), e.getMessage());
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                    "Źródło danych eksportu jest niedostępne. Spróbuj ponownie później.");
        }
        boolean snapshot = "STOCK".equals(input.kind());
        LocalDate today = LocalDate.now(clock);
        List<Map<String, Object>> rows = snapshot ? source : filterByMonth(source, input.period());
        Set<String> headerSet = new LinkedHashSet<>();
        rows.forEach(r -> headerSet.addAll(r.keySet()));
        List<String> headers = new ArrayList<>(headerSet);
        List<List<String>> cells = rows.stream()
                .map(r -> headers.stream().map(h -> r.get(h) == null ? "" : String.valueOf(r.get(h))).toList())
                .toList();
        byte[] content = "XLSX".equals(input.format()) ? SpreadsheetWriter.xlsx(headers, cells)
                : SpreadsheetWriter.csv(headers, cells);
        String stamp = snapshot ? today.toString() : input.period();
        ExportJobEn job = new ExportJobEn();
        job.setId(UUID.randomUUID());
        job.setCompanyId(user.companyId());
        job.setKind(input.kind());
        job.setPeriod(snapshot ? today.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
                : input.period().substring(5) + "." + input.period().substring(0, 4));
        job.setFormat(input.format());
        job.setFileName(FILE_PREFIX.get(input.kind()) + "_" + stamp + "." + input.format().toLowerCase());
        job.setContent(content);
        job.setSizeKb(Math.max(1, (int) Math.ceil(content.length / 1024.0)));
        job.setStatus("READY");
        job.setCreatedAt(clock.instant());
        job.setCreatedBy(user.userId());
        exports.save(job);
        return toDto(job);
    }

    @Transactional(readOnly = true)
    public ExportJobEn file(String id) {
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw new NotFoundException("Resource not found");
        }
        return tenantGuard.requireOwned(exports.findById(uuid), ExportJobEn::getCompanyId);
    }

    static List<Map<String, Object>> filterByMonth(List<Map<String, Object>> rows, String period) {
        return rows.stream().filter(r -> {
            for (String field : DATE_FIELDS) {
                Object v = r.get(field);
                if (v != null && !String.valueOf(v).isBlank()) {
                    return String.valueOf(v).startsWith(period);
                }
            }
            return true;
        }).toList();
    }

    static ExportJob toDto(ExportJobEn e) {
        return new ExportJob(e.getId().toString(), e.getFileName(), e.getKind(), e.getPeriod(), e.getCreatedAt(),
                e.getSizeKb(), e.getStatus());
    }
}
