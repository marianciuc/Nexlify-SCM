package com.marianciuc.nexifly.integration.export;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;

public final class ExportDtos {

    private ExportDtos() {
    }

    public record ExportJob(String id, String fileName, String kind, String period, Instant createdAt, int sizeKb,
                            String status) {
    }

    public record CreateExportInput(@NotNull @Pattern(regexp = "INVOICES|ORDERS|STOCK") String kind,
                                    @NotNull @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])") String period,
                                    @NotNull @Pattern(regexp = "XLSX|CSV") String format) {
    }
}
