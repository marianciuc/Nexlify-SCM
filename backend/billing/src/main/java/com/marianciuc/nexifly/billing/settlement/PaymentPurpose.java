package com.marianciuc.nexifly.billing.settlement;

/** What a payment is for; only COUNTERPARTY payments carry a counterparty. */
public enum PaymentPurpose {
    COUNTERPARTY, BANK_DEPOSIT, BANK_WITHDRAWAL, OTHER
}
