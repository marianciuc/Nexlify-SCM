package com.marianciuc.nexifly.billing.ksef;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.springframework.http.HttpStatus;

/** Error codes of the KSeF settings (one HTTP status per code). Messages never carry key or certificate material. */
public final class KsefErrors {

    /** 409: KSeF cannot be enabled while the deployment runs with {@code billing.ksef.mode=off}. */
    public static final String DISABLED = "KSEF_DISABLED";
    /** 422: the context NIP (or the company's NIP it defaults to) is not a valid Polish NIP. */
    public static final String CONTEXT_NIP_INVALID = "KSEF_CONTEXT_NIP_INVALID";
    /** 422: enabling KSeF needs the explicit acknowledgement that the TEST environment is shared and public. */
    public static final String SHARED_ENV_NOT_ACKNOWLEDGED = "KSEF_SHARED_ENV_NOT_ACKNOWLEDGED";
    /** 409: the connection check needs KSeF enabled for the company. */
    public static final String NOT_ENABLED = "KSEF_NOT_ENABLED";
    /** 500: no master key is configured, so nothing can be encrypted or decrypted. */
    public static final String MASTER_KEY_MISSING = "KSEF_MASTER_KEY_MISSING";
    /** 500: the stored credentials cannot be decrypted (the master key is not the one they were sealed with). */
    public static final String CREDENTIALS_UNREADABLE = "KSEF_CREDENTIALS_UNREADABLE";
    /** 409: only an invoice KSeF rejected (and that is not cancelled) can be sent again. */
    public static final String RETRY_NOT_ALLOWED = "KSEF_RETRY_NOT_ALLOWED";
    /** 404: KSeF has not confirmed this invoice with a UPO (not sent, not accepted yet, or no UPO stored). */
    public static final String UPO_NOT_AVAILABLE = "INVOICE_UPO_NOT_AVAILABLE";

    private KsefErrors() {
    }

    static ConflictException disabled() {
        return new ConflictException(DISABLED, "KSeF is switched off on this deployment (billing.ksef.mode=off)");
    }

    static ValidationException contextNipInvalid(String why) {
        return new ValidationException(CONTEXT_NIP_INVALID, why);
    }

    static ValidationException sharedEnvNotAcknowledged() {
        return new ValidationException(SHARED_ENV_NOT_ACKNOWLEDGED, "The KSeF TEST environment is shared and public:"
                + " confirm with acknowledgeSharedEnvironment = true to enable it");
    }

    static DomainException dependencyUnavailable() {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                "The company's profile is unavailable right now, so its NIP cannot be used; try again shortly");
    }

    static DomainException masterKeyMissing() {
        return new DomainException(MASTER_KEY_MISSING, HttpStatus.INTERNAL_SERVER_ERROR,
                "No KSeF master key is configured (BILLING_KSEF_MASTER_KEY), so the KSeF credentials cannot be used");
    }

    static DomainException credentialsUnreadable() {
        return new DomainException(CREDENTIALS_UNREADABLE, HttpStatus.INTERNAL_SERVER_ERROR,
                "The stored KSeF credentials cannot be decrypted: the configured master key is not the one they were"
                        + " sealed with. Restore the key; the credentials are not regenerated automatically");
    }

    static ConflictException retryNotAllowed(String number, String ksefStatus) {
        return new ConflictException(RETRY_NOT_ALLOWED, "Invoice " + number + " is " + ksefStatus
                + " in KSeF; only a rejected invoice that is not cancelled can be sent again");
    }

    static NotFoundException upoNotAvailable() {
        return new NotFoundException(UPO_NOT_AVAILABLE, "KSeF has not confirmed this invoice with a UPO");
    }

    static ConflictException notEnabled() {
        return new ConflictException(NOT_ENABLED, "KSeF is not enabled for this company; enable it before checking"
                + " the connection");
    }
}
