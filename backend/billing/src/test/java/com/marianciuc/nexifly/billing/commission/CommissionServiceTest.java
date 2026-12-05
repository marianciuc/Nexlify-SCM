package com.marianciuc.nexifly.billing.commission;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.company.CompanyData;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceCalculator;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocuments;
import com.marianciuc.nexifly.billing.invoice.InvoiceFactory;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.messaging.BillingEventPublisher;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Sort;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.NOW;
import static com.marianciuc.nexifly.billing.BillingFixtures.PLATFORM;
import static com.marianciuc.nexifly.billing.BillingFixtures.invoice;
import static com.marianciuc.nexifly.billing.BillingFixtures.money;
import static com.marianciuc.nexifly.billing.BillingFixtures.props;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** ADR-028 rates and schedule, accruals from OrderCompleted / corrections, and the monthly COMMISSION invoice. */
class CommissionServiceTest {

    private final CommissionCategoryRepository categories = mock(CommissionCategoryRepository.class);
    private final CommissionRateChangeRepository changes = mock(CommissionRateChangeRepository.class);
    private final CommissionAccrualRepository accruals = mock(CommissionAccrualRepository.class);
    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final InvoiceFactory factory = mock(InvoiceFactory.class);
    private final InvoiceDocuments documents = mock(InvoiceDocuments.class);
    private final CompanyDirectory companies = mock(CompanyDirectory.class);
    private final BillingEventPublisher events = mock(BillingEventPublisher.class);
    private final CommissionService service = new CommissionService(categories, changes, accruals, invoices, factory,
            documents, companies, events, props(), CLOCK);

    // ------------------------------------------------------------------------------------------- rates

    @Test
    void rateForPicksTheChangeInForceOnTheDateElseTheBaseRate() {
        when(changes.findByCategoryIdOrderByValidFromDescCreatedAtDesc("steel")).thenReturn(List.of(
                change("steel", "4.00", "2.50", "2026-04-01"), change("steel", "3.00", "4.00", "2026-01-01")));

        assertThat(service.rateFor("steel", LocalDate.of(2026, 3, 18))).isEqualByComparingTo("4.00");
        assertThat(service.rateFor("steel", LocalDate.of(2026, 4, 1))).isEqualByComparingTo("2.50");
        assertThat(service.rateFor("steel", LocalDate.of(2025, 12, 31))).isEqualByComparingTo("3.00");
        assertThat(service.rateFor(null, LocalDate.of(2026, 3, 18))).isEqualByComparingTo("3.00");
    }

    @Test
    void ratesShowAScheduledChangeWithThePreviousRateAndDefaultTheRest() {
        when(categories.findAll(Sort.by("name"))).thenReturn(List.of(category("steel", "Stal", 4), category("wood", "Drewno", 2)));
        when(changes.findByCategoryIdOrderByValidFromDescCreatedAtDesc("steel")).thenReturn(List.of(
                change("steel", "4.00", "2.50", "2026-04-01"), change("steel", "3.00", "4.00", "2026-01-01")));
        when(changes.findByCategoryIdOrderByValidFromDescCreatedAtDesc("wood")).thenReturn(List.of());

        List<CommissionService.RateView> rates = service.rates();

        assertThat(rates.get(0)).isEqualTo(new CommissionService.RateView("steel", "Stal", new BigDecimal("2.50"),
                "2026-04-01", "SCHEDULED", new BigDecimal("4.00"), 4));
        assertThat(rates.get(1)).isEqualTo(new CommissionService.RateView("wood", "Drewno", new BigDecimal("3.00"),
                "2026-01-01", "ACTIVE", null, 2));
    }

