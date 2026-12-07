package com.marianciuc.nexifly.billing.settlement;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Request and response records of the settlement API (spec §7.1, §7.2). Amounts and dates are strings in views
 * ({@code "1230.00"}, {@code "2026-12-07"}); moments are ISO-8601. The frontend fixture honesty test parses this file:
 * keep every record {@code public} and without annotations.
 */
public final class SettlementDtos {

    private SettlementDtos() {
    }

    // ------------------------------------------------------------------------------------------ cash registers

    public record CashRegisterInput(String code, String name, LocalDate openingDate, String openingBalance, String note) {
    }

    public record CashRegisterView(String id, String code, String name, String status, String currency,
                                   String openingDate, String openingBalance, String balance, String openFrom,
                                   ReportRef lastReport, DayTotals today, long documentCount, RegisterActions actions) {
    }

    public record ReportRef(String id, String number, String periodFrom, String periodTo, String closingBalance,
                            String status) {
    }

    public record DayTotals(String in, String out) {
    }

    public record RegisterActions(boolean canOperate, boolean canEdit, boolean canArchive, boolean canCloseReport) {
    }

    public record ReasonInput(String reason) {
    }

    // ------------------------------------------------------------------------------------------ cash reports

    /** Closes the register's open period through {@code periodTo} (in {@code [openFrom, today]}). */
    public record CloseReportInput(LocalDate periodTo) {
    }

    /** A cash report; {@code lines} is {@code null} in lists. */
    public record CashReportView(String id, String number, String registerId, String registerCode, String registerName,
                                 String periodFrom, String periodTo, String openingBalance, String totalIn,
                                 String totalOut, String closingBalance, int documentCount, String status,
                                 String closedAt, String closedByEmail, String reopenedAt, String reopenedByEmail,
                                 String reopenReason, ReportActions actions, List<ReportLine> lines) {
    }

    public record ReportActions(boolean canReopen) {
    }

    /** A document of the report, by date then number; a cancelled one has {@code in}/{@code out} {@code null}. */
    public record ReportLine(String paymentId, String date, String number, String docType, String party,
                             String description, String in, String out, String balanceAfter, boolean cancelled) {
    }

    /** Black storno of a cash document: the new document's date (open period) and the reason. */
    public record StornoInput(LocalDate date, String reason) {
    }

    // ------------------------------------------------------------------------------------------ payment journal

    public record PaymentInput(String direction, String method, String purpose, String amount, LocalDate date,
                               UUID registerId, UUID counterpartyId, String partyName, String description,
                               String bankReference, Boolean splitPayment, List<AllocationInput> allocations,
                               Boolean autoAllocate, List<String> acknowledgedWarnings) {
    }

    public record AllocationInput(String targetType, UUID targetId, String amount) {
    }

    public record PaymentView(String id, String number, String direction, String method, String purpose,
                              String docType, String status, String amount, String allocated, String unallocated,
                              String date, RegisterRef register, PartyRef counterparty, String partyName,
                              String description, String bankReference, boolean splitPayment, List<String> warnings,
                              DocRef reverses, DocRef reversedBy, String createdAt, String createdByEmail,
                              String cancelledAt, String cancelledByEmail, String cancelReason,
                              List<AllocationView> allocations, PaymentActions actions) {
    }

    public record RegisterRef(String id, String code, String name) {
    }

    public record PartyRef(String id, String name, String nip) {
    }

    public record DocRef(String id, String number) {
    }

    public record PaymentActions(boolean canCancel, boolean canStorno, boolean canAllocate, boolean canPrint) {
    }

    public record PaymentSummary(String id, String number, String direction, String method, String docType,
                                 String status, String amount, String unallocated, String date, String registerCode,
                                 String counterpartyId, String counterpartyName, String partyName, String description,
                                 List<String> warnings, String createdByEmail) {
    }

    public record AllocationView(String id, String paymentId, String paymentNumber, String paymentDate,
                                 String paymentMethod, String targetType, String targetId, String targetNumber,
                                 String amount, String status, String origin, String createdAt, String createdByEmail,
                                 String releasedAt, String releasedByEmail, String releaseReason,
                                 AllocationActions actions) {
    }

    public record AllocationActions(boolean canRelease) {
    }

    /** Allocation of an existing payment: explicit rows or {@code autoAllocate}, never both. */
    public record AllocateInput(List<AllocationInput> allocations, Boolean autoAllocate,
                                List<String> acknowledgedWarnings) {
    }

    /** One row of an allocation proposal (the FIFO plan without writing). */
    public record ProposalRow(String targetType, String targetId, String targetNumber, String amount) {
    }
}
