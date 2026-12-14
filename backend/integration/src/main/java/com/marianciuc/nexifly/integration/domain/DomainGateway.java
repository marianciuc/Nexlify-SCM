package com.marianciuc.nexifly.integration.domain;

import java.util.List;
import java.util.Map;

/**
 * Port to the domains' published language (ADR-016): integration applies imports and reads export data only
 * through their public HTTP APIs, never through their topics or databases.
 */
public interface DomainGateway {

    /**
     * Key the import pipeline adds to {@code normalized} (never stored, not part of the row hash) when an
     * ExternalRef already links the row to a domain object, e.g. the users location id of an imported address code.
     */
    String KNOWN_INTERNAL_ID = "@internalId";

    /** Applies one normalized import row of the given kind (OFFERS / RECEIPTS / ORDERS / PRICE / LOCATION). */
    DomainResult apply(String kind, ActingCompany acting, String externalId, Map<String, String> normalized,
                       String idempotencyKey);

    /** {@link #fetch} query prefix of the inventory GTIN lookup used by EDIFACT LIN/PIA matching. */
    String OFFERS_BY_GTIN = "OFFERS_BY_GTIN";
    /** {@link #fetch} query prefixes of the PRICE-agreement lookups (users by NIP, inventory offer by SKU). */
    String COMPANY_BY_NIP = "COMPANY_BY_NIP";
    String OFFER_BY_EXTERNAL = "OFFER_BY_EXTERNAL";
    /** Resolved ids the pipeline adds to a contract-price row (like {@link #KNOWN_INTERNAL_ID}, never hashed). */
    String KNOWN_BUYER_ID = "@buyerCompanyId";
    String KNOWN_OFFER_ID = "@offerId";

    /** users {@code GET /companies/by-nip/{nip}} → one row {companyId, name, nip, status, blocked}. */
    default List<Map<String, Object>> companyByNip(ActingCompany acting, String nip) {
        return fetch(COMPANY_BY_NIP + ":" + nip, acting);
    }

    /** inventory {@code GET /catalog/offers/by-external/{sku}} of the acting seller → one row {id, sellerId, …}. */
    default List<Map<String, Object>> offerByExternal(ActingCompany acting, String sku) {
        return fetch(OFFER_BY_EXTERNAL + ":" + sku, acting);
    }

    /**
     * Offers of the master product with this GTIN ({id, sellerId, sku, status, …}), optionally of one seller;
     * system identity (import worker) with the acting company.
     */
    default List<Map<String, Object>> offersByGtin(ActingCompany acting, String gtin, String sellerId) {
        return fetch(OFFERS_BY_GTIN + ":" + gtin + (sellerId == null ? "" : ":" + sellerId), acting);
    }

    /** Rows for a CSV/XLSX export (INVOICES / ORDERS / STOCK) of the acting company. */
    List<Map<String, Object>> fetch(String exportKind, ActingCompany acting);
}
