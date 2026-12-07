package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.DocRef;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PartyRef;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentActions;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentSummary;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.RegisterRef;
import com.marianciuc.nexifly.billing.settlement.cash.CashBook;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegister;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegisterRepository;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Views of journal entries. A list is built from its page plus one batch query for the registers, never per row. */
@Component
@RequiredArgsConstructor
public class PaymentViews {

    private final PaymentEntryRepository entries;
    private final CashRegisterRepository registers;
    private final CashBook book;

    /** {@code KP}/{@code KW} for a cash document, else {@code null}. */
    public static String docType(PaymentEntry e) {
        if (e.getMethod() != PaymentMethod.CASH) {
            return null;
        }
        return e.getDirection() == PaymentDirection.IN ? "KP" : "KW";
    }

    /** The acknowledged warnings stored with the entry ({@code "CASH_LIMIT,SPLIT_PAYMENT"}). */
    public static List<String> warnings(PaymentEntry e) {
        String w = e.getAcknowledgedWarnings();
        return w == null || w.isBlank() ? List.of() : Arrays.stream(w.split(",")).map(String::trim).toList();
    }

    /**
     * What is still free to allocate: only a posted counterparty payment can ever be allocated, so a cancelled entry
     * and an OTHER / bank deposit / bank withdrawal entry have nothing.
     */
    public static BigDecimal unallocated(PaymentEntry e) {
        return e.getStatus() == EntryStatus.POSTED && e.getPurpose() == PaymentPurpose.COUNTERPARTY ? e.unallocated()
                : Amounts.ZERO;
    }

    /** Registers of {@code rows} by id, one query (none when no row is a cash document). */
    public Map<UUID, CashRegister> registersOf(Collection<PaymentEntry> rows) {
        Set<UUID> ids = rows.stream().map(PaymentEntry::getRegisterId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        return ids.isEmpty() ? Map.of()
                : registers.findAllById(ids).stream().collect(Collectors.toMap(CashRegister::getId, Function.identity()));
    }

    public List<PaymentSummary> summaries(List<PaymentEntry> rows) {
        Map<UUID, CashRegister> regs = registersOf(rows);
        return rows.stream().map(e -> {
            CashRegister r = e.getRegisterId() == null ? null : regs.get(e.getRegisterId());
            return new PaymentSummary(e.getId().toString(), e.getNumber(), e.getDirection().name(), e.getMethod().name(),
                    docType(e), e.getStatus().name(), Amounts.str(e.getAmount()), Amounts.str(unallocated(e)),
                    e.getPaymentDate().toString(), r == null ? null : r.getCode(),
                    e.getCounterpartyId() == null ? null : e.getCounterpartyId().toString(), e.getCounterpartyName(),
                    e.getPartyName(), e.getDescription(), warnings(e), e.getCreatedByEmail());
        }).toList();
    }

    public PaymentView view(PaymentEntry e) {
        CashRegister r = e.getRegisterId() == null ? null : registers.findById(e.getRegisterId()).orElse(null);
        DocRef reverses = e.getReversesEntryId() == null ? null
                : entries.findById(e.getReversesEntryId()).map(x -> new DocRef(x.getId().toString(), x.getNumber()))
                        .orElse(null);
        DocRef reversedBy = entries.findFirstByReversesEntryIdAndStatus(e.getId(), EntryStatus.POSTED)
                .map(x -> new DocRef(x.getId().toString(), x.getNumber())).orElse(null);
        Set<String> roles = TenantContext.current().map(CurrentUser::roles).orElse(Set.of());
        boolean read = roles.stream().anyMatch(SettlementRoles.READ_ROLES::contains);
        boolean operate = roles.stream().anyMatch(SettlementRoles.OPERATE_ROLES::contains);
        boolean manage = roles.stream().anyMatch(SettlementRoles.MANAGE_ROLES::contains);
        boolean posted = e.getStatus() == EntryStatus.POSTED;
        boolean cash = e.getMethod() == PaymentMethod.CASH;
        boolean inClosedPeriod = cash && r != null && e.getPaymentDate().isBefore(book.openFrom(r));
        PaymentActions actions = new PaymentActions(
                posted && operate && !inClosedPeriod,
                posted && manage && inClosedPeriod && e.getReversesEntryId() == null && reversedBy == null,
                posted && operate && e.getPurpose() == PaymentPurpose.COUNTERPARTY && e.unallocated().signum() > 0,
                cash && read);
        return new PaymentView(e.getId().toString(), e.getNumber(), e.getDirection().name(), e.getMethod().name(),
                e.getPurpose().name(), docType(e), e.getStatus().name(), Amounts.str(e.getAmount()),
                Amounts.str(e.getAllocatedAmount()), Amounts.str(unallocated(e)), e.getPaymentDate().toString(),
                r == null ? null : new RegisterRef(r.getId().toString(), r.getCode(), r.getName()),
                e.getCounterpartyId() == null ? null
                        : new PartyRef(e.getCounterpartyId().toString(), e.getCounterpartyName(), e.getCounterpartyNip()),
                e.getPartyName(), e.getDescription(), e.getBankReference(), e.isSplitPayment(), warnings(e), reverses,
                reversedBy, str(e.getCreatedAt()), e.getCreatedByEmail(), str(e.getCancelledAt()),
                e.getCancelledByEmail(), e.getCancelReason(), List.of(), actions);
    }

    private static String str(Instant at) {
        return at == null ? null : at.toString();
    }
}
