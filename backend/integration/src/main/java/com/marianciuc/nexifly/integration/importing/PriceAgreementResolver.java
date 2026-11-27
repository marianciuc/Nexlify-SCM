package com.marianciuc.nexifly.integration.importing;

import com.marianciuc.nexifly.integration.domain.ActingCompany;
import com.marianciuc.nexifly.integration.domain.DomainGateway;
import com.marianciuc.nexifly.integration.domain.DomainResult;
import com.marianciuc.nexifly.integration.support.Hashing;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.web.client.RestClientResponseException;

/**
 * Contract-price rows (PRICE with {@code kontrahent}, note 24 §5.3): resolves the buyer (NIP → users company,
 * or an ERP contractor code mapped in ExternalRef {@code CONTRACTOR}) and the offer ({@code Indeks} → inventory
 * offer of the acting seller; OFFERS import refs first). Both answers are cached in ExternalRef of the connection.
 */
final class PriceAgreementResolver {

    static final String REF_CONTRACTOR = "CONTRACTOR";
    static final String REF_OFFER_SKU = "OFFER_SKU";

    /** Either the row enriched with {@link DomainGateway#KNOWN_BUYER_ID}/{@code KNOWN_OFFER_ID}, or a failure. */
    record Resolution(Map<String, String> normalized, DomainResult failure) {
    }

    private final ExternalRefRepository refs;
    private final DomainGateway gateway;
    private final Clock clock;

    PriceAgreementResolver(ExternalRefRepository refs, DomainGateway gateway, Clock clock) {
        this.refs = refs;
        this.gateway = gateway;
        this.clock = clock;
    }

    static boolean isAgreement(String kind, Map<String, String> normalized) {
        return ReferenceDataValidator.PRICE.equals(kind) && normalized.get(ReferenceDataValidator.CONTRACTOR) != null;
    }

    Resolution resolve(UUID connectionId, ActingCompany acting, Map<String, String> n) {
        String contractor = n.get(ReferenceDataValidator.CONTRACTOR);
        String sku = n.get("externalSku");
        Optional<String> buyer = cached(connectionId, REF_CONTRACTOR, contractor);
        if (buyer.isEmpty()) {
            if (!contractor.matches("\\d{10}")) {
                return failed(IssueCatalog.CONTRACTOR_UNKNOWN, 422, "Kod kontrahenta „" + contractor
                        + "” nie jest powiązany z firmą; podaj NIP kontrahenta.");
            }
            Lookup found = lookup(() -> gateway.companyByNip(acting, contractor), "companyId",
                    IssueCatalog.CONTRACTOR_UNKNOWN, "Firma o NIP " + contractor + " nie jest zarejestrowana w Nexlify.");
            if (found.failure() != null) {
                return new Resolution(null, found.failure());
            }
            buyer = Optional.of(found.id());
            cache(connectionId, REF_CONTRACTOR, contractor, found.id());
        }
        Optional<String> offer = cached(connectionId, "OFFERS", sku).or(() -> cached(connectionId, REF_OFFER_SKU, sku));
        if (offer.isEmpty()) {
            Lookup found = lookup(() -> gateway.offerByExternal(acting, sku), "id", IssueCatalog.PRICE_OFFER_UNKNOWN,
                    null);
            if (found.failure() != null) {
                return new Resolution(null, found.failure());
            }
            offer = Optional.of(found.id());
            cache(connectionId, REF_OFFER_SKU, sku, found.id());
        }
        Map<String, String> out = new LinkedHashMap<>(n);
        out.put(DomainGateway.KNOWN_BUYER_ID, buyer.get());
        out.put(DomainGateway.KNOWN_OFFER_ID, offer.get());
        return new Resolution(out, null);
    }

    private record Lookup(String id, DomainResult failure) {
    }

    /** 404 / empty → {@code notFoundCode} (REJECTED), other 4xx → REJECTED with the callee's status, else UNAVAILABLE. */
    private Lookup lookup(java.util.function.Supplier<List<Map<String, Object>>> call, String idField,
                          String notFoundCode, String notFoundDetail) {
        List<Map<String, Object>> rows;
        try {
            rows = call.get();
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 404) {
                return new Lookup(null, failure(notFoundCode, 404, notFoundDetail));
            }
            if (status >= 400 && status < 500 && status != 429) {
                // e.g. 422 NIP_INVALID from users: the row's data is wrong, no retry
                return new Lookup(null, failure(notFoundCode, status, "HTTP " + status));
            }
            return new Lookup(null, DomainResult.unavailable(status, "HTTP " + status + " przy wyszukiwaniu"));
        } catch (RuntimeException e) {
            return new Lookup(null, DomainResult.unavailable(0, "Wyszukiwanie niedostępne ("
                    + e.getClass().getSimpleName() + ")"));
        }
        Function<Map<String, Object>, String> id = r -> r.get(idField) == null ? "" : String.valueOf(r.get(idField));
        if (rows == null || rows.isEmpty() || id.apply(rows.getFirst()).isBlank()) {
            return new Lookup(null, failure(notFoundCode, 404, notFoundDetail));
        }
        return new Lookup(id.apply(rows.getFirst()), null);
    }

    private static DomainResult failure(String code, int http, String detail) {
        return new DomainResult(DomainResult.Status.REJECTED, http, false, null, code, detail);
    }

    private static Resolution failed(String code, int http, String detail) {
        return new Resolution(null, failure(code, http, detail));
    }

    private Optional<String> cached(UUID connectionId, String entity, String externalId) {
        return refs.findById(new ExternalRefEn.Key(connectionId, entity, externalId))
                .map(ExternalRefEn::getInternalId)
                .filter(v -> v != null && !v.isBlank());
    }

    private void cache(UUID connectionId, String entity, String externalId, String internalId) {
        ExternalRefEn ref = new ExternalRefEn();
        ref.setConnectionId(connectionId);
        ref.setEntity(entity);
        ref.setExternalId(externalId.length() > 128 ? externalId.substring(0, 128) : externalId);
        ref.setInternalId(internalId.length() > 64 ? internalId.substring(0, 64) : internalId);
        ref.setContentHash(Hashing.sha256Hex(internalId));
        ref.setUpdatedAt(clock.instant());
        refs.save(ref);
    }
}
