package com.marianciuc.nexifly.orders.directory;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.entity.CompanyDirectoryEn;
import com.marianciuc.nexifly.orders.messaging.Json;
import com.marianciuc.nexifly.orders.pricing.OfferInfo;
import com.marianciuc.nexifly.orders.repository.CompanyDirectoryRepository;
import com.marianciuc.nexifly.orders.web.Views;

import tools.jackson.databind.JsonNode;

/**
 * Company names/status (projection {@code company_directory}) and buyer delivery locations (users
 * {@code GET /api/v1/companies/me/locations}, best effort).
 */
@Service
public class CompanyDirectory {

    private static final Logger log = LoggerFactory.getLogger(CompanyDirectory.class);

    private final CompanyDirectoryRepository repo;
    private final RestClient users;
    private final Clock clock;

    public CompanyDirectory(CompanyDirectoryRepository repo, InternalRestClients clients, OrdersProperties props,
                            Clock clock) {
        this.repo = repo;
        this.users = clients.forService(props.usersUrl());
        this.clock = clock;
    }

    public Optional<CompanyDirectoryEn> find(UUID companyId) {
        return repo.findById(companyId);
    }

    /** Remembers the seller snapshot carried by an offer (name, city, NIP) when the projection lacks it. */
    public void rememberSeller(OfferInfo offer) {
        CompanyDirectoryEn c = repo.findById(offer.sellerId()).orElse(null);
        if (c != null && !c.getName().isBlank()) return;
        if (c == null) {
            c = new CompanyDirectoryEn();
            c.setCompanyId(offer.sellerId());
            c.setStatus("VERIFIED");
            c.setLegalName("");
            c.setAddress("");
            c.setCreatedAt(clock.instant());
        }
        c.setName(offer.sellerName());
        c.setCity(offer.sellerCity());
        c.setNip(offer.sellerNip());
        c.setUpdatedAt(clock.instant());
        repo.save(c);
    }

    /**
     * Id of the buyer's default delivery location (users {@code kind = DEFAULT}, legacy {@code isDefault}/{@code default} flags, else the first one);
     * empty when users is unreachable or the company has none. Used by ERP imports that carry no Nexlify location id.
     */
    public Optional<String> defaultLocationId(UUID buyerCompanyId) {
        try {
            if (!buyerCompanyId.equals(TenantContext.companyId().orElse(null))) return Optional.empty();
            JsonNode list = users.get().uri("/api/v1/companies/me/locations").retrieve().body(JsonNode.class);
            if (list == null) return Optional.empty();
            JsonNode items = list.has("content") ? list.path("content") : list;
            String first = null;
            for (JsonNode n : items) {
                String id = Json.str(n, "id");
                if (id == null) continue;
                if (first == null) first = id;
                // users CompanyAddress marks the default with kind = DEFAULT
                if ("DEFAULT".equalsIgnoreCase(Json.str(n, "kind")) || Json.bool(n, "isDefault", false)
                        || Json.bool(n, "default", false)) return Optional.of(id);
            }
            return Optional.ofNullable(first);
        } catch (RuntimeException e) {
            log.info("users default location lookup failed ({})", e.getMessage());
            return Optional.empty();
        }
    }

    /** Buyer location; when users is unreachable a minimal snapshot with the id is used. */
    public Views.DeliveryLocation location(UUID buyerCompanyId, String locationId) {
        try {
            // "me" = the caller's tenant: only valid inside the buyer request (InternalRestClients propagates it);
            // consumers/schedulers use the location snapshot stored on the order instead.
            if (!buyerCompanyId.equals(TenantContext.companyId().orElse(null))) {
                throw new IllegalStateException("locations lookup outside the buyer request");
            }
            JsonNode list = users.get().uri("/api/v1/companies/me/locations").retrieve().body(JsonNode.class);
            if (list != null) {
                JsonNode items = list.has("content") ? list.path("content") : list;
                for (JsonNode n : items) {
                    if (locationId.equals(Json.str(n, "id"))) {
                        String address = Json.str(n, "address") != null ? Json.str(n, "address")
                                : Json.str(n, "street") != null ? Json.str(n, "street") : "";
                        String city = Json.str(n, "city") == null ? "" : Json.str(n, "city");
                        boolean hasGeo = Json.has(n, "hasGeo") ? n.path("hasGeo").asBoolean()
                                : Json.has(n, "lat") && Json.has(n, "lon");
                        JsonNode geo = n.path("geo");
                        Double lat = geo.path("lat").isNumber() ? geo.path("lat").asDouble()
                                : n.path("lat").isNumber() ? n.path("lat").asDouble() : null;
                        Double lon = geo.path("lng").isNumber() ? geo.path("lng").asDouble()
                                : geo.path("lon").isNumber() ? geo.path("lon").asDouble()
                                : n.path("lon").isNumber() ? n.path("lon").asDouble() : null;
                        return new Views.DeliveryLocation(locationId,
                                Json.str(n, "name") == null ? "" : Json.str(n, "name"), address, city, hasGeo, lat, lon);
                    }
                }
            }
        } catch (RuntimeException e) {
            log.info("users location lookup failed ({}), using id-only snapshot", e.getMessage());
        }
        CompanyDirectoryEn buyer = repo.findById(buyerCompanyId).orElse(null);
        return new Views.DeliveryLocation(locationId, "Adres dostawy",
                buyer == null ? "" : buyer.getAddress(), buyer == null ? "" : buyer.getCity(), true);
    }
}
