package com.marianciuc.nexifly.billing.settlement.report;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.company.CompanyData;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.company.CompanyProfileUnavailableException;
import com.marianciuc.nexifly.billing.settlement.FinanceAuditLog;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.OpenItemView;
import com.marianciuc.nexifly.billing.settlement.SettlementErrors;
import com.marianciuc.nexifly.billing.settlement.pdf.DunningLetterPdf;
import com.marianciuc.nexifly.billing.settlement.pdf.DunningLetterPdf.DunningLetter;
import com.marianciuc.nexifly.billing.settlement.pdf.PdfFile;
import com.marianciuc.nexifly.billing.settlement.pdf.SettlementPdf;
import com.marianciuc.nexifly.billing.settlement.report.SettlementReportService.DunningBasis;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Wezwanie do zapłaty (spec 5.11.5): a PDF of the counterparty's overdue direct sales invoices as of today, with a
 * deadline of 1…30 days (else 400). Nothing overdue → 409 {@code SETTLEMENT_NOTHING_OVERDUE}. Each letter is written to
 * the finance action log ({@code DUNNING_LETTER_GENERATED}: recipient, total, invoice numbers); there is no table of
 * letters and the PDF is not stored.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DunningService {

    public static final int MIN_DEADLINE_DAYS = 1;
    public static final int MAX_DEADLINE_DAYS = 30;
    /** Invoice numbers kept in the log entry; the rest is only counted (the entry has a size limit). */
    static final int AUDIT_NUMBERS_MAX = 100;

    private final SettlementReportService reports;
    private final CompanyDirectory companies;
    private final FinanceAuditLog audit;
    private final Clock clock;

    @Transactional
    public PdfFile letter(UUID counterpartyId, int deadlineDays) {
        if (deadlineDays < MIN_DEADLINE_DAYS || deadlineDays > MAX_DEADLINE_DAYS) {
            throw new BadRequestException("deadlineDays must be " + MIN_DEADLINE_DAYS + " to " + MAX_DEADLINE_DAYS);
        }
        UUID company = TenantContext.requireCompanyId();
        DunningBasis basis = reports.dunningBasis(counterpartyId);
        if (basis.items().isEmpty()) {
            throw SettlementErrors.nothingOverdue();
        }
        CompanyProfile creditor = creditor(company);
        BigDecimal total = Amounts.ZERO;
        for (OpenItemView i : basis.items()) {
            total = total.add(new BigDecimal(i.open()));
        }
        total = Amounts.scale(total);
        DunningLetter letter = new DunningLetter(creditor, basis.debtor(), basis.today(), blankToNull(creditor.getCity()),
                deadlineDays, basis.today().plusDays(deadlineDays), creditor.getIban(), basis.items(), total);
        byte[] pdf = DunningLetterPdf.render(letter);

        List<String> numbers = basis.items().stream().map(OpenItemView::number).toList();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("recipient", basis.debtor().name());
        details.put("total", total);
        details.put("deadlineDays", deadlineDays);
        details.put("itemCount", numbers.size());
        details.put("numbers", numbers.size() > AUDIT_NUMBERS_MAX ? numbers.subList(0, AUDIT_NUMBERS_MAX) : numbers);
        audit.record(company, FinanceAuditLog.DUNNING_LETTER_GENERATED, FinanceAuditLog.COUNTERPARTY, counterpartyId,
                basis.debtor().nip(), details);
        String file = "Wezwanie_" + SettlementPdf.asciiShort(basis.debtor().name()) + "_" + basis.today() + ".pdf";
        return new PdfFile(file, pdf);
    }

    private CompanyProfile creditor(UUID company) {
        try {
            return companies.resolve(new CompanyData(company, null, null, null, null));
        } catch (CompanyProfileUnavailableException e) {
            log.warn("No billing profile of company {}: {}", company, e.getMessage());
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                    "The company's details are unavailable");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