    @Test
    void activeRateShowsItsOwnValidFrom() {
        when(categories.findAll(Sort.by("name"))).thenReturn(List.of(category("steel", "Stal", 4)));
        when(changes.findByCategoryIdOrderByValidFromDescCreatedAtDesc("steel"))
                .thenReturn(List.of(change("steel", "3.00", "4.00", "2026-02-10")));

        assertThat(service.rates()).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo("ACTIVE");
            assertThat(r.validFrom()).isEqualTo("2026-02-10");
            assertThat(r.rate()).isEqualByComparingTo("4.00");
        });
    }

    @Test
    void historySkipsBaseEntriesAndFlagsFutureChangesAsScheduled() {
        CommissionRateChange base = change("steel", null, "3.00", "2025-01-01");
        CommissionRateChange future = change("steel", "4.00", "2.50", "2026-04-01");
        CommissionRateChange past = change("gone", "3.00", "4.00", "2026-01-01");
        when(changes.findAllByOrderByValidFromDescCreatedAtDesc()).thenReturn(List.of(future, past, base));
        when(categories.findAll()).thenReturn(List.of(category("steel", "Stal", 4)));

        List<CommissionService.RateChangeView> history = service.history();

        assertThat(history).containsExactly(
                new CommissionService.RateChangeView(future.getId().toString(), "Stal", new BigDecimal("4.00"),
                        new BigDecimal("2.50"), "2026-04-01", "ops", true),
                new CommissionService.RateChangeView(past.getId().toString(), "gone", new BigDecimal("3.00"),
                        new BigDecimal("4.00"), "2026-01-01", "ops", false));
    }

    @Test
    void setRateReplacesThePendingScheduleAndPublishesTheChange() {
        CommissionCategory steel = category("steel", "Stal", 4);
        when(categories.findById("steel")).thenReturn(Optional.of(steel));
        CommissionRateChange pending = change("steel", "4.00", "2.50", "2026-04-01");
        CommissionRateChange current = change("steel", "3.00", "4.00", "2026-01-01");
        ArgumentCaptor<CommissionRateChange> saved = ArgumentCaptor.forClass(CommissionRateChange.class);
        when(changes.saveAndFlush(saved.capture())).thenAnswer(inv -> inv.getArgument(0));
        when(changes.findByCategoryIdOrderByValidFromDescCreatedAtDesc("steel"))
                .thenReturn(List.of(pending, current))                       // history to clean up
                .thenReturn(List.of(current))                                // rateFor(validFrom − 1)
                .thenAnswer(inv -> List.of(saved.getValue(), current));      // view after save

        CommissionService.RateView view = service.setRate("steel", new BigDecimal("4.5"), LocalDate.of(2026, 5, 1), "ops@nexlify");

        verify(changes).delete(pending);
        verify(changes, never()).delete(current);
        CommissionRateChange c = saved.getValue();
        assertThat(c.getFromRate()).isEqualByComparingTo("4.00");
        assertThat(c.getToRate()).isEqualTo(new BigDecimal("4.50"));
        assertThat(c.getValidFrom()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(c.getChangedBy()).isEqualTo("ops@nexlify");
        assertThat(c.getCreatedAt()).isEqualTo(NOW);
        verify(events).commissionRateChanged("steel", new BigDecimal("4.00"), new BigDecimal("4.50"), LocalDate.of(2026, 5, 1), c.getId());
        assertThat(view).isEqualTo(new CommissionService.RateView("steel", "Stal", new BigDecimal("4.50"), "2026-05-01",
                "SCHEDULED", new BigDecimal("4.00"), 4));
    }

    @Test
    void setRateValidatesCategoryRangeAndDate() {
        when(categories.findById("nope")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.setRate("nope", new BigDecimal("3"), LocalDate.of(2026, 4, 1), "ops"))
                .isInstanceOf(NotFoundException.class);

        when(categories.findById("steel")).thenReturn(Optional.of(category("steel", "Stal", 1)));
        for (BigDecimal bad : new BigDecimal[] {new BigDecimal("1.99"), new BigDecimal("5.01"), null}) {
            assertThatThrownBy(() -> service.setRate("steel", bad, LocalDate.of(2026, 4, 1), "ops"))
                    .isInstanceOfSatisfying(ValidationException.class,
                            e -> assertThat(e.getCode()).isEqualTo(BillingErrors.COMMISSION_RATE_OUT_OF_RANGE));
        }
        assertThatThrownBy(() -> service.setRate("steel", new BigDecimal("2.00"), LocalDate.of(2026, 3, 17), "ops"))
                .isInstanceOfSatisfying(ValidationException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.COMMISSION_RATE_DATE_IN_PAST));
        assertThatThrownBy(() -> service.setRate("steel", new BigDecimal("5.00"), null, "ops"))
                .isInstanceOfSatisfying(ValidationException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.COMMISSION_RATE_DATE_IN_PAST));
        verify(changes, never()).saveAndFlush(any());
        verifyNoInteractions(events);
    }

    // ---------------------------------------------------------------------------------------- accruals

    @Test
    void accrualUsesTheEventSnapshotAndTheWarsawMonthOfCompletion() {
        UUID order = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        when(accruals.findByOrderIdAndKindAndSourceRef(order, CommissionAccrual.ACCRUAL, order.toString())).thenReturn(Optional.empty());
        when(invoices.findByOrderIdAndKind(order, InvoiceKind.GOODS)).thenReturn(Optional.empty());
        when(companies.nameOf(seller)).thenReturn("Stalex");

        // 23:30 UTC on 28.02 is already 1 March in Warsaw
        service.accrueForCompletedOrder(order, "ZAM-9", seller, new BigDecimal("2000"), new BigDecimal("80"),
                Instant.parse("2026-02-28T23:30:00Z"));

        CommissionAccrual a = savedAccrual();
        assertThat(a.getKind()).isEqualTo(CommissionAccrual.ACCRUAL);
        assertThat(a.getSourceRef()).isEqualTo(order.toString());
        assertThat(a.getOrderNumber()).isEqualTo("ZAM-9");
        assertThat(a.getSellerName()).isEqualTo("Stalex");
        assertThat(a.getOrderNet()).isEqualTo(money("2000"));
        assertThat(a.getCommission()).isEqualTo(money("80"));
        assertThat(a.getRate()).isEqualByComparingTo("4.00");
        assertThat(a.getPeriod()).isEqualTo("2026-03");
        verify(events).commissionAccrued(order, seller, money("2000"), money("80"), "2026-03");
    }

    @Test
    void accrualFallsBackToTheGoodsInvoiceSnapshot() {
        UUID order = UUID.randomUUID();
        Invoice goods = invoice(InvoiceKind.GOODS, InvoiceStatus.PAID, "1500", "1845", "1845", NOW);
        goods.setIssuerCompanyId(UUID.randomUUID());
        goods.setIssuerName("Drewmax");
        goods.setOrderNumber("ZAM-10");
        goods.setCommissionNet(money("45"));
        when(accruals.findByOrderIdAndKindAndSourceRef(any(), any(), any())).thenReturn(Optional.empty());
        when(invoices.findByOrderIdAndKind(order, InvoiceKind.GOODS)).thenReturn(Optional.of(goods));

        service.accrueForCompletedOrder(order, null, null, null, null, null);

        CommissionAccrual a = savedAccrual();
        assertThat(a.getSellerCompanyId()).isEqualTo(goods.getIssuerCompanyId());
        assertThat(a.getSellerName()).isEqualTo("Drewmax");
        assertThat(a.getOrderNumber()).isEqualTo("ZAM-10");
        assertThat(a.getCommission()).isEqualTo(money("45"));
        assertThat(a.getRate()).isEqualByComparingTo("3.00");
        assertThat(a.getAccruedAt()).isEqualTo(NOW);
        assertThat(a.getPeriod()).isEqualTo("2026-03");
        verify(companies, never()).nameOf(any());
    }

    @Test
    void accrualWithoutAnySnapshotUsesTheBaseRateAndTheMinimumPerOrder() {
        UUID order = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        when(accruals.findByOrderIdAndKindAndSourceRef(any(), any(), any())).thenReturn(Optional.empty());
        when(invoices.findByOrderIdAndKind(order, InvoiceKind.GOODS)).thenReturn(Optional.empty());
        when(companies.nameOf(seller)).thenReturn("");

        service.accrueForCompletedOrder(order, null, seller, new BigDecimal("20"), null, NOW);

        CommissionAccrual a = savedAccrual();
        assertThat(a.getCommission()).isEqualTo(money("1.00")); // 3 % of 20 = 0.60 < 1.00
        assertThat(a.getRate()).isEqualByComparingTo("5.00");
        assertThat(a.getOrderNumber()).isEqualTo(order.toString());
    }

    @Test
    void accrualIsIdempotentAndSkippedWithoutAnyNet() {
        UUID order = UUID.randomUUID();
        when(accruals.findByOrderIdAndKindAndSourceRef(order, CommissionAccrual.ACCRUAL, order.toString()))
                .thenReturn(Optional.of(new CommissionAccrual()));
        service.accrueForCompletedOrder(order, "ZAM-1", UUID.randomUUID(), BigDecimal.TEN, BigDecimal.ONE, NOW);

        UUID other = UUID.randomUUID();
        when(accruals.findByOrderIdAndKindAndSourceRef(other, CommissionAccrual.ACCRUAL, other.toString())).thenReturn(Optional.empty());
        when(invoices.findByOrderIdAndKind(other, InvoiceKind.GOODS)).thenReturn(Optional.empty());
        service.accrueForCompletedOrder(other, "ZAM-2", UUID.randomUUID(), null, null, NOW);

        verify(accruals, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    void correctionAccruesANegativeCommissionAtTheOriginalRate() {
        Invoice original = invoice(InvoiceKind.GOODS, InvoiceStatus.CORRECTED, "1000", "1230", "1230", NOW.minusSeconds(864000));
        original.setOrderId(UUID.randomUUID());
        original.setOrderNumber("ZAM-5");
        original.setIssuerCompanyId(UUID.randomUUID());
        original.setIssuerName("Stalex");
        original.setCommissionRate(new BigDecimal("3.00"));
        Invoice correction = invoice(InvoiceKind.CORRECTION, InvoiceStatus.ISSUED, "-100", "-123", "0", Instant.parse("2026-03-31T22:30:00Z"));
        when(accruals.findByOrderIdAndKindAndSourceRef(original.getOrderId(), CommissionAccrual.CORRECTION,
                correction.getId().toString())).thenReturn(Optional.empty());

        service.accrueCorrection(original, correction);

        CommissionAccrual a = savedAccrual();
        assertThat(a.getKind()).isEqualTo(CommissionAccrual.CORRECTION);
        assertThat(a.getCommission()).isEqualTo(money("-3.00"));
        assertThat(a.getOrderNet()).isEqualTo(money("-100"));
        assertThat(a.getSellerName()).isEqualTo("Stalex");
        assertThat(a.getPeriod()).isEqualTo("2026-04"); // Warsaw month of the credit note
    }

    @Test
    void correctionIsSkippedForNonGoodsWithoutRateOrWhenAlreadyRecorded() {
        Invoice transport = invoice(InvoiceKind.TRANSPORT, InvoiceStatus.ISSUED, "100", "123", "0", NOW);
        transport.setCommissionRate(new BigDecimal("3"));
        Invoice noRate = invoice(InvoiceKind.GOODS, InvoiceStatus.ISSUED, "100", "123", "0", NOW);
        Invoice goods = invoice(InvoiceKind.GOODS, InvoiceStatus.ISSUED, "100", "123", "0", NOW);
        goods.setCommissionRate(new BigDecimal("3"));
        Invoice correction = invoice(InvoiceKind.CORRECTION, InvoiceStatus.ISSUED, "-10", "-12.3", "0", NOW);
        when(accruals.findByOrderIdAndKindAndSourceRef(any(), eq(CommissionAccrual.CORRECTION), eq(correction.getId().toString())))
                .thenReturn(Optional.of(new CommissionAccrual()));

        service.accrueCorrection(transport, correction);
        service.accrueCorrection(noRate, correction);
        service.accrueCorrection(goods, correction);

        verify(accruals, never()).save(any());
    }

    // ------------------------------------------------------------------------------- monthly invoice

    @Test
    void invoicePeriodIssuesOneInvoicePerSellerAndCarriesOverNonPositiveSums() {
        UUID sellerA = UUID.randomUUID();
        UUID sellerB = UUID.randomUUID();
        UUID sellerC = UUID.randomUUID();
        CommissionAccrual a1 = accrual(sellerA, "ZAM-1", "3.00", "45.00", CommissionAccrual.ACCRUAL);
        CommissionAccrual a2 = accrual(sellerA, "ZAM-2", "2.50", "-5.00", CommissionAccrual.CORRECTION);
        CommissionAccrual b1 = accrual(sellerB, "ZAM-3", "3.00", "30.00", CommissionAccrual.ACCRUAL);
        CommissionAccrual c1 = accrual(sellerC, "ZAM-4", "3.00", "-7.00", CommissionAccrual.CORRECTION);
        when(accruals.findUninvoicedUpTo("2026-02")).thenReturn(List.of(a1, a2, b1, c1));
        Invoice existingB = invoice(InvoiceKind.COMMISSION, InvoiceStatus.ISSUED, "30", "36.9", "0", NOW);
        when(invoices.findByKindAndIssuerCompanyIdAndBuyerCompanyIdAndPeriod(InvoiceKind.COMMISSION, PLATFORM, sellerA, "2026-02"))
                .thenReturn(Optional.empty());
        when(invoices.findByKindAndIssuerCompanyIdAndBuyerCompanyIdAndPeriod(InvoiceKind.COMMISSION, PLATFORM, sellerB, "2026-02"))
                .thenReturn(Optional.of(existingB));
        when(invoices.findByKindAndIssuerCompanyIdAndBuyerCompanyIdAndPeriod(InvoiceKind.COMMISSION, PLATFORM, sellerC, "2026-02"))
                .thenReturn(Optional.empty());
        when(companies.resolve(any())).thenAnswer(inv -> {
            CompanyData d = inv.getArgument(0);
            return new CompanyProfile(d.companyId(), PLATFORM.equals(d.companyId()) ? "Nexlify" : "Stalex", "5840000000", "", "");
        });
        Invoice issued = invoice(InvoiceKind.COMMISSION, InvoiceStatus.ISSUED, "40", "49.2", "0", NOW);
        ArgumentCaptor<InvoiceFactory.Spec> spec = ArgumentCaptor.forClass(InvoiceFactory.Spec.class);
        when(factory.create(spec.capture())).thenReturn(issued);

        int count = service.invoicePeriod(YearMonth.of(2026, 2));

        assertThat(count).isEqualTo(1);
        InvoiceFactory.Spec s = spec.getValue();
        assertThat(s.kind()).isEqualTo(InvoiceKind.COMMISSION);
        assertThat(s.issuer().getName()).isEqualTo("Nexlify");
        assertThat(s.buyer().getCompanyId()).isEqualTo(sellerA);
        assertThat(s.saleDate()).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(s.dueAt()).isEqualTo(NOW.plusSeconds(14 * 86400));
        assertThat(s.lines()).extracting(InvoiceCalculator.LineInput::name).containsExactly(
                "Prowizja platformy — ZAM-1 (3 %)", "Korekta prowizji — ZAM-2 (2.5 %)");
        assertThat(s.lines()).extracting(InvoiceCalculator.LineInput::unitPriceNet).containsExactly(money("45"), money("-5"));
        assertThat(s.lines()).extracting(InvoiceCalculator.LineInput::vatRate).containsOnly(new BigDecimal("23"));
        assertThat(issued.getPeriod()).isEqualTo("2026-02");
        verify(invoices).save(issued);
        verify(documents).store(issued);
        verify(events).invoiceIssued(issued);
        assertThat(a1.getInvoiceId()).isEqualTo(issued.getId());
        assertThat(a2.getInvoiceId()).isEqualTo(issued.getId());
        assertThat(b1.getInvoiceId()).isEqualTo(existingB.getId()); // re-run links to the existing invoice
        assertThat(c1.getInvoiceId()).isNull();                       // corrections only → carried over
    }

    // ----------------------------------------------------------------------------------------- helpers

    private CommissionAccrual savedAccrual() {
        ArgumentCaptor<CommissionAccrual> captor = ArgumentCaptor.forClass(CommissionAccrual.class);
        verify(accruals).save(captor.capture());
        return captor.getValue();
    }

    private static CommissionCategory category(String id, String name, int sellers) {
        CommissionCategory c = new CommissionCategory();
        c.setCategoryId(id);
        c.setName(name);
        c.setSellerCount(sellers);
        return c;
    }

    private static CommissionRateChange change(String category, String from, String to, String validFrom) {
        CommissionRateChange c = new CommissionRateChange();
        c.setId(UUID.randomUUID());
        c.setCategoryId(category);
        c.setFromRate(from == null ? null : new BigDecimal(from));
        c.setToRate(new BigDecimal(to));
        c.setValidFrom(LocalDate.parse(validFrom));
        c.setChangedBy("ops");
        c.setCreatedAt(NOW);
        return c;
    }

    private static CommissionAccrual accrual(UUID seller, String order, String rate, String commission, String kind) {
        CommissionAccrual a = new CommissionAccrual();
        a.setId(UUID.randomUUID());
        a.setSellerCompanyId(seller);
        a.setOrderNumber(order);
        a.setRate(new BigDecimal(rate));
        a.setCommission(money(commission));
        a.setKind(kind);
        a.setPeriod("2026-02");
        return a;
    }
}
