package com.marianciuc.nexifly.billing.company;

import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Synchronous call to users for a company's billing profile (vault 11 §4.1):
 * {@code GET /api/v1/companies/{id}/billing-profile}. Field names are read leniently because the users lane
 * owns that contract ({@code name|legalName}, {@code nip|taxId}, {@code address} string or object,
 * {@code iban|bankAccount}, {@code kybRisk|riskTier}, {@code verified|status=VERIFIED}, {@code verifiedAt}).
 */
@Slf4j
@Component
public class UsersClient {

    private final RestClient rest;
    private final JsonMapper json;
    private final boolean enabled;

    /**
     * Always the system identity (SYSTEM_INTERNAL client-credentials JWT): the billing profile is read for any
     * company (the counterparty of an invoice, from Kafka consumers, jobs and the public Stripe webhook), and users
     * only grants it to SYSTEM_INTERNAL / platform roles. Timeouts ({@code nexlify.http.*}) come from the
     * platform-commons {@link InternalRestClients}.
     */
    public UsersClient(BillingProperties props, JsonMapper json, InternalRestClients clients) {
        String base = props.users().baseUrl();
        this.enabled = base != null && !base.isBlank();
        this.rest = clients.forServiceAsSystem(enabled ? base : "http://localhost");
        this.json = json;
    }

    /** @return empty when users is disabled, unreachable or does not know the company */
    public Optional<CompanyProfile> fetchBillingProfile(UUID companyId) {
        if (!enabled) {
            return Optional.empty();
        }
        try {
            String body = rest.get()
                    .uri("/api/v1/companies/{id}/billing-profile", companyId)
                    .retrieve()
                    .body(String.class);
            return body == null ? Optional.empty() : parse(companyId, json.readTree(body));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException | IllegalArgumentException e) {
            log.warn("users billing-profile for {} unavailable: {}", companyId, e.getMessage());
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("users billing-profile for {} unreadable: {}", companyId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * users response: {@code {companyId, name, nip, address:{street, postalCode, city, country}, iban, bankName, email,
     * kybRisk, verified, status, verifiedAt, blocked}} (aliases kept for robustness).
     */
    static Optional<CompanyProfile> parse(UUID companyId, JsonNode n) {
        String name = text(n, "name", "legalName", "companyName");
        String nip = text(n, "nip", "taxId", "tax_id");
        if (name == null || nip == null) {
            return Optional.empty();
        }
        CompanyProfile p = new CompanyProfile(companyId, name, nip, address(n.get("address")),
                text(n, "iban", "bankAccount", "bankAccountNumber"));
        JsonNode a = n.get("address");
        if (a != null && a.isObject()) {
            p.setStreet(text(a, "street", "line1", "addressLine"));
            p.setPostalCode(text(a, "postalCode", "zip"));
            p.setCity(text(a, "city"));
            String country = text(a, "country");
            // a two-letter ISO code only; anything else would not fit the column nor FA(3)'s KodKraju
            p.setCountry(country != null && country.length() == 2 ? country.toUpperCase(java.util.Locale.ROOT) : null);
        }
        p.setEmail(text(n, "email", "billingEmail"));
        String risk = text(n, "kybRisk", "riskTier", "kybRiskTier");
        if (risk != null && risk.matches("LOW|MEDIUM|HIGH")) {
            p.setKybRisk(risk);
        }
        String status = text(n, "status", "verificationStatus");
        JsonNode verified = n.get("verified");
        p.setKybVerified((verified != null && verified.asBoolean()) || "VERIFIED".equals(status));
        String verifiedAt = text(n, "verifiedAt");
        if (verifiedAt != null) {
            try {
                p.setVerifiedAt(java.time.Instant.parse(verifiedAt));
            } catch (java.time.format.DateTimeParseException ignored) {
                // keep null
            }
        }
        return Optional.of(p);
    }

    private static String address(JsonNode a) {
        if (a == null || a.isNull()) {
            return "";
        }
        if (!a.isObject()) {
            return a.asString();
        }
        String street = text(a, "street", "line1", "addressLine");
        String postal = text(a, "postalCode", "zip");
        String city = text(a, "city");
        StringBuilder sb = new StringBuilder();
        if (street != null) sb.append(street);
        if (postal != null || city != null) {
            if (!sb.isEmpty()) sb.append(", ");
            if (postal != null) sb.append(postal).append(' ');
            if (city != null) sb.append(city);
        }
        return sb.toString().trim();
    }

    static String text(JsonNode n, String... names) {
        for (String name : names) {
            JsonNode v = n.get(name);
            if (v != null && !v.isNull() && !v.asString().isBlank()) {
                return v.asString().trim();
            }
        }
        return null;
    }
}
