package com.marianciuc.nexifly.inventory.location;

import java.math.BigDecimal;
import java.time.Clock;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.plan.PlanFeature;
import com.marianciuc.nexifly.inventory.location.LocationDtos.LocationInput;
import com.marianciuc.nexifly.inventory.location.LocationDtos.LocationView;
import com.marianciuc.nexifly.inventory.location.LocationDtos.Placement;
import com.marianciuc.nexifly.inventory.location.LocationDtos.ZoneInput;
import com.marianciuc.nexifly.inventory.location.LocationDtos.ZoneView;
import com.marianciuc.nexifly.inventory.plan.EntitlementsProjection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Zones and locations of a warehouse. Reading and placement of received stock work on every plan; managing the
 * structure (create, rename, deactivate, move a batch) needs {@link PlanFeature#BIN_LOCATIONS}. Tables are shared
 * with the V14 find-or-create SQL functions, which also serve the seeds and any legacy writer.
 */
@Service
public class LocationService {

    /** Codes created through the API (receipt-created ones follow the same rule). */
    static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9-]{0,31}");

    private final ZoneRepository zones;
    private final LocationRepository locations;
    private final EntitlementsProjection projection;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public LocationService(ZoneRepository zones, LocationRepository locations, EntitlementsProjection projection,
                           JdbcTemplate jdbc, Clock clock) {
        this.zones = zones;
        this.locations = locations;
        this.projection = projection;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- placement of stock

    /** The warehouse's default (receiving) location; created when a legacy path left the warehouse without one. */
    @Transactional
    public WarehouseLocation defaultOf(UUID warehouseId) {
        return locations.findByWarehouseIdAndIsDefaultTrue(warehouseId).orElseGet(() -> {
            UUID id = jdbc.queryForObject("SELECT wh_default_location(?)", UUID.class, warehouseId);
            return locations.findById(id).orElseThrow();
        });
    }

    /**
     * Where a receipt of {@code code} lands: blank or inactive → the default location; an existing one → it; an
     * unknown code → created (zone by the prefix before the first dash) when the company has BIN_LOCATIONS, otherwise
     * the default location. Never fails: a receipt is not refused for its shelf.
     */
    @Transactional
    public WarehouseLocation resolveForReceipt(UUID companyId, UUID warehouseId, String code) {
        String raw = code == null ? "" : code.trim();
        if (raw.isEmpty()) {
            return defaultOf(warehouseId);
        }
        Optional<WarehouseLocation> found = locations.findByWarehouseIdAndCode(warehouseId, raw);
        if (found.isEmpty()) {
            found = locations.findByWarehouseIdAndCode(warehouseId, raw.toUpperCase(Locale.ROOT));
        }
        if (found.isPresent()) {
            return found.get().isActive() ? found.get() : defaultOf(warehouseId);
        }
        String normalized = raw.toUpperCase(Locale.ROOT);
        if (!CODE.matcher(normalized).matches() || !projection.forCompany(companyId).has(PlanFeature.BIN_LOCATIONS)) {
            return defaultOf(warehouseId);
        }
        UUID id = jdbc.queryForObject("SELECT wh_location_for(?, ?)", UUID.class, warehouseId, normalized);
        return locations.findById(id).orElseThrow();
    }

    /** An active location of the company's warehouse, else {@code LOCATION_NOT_FOUND}. */
    @Transactional(readOnly = true)
    public WarehouseLocation require(UUID companyId, UUID warehouseId, UUID locationId) {
        WarehouseLocation l = locationId == null ? null : locations.findById(locationId).orElse(null);
        if (l == null || !l.isActive() || !l.getWarehouseId().equals(warehouseId)
                || !isOwner(companyId, warehouseId)) {
            throw notFound();
        }
        return l;
    }

    /** The active locations among these ids that belong to the company's warehouse (one query). */
    @Transactional(readOnly = true)
    public Map<UUID, WarehouseLocation> activeOf(UUID companyId, UUID warehouseId, Collection<UUID> ids) {
        List<UUID> present = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (present.isEmpty() || !isOwner(companyId, warehouseId)) {
            return Map.of();
        }
        Map<UUID, WarehouseLocation> out = new java.util.HashMap<>();
        locations.findAllById(present).stream().filter(l -> l.isActive() && l.getWarehouseId().equals(warehouseId))
                .forEach(l -> out.put(l.getId(), l));
        return out;
    }

    /** Moves a batch to another location of its warehouse and writes a quantity-0 {@code RELOCATE} line on its card. */
    @Transactional
    public Placement move(UUID companyId, UUID batchId, UUID locationId) {
        projection.forCompany(companyId).requireFeature(PlanFeature.BIN_LOCATIONS);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT b.warehouse_id, b.location_id, b.on_hand, b.unit_cost, b.batch_no, c.code AS old_code
                FROM batches b JOIN warehouse_locations c ON c.id = b.location_id
                WHERE b.id = ? AND b.seller_company_id = ? FOR UPDATE OF b""", batchId, companyId);
        if (rows.isEmpty()) {
            throw new NotFoundException("Batch not found");
        }
        Map<String, Object> b = rows.getFirst();
        UUID warehouseId = (UUID) b.get("warehouse_id");
        WarehouseLocation target = require(companyId, warehouseId, locationId);
        if (!target.getId().equals(b.get("location_id"))) {
            jdbc.update("UPDATE batches SET location_id = ?, version = version + 1 WHERE id = ?", target.getId(), batchId);
            jdbc.update("""
                    INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, target, target_short,
                                                 quantity, balance_after, unit_cost)
                    VALUES (?, ?, ?, 'RELOCATE', 'RELOCATE', ?, ?, 0, ?, ?)""",
                    UUID.randomUUID(), batchId, Timestamp.from(clock.instant()),
                    trim(b.get("old_code") + " → " + target.getCode(), 255), trim(target.getCode(), 128),
                    b.get("on_hand"), (BigDecimal) b.get("unit_cost"));
        }
        return new Placement(batchId.toString(), target.getId().toString(), target.getCode());
    }

    // ---------------------------------------------------------------- reads

    @Transactional(readOnly = true)
    public List<ZoneView> zones(UUID companyId, UUID warehouseId) {
        requireOwner(companyId, warehouseId);
        return zones.findByWarehouseIdOrderByCodeAsc(warehouseId).stream().map(LocationService::view).toList();
    }

    @Transactional(readOnly = true)
    public List<LocationView> locations(UUID companyId, UUID warehouseId) {
        requireOwner(companyId, warehouseId);
        Map<UUID, WarehouseZone> byId = zones.findByWarehouseIdOrderByCodeAsc(warehouseId).stream()
                .collect(Collectors.toMap(WarehouseZone::getId, z -> z));
        return locations.findByWarehouseIdOrderByCodeAsc(warehouseId).stream()
                .map(l -> view(l, byId.get(l.getZoneId()))).toList();
    }

    /** Zone codes of the warehouses joined with {@code ", "} (the legacy {@code zones} text of the warehouse API). */
    @Transactional(readOnly = true)
    public Map<UUID, String> zoneCodes(Collection<UUID> warehouseIds) {
        Map<UUID, String> out = new LinkedHashMap<>();
        if (warehouseIds.isEmpty()) {
            return out;
        }
        String in = warehouseIds.stream().map(x -> "?").collect(Collectors.joining(","));
        jdbc.query("SELECT warehouse_id, code FROM warehouse_zones WHERE warehouse_id IN (" + in
                        + ") ORDER BY warehouse_id, code",
                rs -> {
                    out.merge(rs.getObject("warehouse_id", UUID.class), rs.getString("code"), (a, c) -> a + ", " + c);
                }, warehouseIds.toArray());
        return out;
    }

    // ---------------------------------------------------------------- stocktake scope

    /**
     * Resolves a stocktake zone reference of the warehouse: a zone UUID, or the legacy {@code "{WH}-{code}"} form
     * (zone with that code). Empty when the zone does not exist in this warehouse.
     */
    @Transactional(readOnly = true)
    public Optional<WarehouseZone> zoneOfScope(UUID warehouseId, String warehouseCode, String ref) {
        try {
            return zones.findById(UUID.fromString(ref)).filter(z -> z.getWarehouseId().equals(warehouseId));
        } catch (IllegalArgumentException notUuid) {
            int dash = ref.lastIndexOf('-');
            String prefix = dash >= 0 ? ref.substring(dash + 1) : ref;
            if (dash >= 0 && !ref.substring(0, dash).equals(warehouseCode) || prefix.isBlank()) {
                return Optional.empty();
            }
            return zones.findByWarehouseIdAndCode(warehouseId, prefix);
        }
    }

    @Transactional(readOnly = true)
    public Set<UUID> locationIdsOf(UUID zoneId) {
        return Set.copyOf(jdbc.queryForList("SELECT id FROM warehouse_locations WHERE zone_id = ?", UUID.class, zoneId));
    }

    // ---------------------------------------------------------------- management (BIN_LOCATIONS)

    @Transactional
    public ZoneView createZone(UUID companyId, UUID warehouseId, ZoneInput in) {
        requireManage(companyId, warehouseId);
        String code = newCode(in == null ? null : in.code());
        if (zones.findByWarehouseIdAndCode(warehouseId, code).isPresent()) {
            throw codeExists(code);
        }
        WarehouseZone z = new WarehouseZone();
        z.setId(UUID.randomUUID());
        z.setWarehouseId(warehouseId);
        z.setCode(code);
        z.setName(name(in.name(), code));
        z.setKind(kind(in.kind()));
        return view(saveUnique(zones, z, code));
    }

    @Transactional
    public ZoneView updateZone(UUID companyId, UUID warehouseId, UUID zoneId, ZoneInput in) {
        requireManage(companyId, warehouseId);
        WarehouseZone z = zones.findById(zoneId).filter(x -> x.getWarehouseId().equals(warehouseId))
                .orElseThrow(LocationService::notFound);
        if (in != null && in.code() != null && !in.code().isBlank()) {
            String code = newCode(in.code());
            if (!code.equals(z.getCode())) {
                if (zones.findByWarehouseIdAndCode(warehouseId, code).isPresent()) {
                    throw codeExists(code);
                }
                z.setCode(code);
            }
        }
        if (in != null) {
            z.setName(name(in.name(), z.getName()));
            if (in.kind() != null) {
                z.setKind(kind(in.kind()));
            }
        }
        return view(zones.saveAndFlush(z));
    }

    @Transactional
    public LocationView createLocation(UUID companyId, UUID warehouseId, LocationInput in) {
        requireManage(companyId, warehouseId);
        String code = newCode(in == null ? null : in.code());
        WarehouseZone zone = zoneOf(warehouseId, in.zoneId());
        if (locations.findByWarehouseIdAndCode(warehouseId, code).isPresent()) {
            throw codeExists(code);
        }
        WarehouseLocation l = new WarehouseLocation();
        l.setId(UUID.randomUUID());
        l.setWarehouseId(warehouseId);
        l.setZoneId(zone.getId());
        l.setCode(code);
        l.setActive(in.active() == null || in.active());
        return view(saveUnique(locations, l, code), zone);
    }

    @Transactional
    public LocationView updateLocation(UUID companyId, UUID warehouseId, UUID locationId, LocationInput in) {
        requireManage(companyId, warehouseId);
        WarehouseLocation l = locations.findById(locationId).filter(x -> x.getWarehouseId().equals(warehouseId))
                .orElseThrow(LocationService::notFound);
        if (in != null && in.code() != null && !in.code().isBlank()) {
            String code = newCode(in.code());
            if (!code.equals(l.getCode())) {
                if (l.isDefault()) {
                    throw new BadRequestException("The default location cannot be renamed");
                }
                if (locations.findByWarehouseIdAndCode(warehouseId, code).isPresent()) {
                    throw codeExists(code);
                }
                l.setCode(code);
            }
        }
        if (in != null && in.zoneId() != null && !in.zoneId().isBlank()) {
            l.setZoneId(zoneOf(warehouseId, in.zoneId()).getId());
        }
        if (in != null && in.active() != null && in.active() != l.isActive()) {
            if (!in.active()) {
                if (l.isDefault()) {
                    throw new BadRequestException("The default location cannot be deactivated");
                }
                Long onHand = jdbc.queryForObject("SELECT COALESCE(SUM(on_hand), 0) FROM batches WHERE location_id = ?",
                        Long.class, locationId);
                if (onHand != null && onHand > 0) {
                    throw new ConflictException("LOCATION_HAS_STOCK", "Location holds stock: " + l.getCode());
                }
            }
            l.setActive(in.active());
        }
        WarehouseLocation saved = locations.saveAndFlush(l);
        return view(saved, zones.findById(saved.getZoneId()).orElseThrow());
    }

    // ---------------------------------------------------------------- internals

    /** Saves; a race on the unique (warehouse, code) constraint becomes LOCATION_CODE_EXISTS, anything else is rethrown. */
    private static <T> T saveUnique(org.springframework.data.jpa.repository.JpaRepository<T, UUID> repo, T entity,
                                    String code) {
        try {
            return repo.saveAndFlush(entity);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            String m = String.valueOf(e.getMostSpecificCause().getMessage());
            if (m.contains("uq_warehouse_zones_code") || m.contains("uq_warehouse_locations_code")) {
                throw codeExists(code);
            }
            throw e;
        }
    }

    private void requireManage(UUID companyId, UUID warehouseId) {
        projection.forCompany(companyId).requireFeature(PlanFeature.BIN_LOCATIONS);
        requireOwner(companyId, warehouseId);
    }

    private void requireOwner(UUID companyId, UUID warehouseId) {
        if (!isOwner(companyId, warehouseId)) {
            throw new NotFoundException("WAREHOUSE_NOT_FOUND", "Warehouse not found");
        }
    }

    private boolean isOwner(UUID companyId, UUID warehouseId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM warehouses WHERE id = ? AND owner_company_id = ?",
                Integer.class, warehouseId, companyId);
        return n != null && n > 0;
    }

    private WarehouseZone zoneOf(UUID warehouseId, String rawZoneId) {
        try {
            return zones.findById(UUID.fromString(rawZoneId == null ? "" : rawZoneId.trim()))
                    .filter(z -> z.getWarehouseId().equals(warehouseId)).orElseThrow(LocationService::notFound);
        } catch (IllegalArgumentException e) {
            throw notFound();
        }
    }

    static String newCode(String raw) {
        String code = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(code).matches()) {
            throw new BadRequestException("Code must match [A-Z0-9][A-Z0-9-]{0,31}");
        }
        return code;
    }

    private static String name(String raw, String fallback) {
        String n = raw == null ? "" : raw.trim();
        return n.isEmpty() ? fallback : trim(n, 128);
    }

    private static String kind(String raw) {
        String k = raw == null || raw.isBlank() ? WarehouseZone.STORAGE : raw.trim().toUpperCase(Locale.ROOT);
        if (!WarehouseZone.KINDS.contains(k)) {
            throw new BadRequestException("kind must be STORAGE, RECEIVING, SHIPPING or QUARANTINE");
        }
        return k;
    }

    private static String trim(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static NotFoundException notFound() {
        return new NotFoundException("LOCATION_NOT_FOUND", "Location not found");
    }

    private static ConflictException codeExists(String code) {
        return new ConflictException("LOCATION_CODE_EXISTS", "Code already used in this warehouse: " + code);
    }

    private static ZoneView view(WarehouseZone z) {
        return new ZoneView(z.getId().toString(), z.getWarehouseId().toString(), z.getCode(), z.getName(), z.getKind());
    }

    private static LocationView view(WarehouseLocation l, WarehouseZone z) {
        return new LocationView(l.getId().toString(), l.getWarehouseId().toString(), l.getZoneId().toString(),
                z == null ? null : z.getCode(), l.getCode(), l.isActive(), l.isDefault());
    }
}
