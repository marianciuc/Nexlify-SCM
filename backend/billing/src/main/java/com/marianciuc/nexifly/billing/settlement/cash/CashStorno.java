package com.marianciuc.nexifly.billing.settlement.cash;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.AllocationOrigin;
import com.marianciuc.nexifly.billing.settlement.AllocationService;
import com.marianciuc.nexifly.billing.settlement.AllocationTargetType;
import com.marianciuc.nexifly.billing.settlement.AllocationTargets.AllocationRequest;
import com.marianciuc.nexifly.billing.settlement.EntryStatus;
import com.marianciuc.nexifly.billing.settlement.FinanceAuditLog;
import com.marianciuc.nexifly.billing.settlement.PaymentDirection;
import com.marianciuc.nexifly.billing.settlement.PaymentEntry;
import com.marianciuc.nexifly.billing.settlement.PaymentEntryRepository;
import com.marianciuc.nexifly.billing.settlement.PaymentJournalService;
import com.marianciuc.nexifly.billing.settlement.PaymentJournalService.NewEntry;
import com.marianciuc.nexifly.billing.settlement.PaymentJournalService.PartyData;
import com.marianciuc.nexifly.billing.settlement.PaymentMethod;
import com.marianciuc.nexifly.billing.settlement.PaymentPurpose;
import com.marianciuc.nexifly.billing.settlement.PaymentViews;
import com.marianciuc.nexifly.billing.settlement.SettlementAmounts;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.StornoInput;
import com.marianciuc.nexifly.billing.settlement.SettlementErrors;
import com.marianciuc.nexifly.billing.settlement.SettlementLock;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Black storno of a cash document of a closed period (spec §5.4.1): a new document of the opposite kind (KP → KW,
 * KW → KP) for the same amount, purpose and party, dated in the open period, {@code reverses_entry_id} = the original,
 * description {@code "Storno {number}: {reason}"}. It is posted like any cash document, so a KW storno must find the
 * money (409 {@code CASH_INSUFFICIENT_FUNDS}) and takes the number of its own date's year. For a counterparty document
 * the original's live allocations are released (origin {@code STORNO}) and the pair is then allocated to each other for
 * the full amount (target {@code PAYMENT}, origin {@code STORNO}); any other purpose is linked by
 * {@code reverses_entry_id} only (decision 7). One transaction under the company lock. A storno raises no payment
 * warnings: it records the reversal of money already accounted for.
 */
@Service
@RequiredArgsConstructor
public class CashStorno {

    private final PaymentEntryRepository entries;
    private final CashRegisterRepository registers;
    private final CashBook book;
    private final SettlementLock lock;
    private final PaymentJournalService journal;
    private final AllocationService allocations;
    private final FinanceAuditLog audit;
    private final PaymentViews views;

    /**
     * Reason (≤ 255) and date required (400). Only a posted cash document that is not a storno, has no posted storno and
     * is dated before the register's open period; otherwise 409 {@code CASH_STORNO_NOT_ALLOWED}. The storno's date
     * follows the open-period rules (422 {@code CASH_DATE_INVALID}, 409 {@code CASH_DATE_IN_CLOSED_PERIOD}).
     */
    @Transactional
    public PaymentView storno(UUID paymentId, StornoInput in) {
        String reason = SettlementAmounts.reason(in == null ? null : in.reason());
        LocalDate date = in.date();
        if (date == null) {
            throw new BadRequestException("date is required");
        }
        UUID company = TenantContext.requireCompanyId();
        lock.lock(company);
        PaymentEntry original = entries.findByIdAndCompanyId(paymentId, company)
                .orElseThrow(() -> new NotFoundException("Payment " + paymentId));
        if (original.getMethod() != PaymentMethod.CASH) {
            throw SettlementErrors.stornoNotAllowed(original.getNumber(), "only cash documents are reversed by storno");
        }
        if (original.getStatus() != EntryStatus.POSTED) {
            throw SettlementErrors.stornoNotAllowed(original.getNumber(), "it is cancelled");
        }
        if (original.getReversesEntryId() != null) {
            throw SettlementErrors.stornoNotAllowed(original.getNumber(), "it is a storno itself");
        }
        entries.findFirstByReversesEntryIdAndStatus(original.getId(), EntryStatus.POSTED).ifPresent(s -> {
            throw SettlementErrors.stornoNotAllowed(original.getNumber(), "it is already reversed by " + s.getNumber());
        });
        CashRegister r = registers.findById(original.getRegisterId()).orElseThrow();
        if (!original.getPaymentDate().isBefore(book.openFrom(r))) {
            throw SettlementErrors.stornoNotAllowed(original.getNumber(),
                    "it is in the open period; cancel it instead");
        }
        if (CashRegister.ARCHIVED.equals(r.getStatus())) {
            throw SettlementErrors.registerArchived(r.getCode());
        }
        book.requireDateInOpenPeriod(r, date);

        boolean counterparty = original.getPurpose() == PaymentPurpose.COUNTERPARTY;
        if (counterparty) {
            allocations.releaseAllOf(original, AllocationOrigin.STORNO, reason);
        }
        PartyData party = counterparty ? new PartyData(original.getCounterpartyId(), original.getCounterpartyName(),
                original.getCounterpartyNip(), original.getCounterpartyAddress()) : null;
        PaymentDirection opposite = original.getDirection() == PaymentDirection.IN ? PaymentDirection.OUT
                : PaymentDirection.IN;
        PaymentEntry storno = journal.post(new NewEntry(company, opposite, PaymentMethod.CASH, stornoPurpose(original),
                original.getAmount(), date, r, party, original.getPartyName(),
                "Storno " + original.getNumber() + ": " + reason, null, false, null, original.getId()));
        if (counterparty) {
            allocations.allocate(storno, List.of(new AllocationRequest(AllocationTargetType.PAYMENT, original.getId(),
                    original.getAmount())), AllocationOrigin.STORNO);
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("stornoId", storno.getId().toString());
        details.put("stornoNumber", storno.getNumber());
        details.put("date", date.toString());
        details.put("amount", original.getAmount());
        details.put("reason", reason);
        audit.record(company, FinanceAuditLog.PAYMENT_STORNO, FinanceAuditLog.PAYMENT, original.getId(),
                original.getNumber(), details);
        return views.view(storno);
    }

    /**
     * The storno keeps the original's purpose, except the bank operations: V7 allows {@code BANK_DEPOSIT} only on a KW
     * and {@code BANK_WITHDRAWAL} only on a KP, so the reverse of a deposit is recorded as a withdrawal and vice versa.
     */
    static PaymentPurpose stornoPurpose(PaymentEntry original) {
        return switch (original.getPurpose()) {
            case BANK_DEPOSIT -> PaymentPurpose.BANK_WITHDRAWAL;
            case BANK_WITHDRAWAL -> PaymentPurpose.BANK_DEPOSIT;
            default -> original.getPurpose();
        };
    }
}
