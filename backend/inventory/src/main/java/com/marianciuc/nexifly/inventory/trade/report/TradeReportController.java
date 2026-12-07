package com.marianciuc.nexifly.inventory.trade.report;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.inventory.common.CostVisibility;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.trade.report.TradeReportService.ReportQuery;

/** Sales and purchase reports as JSON pages or a CSV export of the whole filtered set. */
@RestController
@RequestMapping("/api/v1/inventory/trade-reports")
public class TradeReportController {

    private static final MediaType CSV = MediaType.parseMediaType("text/csv; charset=UTF-8");

    private final TradeReportService service;

    public TradeReportController(TradeReportService service) {
        this.service = service;
    }

    @GetMapping("/sales")
    @PreAuthorize(Roles.TRADE_REPORT)
    public ResponseEntity<?> sales(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                   @RequestParam(required = false) String groupBy,
                                   @RequestParam(required = false) UUID counterpartyId,
                                   @RequestParam(required = false) UUID productId,
                                   @RequestParam(defaultValue = "json") String format,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "50") int size) {
        boolean csv = isCsv(format);
        ReportQuery q = service.query(from, to, groupBy, counterpartyId, productId);
        if (!csv) {
            return ResponseEntity.ok(service.sales(q, page, size));
        }
        boolean cost = CostVisibility.canSeeCost();
        List<String> header = cost
                ? List.of("label", "quantity", "revenueNet", "cogsNet", "marginNet", "marginPct")
                : List.of("label", "quantity", "revenueNet");
        List<List<Object>> rows = service.allSales(q, cost).stream()
                .map(r -> cost
                        ? List.<Object>of(r.label(), r.quantity(), r.revenueNet(), r.cogsNet(), r.marginNet(),
                                r.marginPct() == null ? "" : r.marginPct())
                        : List.<Object>of(r.label(), r.quantity(), r.revenueNet()))
                .toList();
        return csv("sprzedaz", q, CsvWriter.write(header, rows));
    }

    @GetMapping("/purchases")
    @PreAuthorize(Roles.TRADE_REPORT)
    public ResponseEntity<?> purchases(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                       @RequestParam(required = false) String groupBy,
                                       @RequestParam(required = false) UUID counterpartyId,
                                       @RequestParam(required = false) UUID productId,
                                       @RequestParam(defaultValue = "json") String format,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "50") int size) {
        boolean csv = isCsv(format);
        ReportQuery q = service.query(from, to, groupBy, counterpartyId, productId);
        if (!csv) {
            return ResponseEntity.ok(service.purchases(q, page, size));
        }
        List<List<Object>> rows = service.allPurchases(q).stream()
                .map(r -> List.<Object>of(r.label(), r.quantity(), r.amountNet(),
                        r.avgNetPrice() == null ? "" : r.avgNetPrice()))
                .toList();
        return csv("zakupy", q, CsvWriter.write(List.of("label", "quantity", "amountNet", "avgNetPrice"), rows));
    }

    private static boolean isCsv(String format) {
        if ("csv".equalsIgnoreCase(format)) {
            return true;
        }
        if ("json".equalsIgnoreCase(format)) {
            return false;
        }
        throw new BadRequestException("format must be json or csv");
    }

    /** The file name is built from the validated dates only. */
    private static ResponseEntity<byte[]> csv(String prefix, ReportQuery q, byte[] body) {
        return ResponseEntity.ok().contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + prefix + "-" + q.from() + "-" + q.to() + ".csv\"")
                .body(body);
    }
}
