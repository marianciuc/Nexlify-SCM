package com.marianciuc.nexifly.billing.settlement.pdf;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyData;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.company.CompanyProfileUnavailableException;
import com.marianciuc.nexifly.billing.settlement.PaymentEntry;
import com.marianciuc.nexifly.billing.settlement.PaymentEntryRepository;
import com.marianciuc.nexifly.billing.settlement.PaymentMethod;
import com.marianciuc.nexifly.billing.settlement.PaymentViews;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CashReportView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentView;
import com.marianciuc.nexifly.billing.settlement.SettlementErrors;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegister;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegisterRepository;
import com.marianciuc.nexifly.billing.settlement.cash.CashReportService;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads what the KP/KW and RK PDFs print, scoped to the caller's company (another company's id is 404). The PDFs are
 * drawn from the stored rows on every request and never stored.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettlementPdfService {

    private final PaymentEntryRepository entries;
    private final PaymentViews views;
    private final CashRegisterRepository registers;
    private final CashReportService reports;
    private final CompanyDirectory companies;

    /** KP/KW of a cash payment; any other payment → 404 {@code PAYMENT_PDF_NOT_AVAILABLE}. */
    @Transactional
    public PdfFile cashDocument(UUID id) {
        UUID company = TenantContext.requireCompanyId();
        PaymentEntry e = entries.findByIdAndCompanyId(id, company)
                .orElseThrow(() -> new NotFoundException("Payment " + id));
        if (e.getMethod() != PaymentMethod.CASH || e.getRegisterId() == null) {
            throw SettlementErrors.paymentPdfNotAvailable(e.getNumber());
        }
        CashRegister register = registers.findById(e.getRegisterId())
                .orElseThrow(() -> new NotFoundException("Payment " + id));
        PaymentView v = views.view(e);
        List<AllocationView> allocations = v.allocations();
        byte[] pdf = CashDocumentPdf.render(e, allocations, profile(company), register, v.reverses(), v.reversedBy());
        return new PdfFile(SettlementPdf.fileName(e.getNumber()), pdf);
    }

    /** RK of a cash report (closed or reopened). */
    @Transactional
    public PdfFile cashReport(UUID id) {
        UUID company = TenantContext.requireCompanyId();
        CashReportView v = reports.get(id);
        return new PdfFile(SettlementPdf.fileName(v.number()), CashReportPdf.render(v, profile(company)));
    }

    private CompanyProfile profile(UUID company) {
        try {
            return companies.resolve(new CompanyData(company, null, null, null, null));
        } catch (CompanyProfileUnavailableException e) {
            log.warn("No billing profile of company {}: {}", company, e.getMessage());
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                    "The company's details are unavailable");
        }
    }
}
