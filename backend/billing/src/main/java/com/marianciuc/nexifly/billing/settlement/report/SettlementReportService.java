package com.marianciuc.nexifly.billing.settlement.report;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementState;
import com.marianciuc.nexifly.billing.settlement.CounterpartySnapshot;
import com.marianciuc.nexifly.billing.settlement.CounterpartySnapshotRepository;
import com.marianciuc.nexifly.billing.settlement.PaymentEntryRepository;
import com.marianciuc.nexifly.billing.settlement.PaymentJournalService.CsvFile;
import com.marianciuc.nexifly.billing.settlement.PaymentViews;
import com.marianciuc.nexifly.billing.settlement.SettlementCsv;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AgingRow;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AgingView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CounterpartyBalanceRow;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CounterpartyCard;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CounterpartySettlementView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ExceptionRow;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.OpenItemView;
import com.marianciuc.nexifly.billing.settlement.SettlementErrors;
import com.marianciuc.nexifly.billing.settlement.SettlementProperties;
import com.marianciuc.nexifly.billing.settlement.report.InterestEstimator.Rate;
import com.marianciuc.nexifly.billing.settlement.report.SettlementQueries.AgingData;
import com.marianciuc.nexifly.billing.settlement.report.SettlementQueries.CardData;
import com.marianciuc.nexifly.billing.settlement.report.SettlementQueries.ExceptionData;
import com.marianciuc.nexifly.billing.settlement.report.SettlementQueries.ItemRow;
import com.marianciuc.nexifly.billing.settlement.report.SettlementQueries.PaymentTotals;
import com.marianciuc.nexifly.billing.settlement.report.SettlementQueries.SideTotals;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.commons.web.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rozrachunki (spec §5.11): balances, open items, aging and exceptions of the caller's company, computed on the fly and
 * read-only. {@code today} is the injected clock's day in Europe/Warsaw. Every list is bounded: pages hold at most 100
 * rows, CSV at most {@code billing.settlement.csv-max-rows}, the counterparty card at most {@link #CARD_ROWS} per list.
 * The number of SQL statements does not depend on the number of counterparties.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class SettlementReportService {

    public static final int MAX_PAGE_SIZE = 100;
    static final int CARD_ROWS = 100;
    /** Most invoices one payment demand lists; more is refused (409), never cut. */
    static final int DUNNING_ROWS = 2_000;
    static final int RECENT_PAYMENTS = 10;
    private static final int Q_MAX = 100;
    private static final String ALL = "ALL";
    private static final String TOTAL = "total";

    private final SettlementQueries queries;
    private final StatutoryInterestRates rates;
    private final SettlementProperties properties;
    private final PaymentEntryRepository payments;
    private final PaymentViews paymentViews;
    private final CounterpartySnapshotRepository snapshots;
    private final Clock clock;

    // ------------------------------------------------------------------------------------------ balances

    public PageResponse<CounterpartyBalanceRow> balances(String q, boolean overdueOnly, String side, Pageable p) {
        List<CounterpartyBalanceRow> rows = filtered(q, overdueOnly, side);
        int size = Math.clamp(p.getPageSize(), 1, MAX_PAGE_SIZE);
        long from = Math.min((long) p.getPageNumber() * size, rows.size());
        List<CounterpartyBalanceRow> page = rows.subList((int) from, (int) Math.min(from + size, rows.size()));
        return PageResponse.of(page, p.getPageNumber(), size, rows.size());
    }

    public CsvFile balancesCsv(String q, boolean overdueOnly, String side) {
        List<CounterpartyBalanceRow> rows = filtered(q, overdueOnly, side);
        int max = properties.csvMaxRows();
        List<List<String>> lines = new ArrayList<>();
        for (CounterpartyBalanceRow r : rows.subList(0, Math.min(max, rows.size()))) {
            lines.add(List.of(r.counterpartyId(), r.name(), nz(r.nip()), r.receivableOpen(), r.receivableOverdue(),
                    r.payableOpen(), r.payableOverdue(), r.unallocatedIn(), r.unallocatedOut(), r.net(),
                    r.oldestOverdueDays() == null ? "" : r.oldestOverdueDays().toString(), nz(r.lastPaymentDate()), nz(r.interestEstimate())));
        }
        byte[] content = SettlementCsv.write(List.of("counterpartyId", "name", "nip", "receivableOpen",
                "receivableOverdue", "payableOpen", "payableOverdue", "unallocatedIn", "unallocatedOut", "net",
                "oldestOverdueDays", "lastPaymentDate", "interestEstimate"), lines);
        return new CsvFile("rozrachunki-kontrahenci-" + today() + ".csv", content, rows.size() > max);
    }

    private List<CounterpartyBalanceRow> filtered(String q, boolean overdueOnly, String side) {
        String sideFilter = side(side, true);
        if (q != null && q.length() > Q_MAX) {
            throw new BadRequestException("q must be at most " + Q_MAX + " characters");
        }
        String needle = q == null || q.isBlank() ? null : q.trim().toLowerCase(Locale.ROOT);
        return balanceRows(TenantContext.requireCompanyId(), null).stream()
                .filter(r -> needle == null || r.name().toLowerCase(Locale.ROOT).contains(needle)
                        || r.nip() != null && r.nip().contains(needle))
                .filter(r -> sideFilter.equals(ALL) || (sideFilter.equals(SettlementQueries.RECEIVABLE)
                        ? positive(r.receivableOpen()) : positive(r.payableOpen())))
                .filter(r -> !overdueOnly || (sideFilter.equals(SettlementQueries.RECEIVABLE)
                        ? positive(r.receivableOverdue())
                        : sideFilter.equals(SettlementQueries.PAYABLE) ? positive(r.payableOverdue())
                                : positive(r.receivableOverdue()) || positive(r.payableOverdue())))
                .toList();
    }

    /** One row per counterparty with an item or a posted payment (or only {@code only}), by name. Three statements. */
    private List<CounterpartyBalanceRow> balanceRows(UUID company, UUID only) {
        LocalDate today = today();
        Map<UUID, Accumulator> byId = new LinkedHashMap<>();
        for (SideTotals t : queries.sideTotals(company, today, SettlementQueries.RECEIVABLE, only)) {
            byId.computeIfAbsent(t.counterpartyId(), k -> new Accumulator()).receivable = t;
        }
        for (SideTotals t : queries.sideTotals(company, today, SettlementQueries.PAYABLE, only)) {
            byId.computeIfAbsent(t.counterpartyId(), k -> new Accumulator()).payable = t;
        }
        for (PaymentTotals t : queries.paymentTotals(company, only)) {
            byId.computeIfAbsent(t.counterpartyId(), k -> new Accumulator()).payment = t;
        }
        Map<UUID, List<SettlementQueries.OverdueItem>> overdue = new java.util.HashMap<>();
        for (SettlementQueries.OverdueItem o : queries.overdueDirect(company, today, only)) {
            overdue.computeIfAbsent(o.counterpartyId(), k -> new ArrayList<>()).add(o);
        }
        List<Rate> rateList = overdue.isEmpty() ? List.of() : rates.all();
        List<CounterpartyBalanceRow> rows = new ArrayList<>();
        byId.forEach((id, a) -> rows.add(a.row(id, interest(overdue.get(id), today, rateList))));
        rows.sort(Comparator.comparing((CounterpartyBalanceRow r) -> r.name().toLowerCase(Locale.ROOT))
                .thenComparing(CounterpartyBalanceRow::counterpartyId));
        return rows;
    }

    /** Sum of the rounded item estimates; {@code null} when one has no rate, {@code 0.00} with nothing overdue. */
    private static String interest(List<SettlementQueries.OverdueItem> items, LocalDate today, List<Rate> rateList) {
        BigDecimal sum = Amounts.ZERO;
        for (SettlementQueries.OverdueItem o : items == null ? List.<SettlementQueries.OverdueItem>of() : items) {
            var e = InterestEstimator.estimate(o.open(), o.dueDate(), today, rateList);
            if (e.isEmpty()) {
                return null;
            }
            sum = sum.add(e.get());
        }
        return Amounts.str(sum);
    }

    /** The three aggregates of one counterparty; M6 for {@code net}. */
    private static final class Accumulator {
        SideTotals receivable;
        SideTotals payable;
        PaymentTotals payment;

        CounterpartyBalanceRow row(UUID id, String interest) {
            BigDecimal recNet = receivable == null ? Amounts.ZERO : receivable.openNet();
            BigDecimal payNet = payable == null ? Amounts.ZERO : payable.openNet();
            BigDecimal in = payment == null ? Amounts.ZERO : payment.unallocatedIn();
            BigDecimal out = payment == null ? Amounts.ZERO : payment.unallocatedOut();
            Integer oldest = receivable == null ? (payable == null ? null : payable.oldestOverdue())
                    : payable == null || payable.oldestOverdue() == null ? receivable.oldestOverdue()
                    : receivable.oldestOverdue() == null ? payable.oldestOverdue()
                    : Integer.valueOf(Math.max(receivable.oldestOverdue(), payable.oldestOverdue()));
            return new CounterpartyBalanceRow(id.toString(), name(), nip(),
                    Amounts.str(receivable == null ? null : receivable.openPositive()),
                    Amounts.str(receivable == null ? null : receivable.overdue()),
                    Amounts.str(payable == null ? null : payable.openPositive()),
                    Amounts.str(payable == null ? null : payable.overdue()), Amounts.str(in), Amounts.str(out),
                    Amounts.str(recNet.subtract(payNet).subtract(in).add(out)), oldest,
                    payment == null || payment.lastPayment() == null ? null : payment.lastPayment().toString(), interest);
        }

        /** Name (and NIP) of the latest document: the snapshot's when there is one (all three agree then). */
        private String name() {
            return latest(receivable == null ? null : receivable.docDate(), receivable == null ? null : receivable.name(),
                    payable == null ? null : payable.docDate(), payable == null ? null : payable.name(),
                    payment == null ? null : payment.lastPayment(), payment == null ? null : payment.name());
        }

        private String nip() {
            return latest(receivable == null ? null : receivable.docDate(), receivable == null ? null : receivable.nip(),
                    payable == null ? null : payable.docDate(), payable == null ? null : payable.nip(),
                    payment == null ? null : payment.lastPayment(), payment == null ? null : payment.nip());
        }

        private static String latest(LocalDate d1, String v1, LocalDate d2, String v2, LocalDate d3, String v3) {
            String best = v1;
            LocalDate bestDate = d1;
            if (v2 != null && (best == null || d2 != null && (bestDate == null || d2.isAfter(bestDate)))) {
                best = v2;
                bestDate = d2;
            }
            if (v3 != null && (best == null || d3 != null && (bestDate == null || d3.isAfter(bestDate)))) {
                best = v3;
            }
            return best;
        }
    }

    // ------------------------------------------------------------------------------------------ one counterparty

    public CounterpartySettlementView counterparty(UUID counterpartyId) {
        UUID company = TenantContext.requireCompanyId();
        LocalDate today = today();
        List<CounterpartyBalanceRow> found = balanceRows(company, counterpartyId);
        if (found.isEmpty()) {
            throw new NotFoundException("Counterparty " + counterpartyId);
        }
        CounterpartyBalanceRow summary = found.getFirst();
        List<Rate> rateList = rates.all();
        PageRequest cardRows = PageRequest.of(0, CARD_ROWS);
        List<ItemRow> receivables = queries.openItems(company, today, SettlementQueries.RECEIVABLE, counterpartyId,
                false, null, CARD_ROWS, 0);
        List<ItemRow> payables = queries.openItems(company, today, SettlementQueries.PAYABLE, counterpartyId, false,
                null, CARD_ROWS, 0);
        return new CounterpartySettlementView(card(company, counterpartyId, summary),
                summary, items(receivables, today, rateList), items(payables, today, rateList),
                paymentViews.summaries(payments.findUnallocatedOf(company, counterpartyId, cardRows)),
                paymentViews.summaries(payments.findByCompanyIdAndCounterpartyIdOrderByPaymentDateDescNumberDesc(
                        company, counterpartyId, PageRequest.of(0, RECENT_PAYMENTS))),
                queries.exceptions(company, today, counterpartyId, CARD_ROWS, 0).stream().map(this::exception)
                        .toList());
    }

    /** What a payment demand needs: the debtor's card and its overdue direct sales items (open > 0), oldest due first. */
    public record DunningBasis(CounterpartyCard debtor, LocalDate today, List<OpenItemView> items) {
    }

    /**
     * The debtor and the overdue {@code DIRECT} sales invoices of the counterparty as of today; a counterparty without
     * an item or payment in the caller's company is 404 {@code NOT_FOUND}. The list may be empty.
     */
    public DunningBasis dunningBasis(UUID counterpartyId) {
        return dunningBasis(counterpartyId, DUNNING_ROWS);
    }

    /**
     * As above with the row cap: the filter is applied in the query and one row more than {@code max} is read, so a
     * counterparty over the cap is refused (409 {@code SETTLEMENT_DEMAND_TOO_LARGE}) instead of getting a letter whose
     * total silently misses invoices.
     */
    DunningBasis dunningBasis(UUID counterpartyId, int max) {
        UUID company = TenantContext.requireCompanyId();
        LocalDate today = today();
        List<CounterpartyBalanceRow> found = balanceRows(company, counterpartyId);
        if (found.isEmpty()) {
            throw new NotFoundException("Counterparty " + counterpartyId);
        }
        List<ItemRow> rows = queries.overdueDirectItems(company, today, counterpartyId, max + 1);
        if (rows.size() > max) {
            throw SettlementErrors.demandTooLarge(max);
        }
        List<OpenItemView> items = rows.stream().map(r -> item(r, today, List.of())).toList();
        return new DunningBasis(card(company, counterpartyId, found.getFirst()), today, items);
    }

    private CounterpartyCard card(UUID company, UUID id, CounterpartyBalanceRow summary) {
        CounterpartySnapshot s = snapshots.findById(new CounterpartySnapshot.Key(company, id)).orElse(null);
        if (s != null) {
            return new CounterpartyCard(id.toString(), s.getName(), s.getNip(), s.getStreet(), s.getPostalCode(),
                    s.getCity(), s.getCountry());
        }
        CardData c = queries.latestCard(company, id);
        return new CounterpartyCard(id.toString(), summary.name(), summary.nip(), c == null ? null : c.street(),
                c == null ? null : c.postalCode(), c == null ? null : c.city(), c == null ? null : c.country());
    }

    // ------------------------------------------------------------------------------------------ open items

    public PageResponse<OpenItemView> openItems(String side, UUID counterpartyId, boolean overdueOnly, String bucket,
                                                Pageable p) {
        String sideFilter = side(side, true);
        checkBucket(bucket);
        UUID company = TenantContext.requireCompanyId();
        LocalDate today = today();
        String sideArg = sideFilter.equals(ALL) ? null : sideFilter;
        int size = Math.clamp(p.getPageSize(), 1, MAX_PAGE_SIZE);
        long total = queries.countOpenItems(company, today, sideArg, counterpartyId, overdueOnly, bucket);
        List<ItemRow> rows = total == 0 ? List.of()
                : queries.openItems(company, today, sideArg, counterpartyId, overdueOnly, bucket, size,
                        (long) p.getPageNumber() * size);
        return PageResponse.of(items(rows, today, rows.isEmpty() ? List.of() : rates.all()), p.getPageNumber(), size,
                total);
    }

    public CsvFile openItemsCsv(String side, UUID counterpartyId, boolean overdueOnly, String bucket) {
        String sideFilter = side(side, true);
        checkBucket(bucket);
        UUID company = TenantContext.requireCompanyId();
        LocalDate today = today();
        int max = properties.csvMaxRows();
        List<ItemRow> rows = queries.openItems(company, today, sideFilter.equals(ALL) ? null : sideFilter,
                counterpartyId, overdueOnly, bucket, max + 1, 0);
        List<OpenItemView> views = items(rows.subList(0, Math.min(max, rows.size())), today,
                rows.isEmpty() ? List.of() : rates.all());
        List<List<String>> lines = new ArrayList<>();
        for (OpenItemView v : views) {
            lines.add(List.of(v.side(), nz(v.kind()), nz(v.faKind()), v.number(), nz(v.counterpartyName()),
                    nz(v.issueDate()), nz(v.dueDate()), v.payable(), v.settled(), v.open(), v.paymentStatus(),
                    v.daysOverdue() == null ? "" : v.daysOverdue().toString(), nz(v.bucket()), nz(v.interestEstimate()),
                    Boolean.toString(v.splitPayment())));
        }
        byte[] content = SettlementCsv.write(List.of("side", "kind", "faKind", "number", "counterparty", "issueDate",
                "dueDate", "payable", "settled", "open", "paymentStatus", "daysOverdue", "bucket", "interestEstimate",
                "splitPayment"), lines);
        return new CsvFile("rozrachunki-pozycje-" + today + ".csv", content, rows.size() > max);
    }

    private List<OpenItemView> items(List<ItemRow> rows, LocalDate today, List<Rate> rateList) {
        return rows.stream().map(r -> item(r, today, rateList)).toList();
    }

    /** Interest only for an overdue direct sales invoice (never an advance, never a purchase). */
    private static OpenItemView item(ItemRow r, LocalDate today, List<Rate> rateList) {
        Integer days = r.days();
        String interest = null;
        if (SettlementQueries.RECEIVABLE.equals(r.side()) && "DIRECT".equals(r.kind()) && days != null && days > 0
                && r.open().signum() > 0 && r.dueDate() != null) {
            interest = InterestEstimator.estimate(r.open(), r.dueDate(), today, rateList).map(Amounts::str)
                    .orElse(null);
        }
        return new OpenItemView(r.side(), r.targetType(), r.id().toString(), r.number(), r.kind(), r.faKind(),
                r.counterpartyId().toString(), r.counterpartyName(), str(r.issueDate()), str(r.dueDate()),
                Amounts.str(r.payable()), Amounts.str(r.settled()), Amounts.str(r.open()),
                InvoiceSettlementState.status(true, r.payable(), r.settled()).name(), days,
                days == null ? null : AgingBuckets.of(days), interest, r.splitPayment());
    }

    // ------------------------------------------------------------------------------------------ aging

    public AgingView aging(String side) {
        String s = side(side, false);
        List<AgingData> data = queries.aging(TenantContext.requireCompanyId(), today(), s);
        Map<String, BigDecimal> sums = new LinkedHashMap<>();
        AgingBuckets.BUCKETS.forEach(b -> sums.put(b, Amounts.ZERO));
        List<AgingRow> rows = new ArrayList<>();
        for (AgingData d : data) {
            Map<String, String> amounts = new LinkedHashMap<>();
            BigDecimal total = Amounts.ZERO;
            for (String b : AgingBuckets.BUCKETS) {
                BigDecimal v = Amounts.scale(d.amounts().get(b));
                amounts.put(b, Amounts.str(v));
                sums.merge(b, v, BigDecimal::add);
                total = total.add(v);
            }
            rows.add(new AgingRow(d.counterpartyId().toString(), d.name(), amounts, Amounts.str(total)));
        }
        Map<String, String> totals = new LinkedHashMap<>();
        BigDecimal all = Amounts.ZERO;
        for (String b : AgingBuckets.BUCKETS) {
            totals.put(b, Amounts.str(sums.get(b)));
            all = all.add(sums.get(b));
        }
        totals.put(TOTAL, Amounts.str(all));
        return new AgingView(s, today().toString(), AgingBuckets.BUCKETS, rows, totals);
    }

    public CsvFile agingCsv(String side) {
        AgingView view = aging(side);
        int max = properties.csvMaxRows();
        List<List<String>> lines = new ArrayList<>();
        for (AgingRow r : view.rows().subList(0, Math.min(max, view.rows().size()))) {
            lines.add(agingLine(r.counterpartyId(), r.name(), r.amounts(), r.total()));
        }
        lines.add(agingLine("", "TOTAL", view.totals(), view.totals().get(TOTAL)));
        List<String> header = new ArrayList<>(List.of("counterpartyId", "counterparty"));
        header.addAll(AgingBuckets.BUCKETS);
        header.add(TOTAL);
        return new CsvFile("rozrachunki-aging-" + view.side().toLowerCase(Locale.ROOT) + "-" + view.asOf() + ".csv",
                SettlementCsv.write(header, lines), view.rows().size() > max);
    }

    private static List<String> agingLine(String id, String name, Map<String, String> amounts, String total) {
        List<String> line = new ArrayList<>(List.of(id, name));
        AgingBuckets.BUCKETS.forEach(b -> line.add(amounts.get(b)));
        line.add(total);
        return line;
    }

    // ------------------------------------------------------------------------------------------ exceptions

    public PageResponse<ExceptionRow> exceptions(Pageable p) {
        UUID company = TenantContext.requireCompanyId();
        int size = Math.clamp(p.getPageSize(), 1, MAX_PAGE_SIZE);
        long total = queries.countExceptions(company, today(), null);
        List<ExceptionRow> rows = total == 0 ? List.of()
                : queries.exceptions(company, today(), null, size, (long) p.getPageNumber() * size).stream()
                        .map(this::exception).toList();
        return PageResponse.of(rows, p.getPageNumber(), size, total);
    }

    private ExceptionRow exception(ExceptionData d) {
        return new ExceptionRow(d.type(), d.counterpartyId() == null ? null : d.counterpartyId().toString(),
                d.counterpartyName(), d.documentId().toString(), d.documentNumber(), Amounts.str(d.amount()),
                str(d.date()));
    }

    // ------------------------------------------------------------------------------------------ helpers

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NexlifyTime.ZONE));
    }

    /** {@code ALL}/{@code RECEIVABLE}/{@code PAYABLE} (blank = ALL when allowed, else RECEIVABLE); anything else is 400. */
    private static String side(String raw, boolean allowAll) {
        String s = raw == null || raw.isBlank() ? (allowAll ? ALL : SettlementQueries.RECEIVABLE) : raw.trim();
        if (s.equals(SettlementQueries.RECEIVABLE) || s.equals(SettlementQueries.PAYABLE) || allowAll && s.equals(ALL)) {
            return s;
        }
        throw new BadRequestException("side must be " + (allowAll ? "ALL, " : "") + "RECEIVABLE or PAYABLE");
    }

    private static void checkBucket(String bucket) {
        if (bucket != null && !AgingBuckets.isBucket(bucket)) {
            throw new BadRequestException("bucket must be one of " + AgingBuckets.BUCKETS);
        }
    }

    private static boolean positive(String amount) {
        return new BigDecimal(amount).signum() > 0;
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }

    private static String str(LocalDate d) {
        return d == null ? null : d.toString();
    }
}
