package com.marianciuc.nexifly.billing.ksef;

import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.InvoiceStatus;

/**
 * The states of a {@link KsefSubmission} and what moves them (pure). The invoice's {@code ksef_status} follows the
 * state: {@code QUEUED} = {@code PENDING}, {@code SENT} = {@code SENT}, {@code UPO_PENDING}/{@code DONE} =
 * {@code ACCEPTED}, {@code FAILED} = {@code REJECTED}.
 *
 * <pre>
 * QUEUED      --SENT (invoice reference)----------------> SENT
 * QUEUED      --REJECTED (document refused) / GIVE_UP---> FAILED
 * QUEUED      --TRANSIENT (backoff)---------------------> QUEUED
 * SENT        --PROCESSING (100/150), DUPLICATE_UNRESOLVED (440 without the original), TRANSIENT--> SENT
 * SENT        --ACCEPTED (200, 440 with the original)---> UPO_PENDING
 * SENT        --ACCEPTED_WITH_UPO-----------------------> DONE
 * SENT        --RESEND (500/550: send again)------------> QUEUED
 * SENT        --REJECTED (any other status) / GIVE_UP---> FAILED
 * UPO_PENDING --UPO_STORED / UPO_ABANDONED--------------> DONE
 * UPO_PENDING --TRANSIENT (no UPO yet)------------------> UPO_PENDING
 * FAILED      --MANUAL_RETRY----------------------------> QUEUED
 * DONE        (final)
 * </pre>
 * Any other pair is a programming error ({@link IllegalStateException}).
 */
public final class KsefStateMachine {

    /** Where a submission is. */
    public enum SubmissionState {
        QUEUED(KsefStatus.PENDING),
        SENT(KsefStatus.SENT),
        UPO_PENDING(KsefStatus.ACCEPTED),
        DONE(KsefStatus.ACCEPTED),
        FAILED(KsefStatus.REJECTED);

        private final KsefStatus ksefStatus;

        SubmissionState(KsefStatus ksefStatus) {
            this.ksefStatus = ksefStatus;
        }

        /** The invoice's {@code ksef_status} in this state. */
        public KsefStatus ksefStatus() {
            return ksefStatus;
        }
    }

    /** What happened to a submission in one step of the job (or a user's retry). */
    public enum Outcome {
        /** KSeF took the document and gave it an invoice reference. */
        SENT,
        /** Status 100/150: still processing. */
        PROCESSING,
        /** Status 440 without the original's number or session: keep asking, bounded by the retry policy. */
        DUPLICATE_UNRESOLVED,
        /** Status 200, or 440 naming the original: accepted, the UPO is still to fetch. */
        ACCEPTED,
        /** Accepted with the UPO already stored. */
        ACCEPTED_WITH_UPO,
        /** Status 500/550 ("try again"): the document goes back to the queue. */
        RESEND,
        /** KSeF refused the document (a send with scope INVOICE, or a final status other than 200/440). */
        REJECTED,
        /** Network, timeout, 429, 5xx, a CONTEXT refusal, no UPO yet: the same state, later. */
        TRANSIENT,
        /** The retry policy gave up (24 h without an invoice reference, or an unresolved duplicate). */
        GIVE_UP,
        /** The UPO is stored. */
        UPO_STORED,
        /** No UPO within its cap: the invoice stays accepted without one. */
        UPO_ABANDONED,
        /** The user asks to send a rejected invoice again. */
        MANUAL_RETRY
    }

    private KsefStateMachine() {
    }

    public static SubmissionState apply(SubmissionState s, Outcome o) {
        SubmissionState next = switch (s) {
            case QUEUED -> switch (o) {
                case SENT -> SubmissionState.SENT;
                case REJECTED, GIVE_UP -> SubmissionState.FAILED;
                case TRANSIENT -> SubmissionState.QUEUED;
                default -> null;
            };
            case SENT -> switch (o) {
                case PROCESSING, DUPLICATE_UNRESOLVED, TRANSIENT -> SubmissionState.SENT;
                case ACCEPTED -> SubmissionState.UPO_PENDING;
                case ACCEPTED_WITH_UPO -> SubmissionState.DONE;
                case RESEND -> SubmissionState.QUEUED;
                case REJECTED, GIVE_UP -> SubmissionState.FAILED;
                default -> null;
            };
            case UPO_PENDING -> switch (o) {
                case UPO_STORED, UPO_ABANDONED -> SubmissionState.DONE;
                case TRANSIENT -> SubmissionState.UPO_PENDING;
                default -> null;
            };
            case FAILED -> o == Outcome.MANUAL_RETRY ? SubmissionState.QUEUED : null;
            case DONE -> null;
        };
        if (next == null) {
            throw new IllegalStateException("KSeF submission cannot go from " + s + " on " + o);
        }
        return next;
    }

    /**
     * The outcome of a status KSeF reported for a sent document: 100/150 processing; 200 accepted; 440 accepted when
     * KSeF names the original (number and session), else unresolved; 500/550 send again; anything else refused.
     */
    public static Outcome outcomeOf(InvoiceStatus status) {
        if (status.processing()) {
            return Outcome.PROCESSING;
        }
        if (status.accepted()) {
            return Outcome.ACCEPTED;
        }
        if (status.duplicate()) {
            return status.hasOriginal() ? Outcome.ACCEPTED : Outcome.DUPLICATE_UNRESOLVED;
        }
        if (status.retryable()) {
            return Outcome.RESEND;
        }
        return Outcome.REJECTED;
    }
}
