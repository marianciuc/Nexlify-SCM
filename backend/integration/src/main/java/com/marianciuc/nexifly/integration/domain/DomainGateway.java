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

    /** Rows for a CSV/XLSX export (INVOICES / ORDERS / STOCK) of the acting company. */
    List<Map<String, Object>> fetch(String exportKind, ActingCompany acting);
}
