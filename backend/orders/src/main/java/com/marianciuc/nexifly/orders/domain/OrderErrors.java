package com.marianciuc.nexifly.orders.domain;

import org.springframework.http.HttpStatus;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;

/** Error codes of the orders domain (rendered by platform-commons ProblemDetailAdvice with {@code code}). */
public final class OrderErrors {

    public static final String ORDER_INVALID_TRANSITION = "ORDER_INVALID_TRANSITION";
    public static final String ORDER_CONCURRENT_UPDATE = "ORDER_CONCURRENT_UPDATE";
    public static final String ORDER_SELF_PURCHASE = "ORDER_SELF_PURCHASE";
    public static final String ORDER_RISK_TOO_MANY_UNPAID = "ORDER_RISK_TOO_MANY_UNPAID";
    public static final String OFFER_QTY_RULE = "OFFER_QTY_RULE";
    public static final String CATALOG_SKU_INACTIVE = "CATALOG_SKU_INACTIVE";
    public static final String CATALOG_OFFER_UNKNOWN = "CATALOG_OFFER_UNKNOWN";
    public static final String DELIVERY_QUOTE_CHANGED = "DELIVERY_QUOTE_CHANGED";
    public static final String GEO_MISSING = "GEO_MISSING";
    public static final String DELIVERY_DATE_UNREACHABLE = "DELIVERY_DATE_UNREACHABLE";
    public static final String COMPANY_NOT_VERIFIED = "COMPANY_NOT_VERIFIED";
    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";
    public static final String CHECKOUT_EMPTY = "CHECKOUT_EMPTY";
    public static final String DISPUTE_EXISTS = "DISPUTE_EXISTS";
    public static final String DISPUTE_WINDOW_CLOSED = "DISPUTE_WINDOW_CLOSED";
    public static final String DISPUTE_NOT_OPEN = "DISPUTE_NOT_OPEN";
    public static final String CREDIT_EXCEEDS_INVOICE = "CREDIT_EXCEEDS_INVOICE";
    public static final String RISK_REVIEW_DECIDED = "RISK_REVIEW_DECIDED";
    public static final String ORDER_IMPORT_INVALID = "ORDER_IMPORT_INVALID";
    public static final String ORDER_IMPORT_BUYER_MISMATCH = "ORDER_IMPORT_BUYER_MISMATCH";
    public static final String ORDER_IMPORT_SELLER_MISMATCH = "ORDER_IMPORT_SELLER_MISMATCH";
    public static final String ORDER_IMPORT_MULTIPLE_SELLERS = "ORDER_IMPORT_MULTIPLE_SELLERS";
    public static final String PRICE_AGREEMENT_INVALID = "PRICE_AGREEMENT_INVALID";
    public static final String PRICE_AGREEMENT_SELLER_MISMATCH = "PRICE_AGREEMENT_SELLER_MISMATCH";
    public static final String PRICE_AGREEMENT_OVERLAP = "PRICE_AGREEMENT_OVERLAP";

    private OrderErrors() {
    }

    public static NotFoundException orderNotFound() {
        return new NotFoundException("Resource not found");
    }

    public static ConflictException conflict(String code, String detail) {
        return new ConflictException(code, detail);
    }

    public static DomainException unprocessable(String code, String detail) {
        return new DomainException(code, HttpStatus.UNPROCESSABLE_ENTITY, detail);
    }

    public static DomainException forbidden(String code, String detail) {
        return new DomainException(code, HttpStatus.FORBIDDEN, detail);
    }
}
