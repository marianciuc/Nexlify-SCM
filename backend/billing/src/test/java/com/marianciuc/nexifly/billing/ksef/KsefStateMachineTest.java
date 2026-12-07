package com.marianciuc.nexifly.billing.ksef;

import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.ACCEPTED;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.ACCEPTED_WITH_UPO;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.DUPLICATE_UNRESOLVED;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.GIVE_UP;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.MANUAL_RETRY;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.PROCESSING;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.REJECTED;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.RESEND;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.SENT;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.TRANSIENT;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.UPO_ABANDONED;
import static com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome.UPO_STORED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.InvoiceStatus;
import com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome;
import com.marianciuc.nexifly.billing.ksef.KsefStateMachine.SubmissionState;
import org.junit.jupiter.api.Test;

/** The transition table of {@link KsefStateMachine} and the invoice's {@code ksef_status} per state. */
class KsefStateMachineTest {

    static SubmissionState apply(SubmissionState s, Outcome o) {
        return KsefStateMachine.apply(s, o);
    }

    @Test
    void queuedIsSentRejectedOrRetried() {
        assertThat(apply(SubmissionState.QUEUED, SENT)).isEqualTo(SubmissionState.SENT);
        assertThat(apply(SubmissionState.QUEUED, TRANSIENT)).isEqualTo(SubmissionState.QUEUED);
        assertThat(apply(SubmissionState.QUEUED, REJECTED)).isEqualTo(SubmissionState.FAILED);
        assertThat(apply(SubmissionState.QUEUED, GIVE_UP)).isEqualTo(SubmissionState.FAILED);
    }

    @Test
    void sentPollsUntilAFinalStatus() {
        assertThat(apply(SubmissionState.SENT, PROCESSING)).isEqualTo(SubmissionState.SENT);
        assertThat(apply(SubmissionState.SENT, TRANSIENT)).isEqualTo(SubmissionState.SENT);
        assertThat(apply(SubmissionState.SENT, DUPLICATE_UNRESOLVED)).isEqualTo(SubmissionState.SENT);
        assertThat(apply(SubmissionState.SENT, ACCEPTED)).isEqualTo(SubmissionState.UPO_PENDING);
        assertThat(apply(SubmissionState.SENT, ACCEPTED_WITH_UPO)).isEqualTo(SubmissionState.DONE);
        assertThat(apply(SubmissionState.SENT, RESEND)).isEqualTo(SubmissionState.QUEUED);
        assertThat(apply(SubmissionState.SENT, REJECTED)).isEqualTo(SubmissionState.FAILED);
        assertThat(apply(SubmissionState.SENT, GIVE_UP)).isEqualTo(SubmissionState.FAILED);
    }

    @Test
    void upoPendingEndsDoneWithOrWithoutTheUpo() {
        assertThat(apply(SubmissionState.UPO_PENDING, UPO_STORED)).isEqualTo(SubmissionState.DONE);
        assertThat(apply(SubmissionState.UPO_PENDING, UPO_ABANDONED)).isEqualTo(SubmissionState.DONE);
        assertThat(apply(SubmissionState.UPO_PENDING, TRANSIENT)).isEqualTo(SubmissionState.UPO_PENDING);
    }

    @Test
    void onlyFailedCanBeRetriedByHand() {
        assertThat(apply(SubmissionState.FAILED, MANUAL_RETRY)).isEqualTo(SubmissionState.QUEUED);
        for (SubmissionState s : EnumSet.complementOf(EnumSet.of(SubmissionState.FAILED))) {
            assertThatThrownBy(() -> apply(s, MANUAL_RETRY)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void everyOtherPairIsRefused() {
        Set<String> allowed = Set.of("QUEUED/SENT", "QUEUED/TRANSIENT", "QUEUED/REJECTED", "QUEUED/GIVE_UP",
                "SENT/PROCESSING", "SENT/TRANSIENT", "SENT/DUPLICATE_UNRESOLVED", "SENT/ACCEPTED",
                "SENT/ACCEPTED_WITH_UPO", "SENT/RESEND", "SENT/REJECTED", "SENT/GIVE_UP", "UPO_PENDING/UPO_STORED",
                "UPO_PENDING/UPO_ABANDONED", "UPO_PENDING/TRANSIENT", "FAILED/MANUAL_RETRY");
        for (SubmissionState s : SubmissionState.values()) {
            for (Outcome o : Outcome.values()) {
                if (allowed.contains(s + "/" + o)) {
                    assertThat(apply(s, o)).isNotNull();
                } else {
                    assertThatThrownBy(() -> apply(s, o)).as(s + "/" + o).isInstanceOf(IllegalStateException.class);
                }
            }
        }
    }

    @Test
    void invoiceKsefStatusFollowsTheState() {
        assertThat(SubmissionState.QUEUED.ksefStatus()).isEqualTo(KsefStatus.PENDING);
        assertThat(SubmissionState.SENT.ksefStatus()).isEqualTo(KsefStatus.SENT);
        assertThat(SubmissionState.UPO_PENDING.ksefStatus()).isEqualTo(KsefStatus.ACCEPTED);
        assertThat(SubmissionState.DONE.ksefStatus()).isEqualTo(KsefStatus.ACCEPTED);
        assertThat(SubmissionState.FAILED.ksefStatus()).isEqualTo(KsefStatus.REJECTED);
    }

    @Test
    void duplicate440IsAcceptance() {
        InvoiceStatus withOriginal = new InvoiceStatus(440, "Duplikat faktury", null,
                "7262182980-20261207-2F9D2B000000-57",
                List.of(InvoiceStatus.ORIGINAL_SESSION_PREFIX + "20261207-SO-13D0E9A000-A5FAE3B1F0-28"));
        assertThat(KsefStateMachine.outcomeOf(withOriginal)).isEqualTo(ACCEPTED);
        assertThat(apply(SubmissionState.SENT, KsefStateMachine.outcomeOf(withOriginal)))
                .isEqualTo(SubmissionState.UPO_PENDING);
        // KSeF did not say which invoice it duplicates: not accepted yet, not rejected either
        InvoiceStatus without = new InvoiceStatus(440, "Duplikat faktury", null, null, List.of());
        assertThat(KsefStateMachine.outcomeOf(without)).isEqualTo(DUPLICATE_UNRESOLVED);
    }

    @Test
    void statusCodesMapToOutcomes() {
        assertThat(KsefStateMachine.outcomeOf(new InvoiceStatus(100, null, null, null, null))).isEqualTo(PROCESSING);
        assertThat(KsefStateMachine.outcomeOf(new InvoiceStatus(150, null, null, null, null))).isEqualTo(PROCESSING);
        assertThat(KsefStateMachine.outcomeOf(new InvoiceStatus(200, "Sukces", "n", null, null))).isEqualTo(ACCEPTED);
        assertThat(KsefStateMachine.outcomeOf(new InvoiceStatus(500, null, null, null, null))).isEqualTo(RESEND);
        assertThat(KsefStateMachine.outcomeOf(new InvoiceStatus(550, null, null, null, null))).isEqualTo(RESEND);
        assertThat(KsefStateMachine.outcomeOf(new InvoiceStatus(450, "Błąd", null, null, null))).isEqualTo(REJECTED);
        assertThat(KsefStateMachine.outcomeOf(new InvoiceStatus(430, null, null, null, null))).isEqualTo(REJECTED);
    }
}
