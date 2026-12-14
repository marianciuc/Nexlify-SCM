package com.marianciuc.nexifly.inventory.stock;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos.SellerWarehouseRef;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.SellerWarehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.SellerWarehouseInput;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Seller warehouses master data (SCR-301 / DLG-301). Publishes {@code WarehouseUpserted} (note 06 §4.3). */
@Service
public class WarehouseService {

    private final WarehouseRepository warehouses;
    private final BatchRepository batches;
    private final OutboxWriter outbox;
    private final InventoryProperties props;
    private final Clock clock;

    public WarehouseService(WarehouseRepository warehouses, BatchRepository batches, OutboxWriter outbox,
                            InventoryProperties props, Clock clock) {
        this.warehouses = warehouses;
        this.batches = batches;
        this.outbox = outbox;
        this.props = props;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<SellerWarehouse> list() {
        List<Warehouse> own = warehouses.findByOwnerCompanyIdOrderByCodeAsc(Caller.companyId());
        Map<UUID, List<Batch>> stock = batches.findByWarehouseIdIn(own.stream().map(Warehouse::getId).toList())
                .stream().collect(Collectors.groupingBy(Batch::getWarehouseId));
        Map<UUID, String> zoneCodes = locations.zoneCodes(own.stream().map(Warehouse::getId).toList());
        return own.stream().map(w -> toDto(w, stock.getOrDefault(w.getId(), List.of()),
                zoneCodes.getOrDefault(w.getId(), ""))).toList();
    }

    @Transactional(readOnly = true)
    public List<SellerWarehouseRef> refs() {
        return warehouses.findByOwnerCompanyIdOrderByCodeAsc(Caller.companyId()).stream()
                .filter(Warehouse::isActive)
                .map(w -> new SellerWarehouseRef(w.getId().toString(), w.getCode(), w.getName())).toList();
    }

    @Transactional
    public SellerWarehouse create(SellerWarehouseInput in) {
        UUID company = Caller.companyId();
        projection.lockForCompany(company).requireRoom(com.marianciuc.nexifly.commons.plan.PlanLimit.WAREHOUSES,
                warehouses.countByOwnerCompanyId(company));
        String code = validCode(in);
        if (warehouses.existsByOwnerCompanyIdAndCode(company, code)) {
            throw new ConflictException("WAREHOUSE_CODE_TAKEN", "Warehouse code already used: " + code);
        }
        Warehouse w = new Warehouse();
        w.setId(UUID.randomUUID());
        w.setOwnerCompanyId(company);
        w.setCode(code);
        w.setCreatedAt(clock.instant());
        apply(w, in);
        return saved(w);
    }

    @Transactional
    public SellerWarehouse update(String rawId, SellerWarehouseInput in) {
        Warehouse w = warehouses.findById(Ids.uuid(rawId))
                .filter(x -> x.getOwnerCompanyId().equals(Caller.companyId()))
                .orElseThrow(() -> new NotFoundException("WAREHOUSE_NOT_FOUND", "Warehouse not found"));
        String code = validCode(in);
        if (!code.equals(w.getCode())) {
            // The code is part of document numbers: immutable once stock was booked.
            if (!batches.findByWarehouseIdIn(List.of(w.getId())).isEmpty()) {
                throw new ValidationException("WAREHOUSE_CODE_LOCKED", "Code cannot change after the first document",
                        List.of(new FieldViolation("code", "WAREHOUSE_CODE_LOCKED", "Code is used in documents")));
            }
            if (warehouses.existsByOwnerCompanyIdAndCode(w.getOwnerCompanyId(), code)) {
                throw new ConflictException("WAREHOUSE_CODE_TAKEN", "Warehouse code already used: " + code);
            }
            w.setCode(code);
        }
        apply(w, in);
        return saved(w);
    }

    private SellerWarehouse saved(Warehouse w) {
        w.setUpdatedAt(clock.instant());
        warehouses.saveAndFlush(w);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("warehouseId", w.getId());
        payload.put("ownerCompanyId", w.getOwnerCompanyId());
        payload.put("code", w.getCode());
        payload.put("lat", w.getLat());
        payload.put("lon", w.getLng());
        payload.put("address", w.getAddress());
        payload.put("pickupWindows", pickupWindows(w.getHours()));
        payload.put("serviceTimeMin", 20);
        payload.put("dockCount", w.getDocks());
        payload.put("active", w.isActive());
        outbox.write("Warehouse", w.getId(), props.topics().events(), "WarehouseUpserted", payload);
        return toDto(w, batches.findByWarehouseIdIn(List.of(w.getId())),
                locations.zoneCodes(List.of(w.getId())).getOrDefault(w.getId(), ""));
    }

    /** {@code "pn–pt 06:00–22:00"} → {@code [{from:"06:00", to:"22:00", label}]} (logistic reads from/to). */
    static List<Map<String, Object>> pickupWindows(String hours) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2}:\\d{2})\\D+(\\d{1,2}:\\d{2})")
                .matcher(hours == null ? "" : hours);
        Map<String, Object> window = new LinkedHashMap<>();
        if (m.find()) {
            window.put("from", pad(m.group(1)));
            window.put("to", pad(m.group(2)));
        }
        window.put("label", hours);
        return List.of(window);
    }

    private static String pad(String hhmm) {
        return hhmm.length() == 4 ? "0" + hhmm : hhmm;
    }

    private static String validCode(SellerWarehouseInput in) {
        String code = in.code() == null ? "" : in.code().trim().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9]{2,8}")) {
            throw new ValidationException("WAREHOUSE_CODE_INVALID", "Code must be 2–8 letters/digits",
                    List.of(new FieldViolation("code", "WAREHOUSE_CODE_INVALID", "2–8 letters/digits")));
        }
        if (in.name() == null || in.name().isBlank()) {
            throw new ValidationException("WAREHOUSE_NAME_REQUIRED", "Name is required",
                    List.of(new FieldViolation("name", "REQUIRED", "Name is required")));
        }
        return code;
    }

    private static void apply(Warehouse w, SellerWarehouseInput in) {
        w.setName(in.name().trim());
        String address = in.address() == null ? "" : in.address().trim();
        boolean addressChanged = !address.equals(w.getAddress());
        w.setAddress(address);
        w.setDocks(in.docks() == null ? Math.max(1, w.getDocks()) : Math.max(0, in.docks()));
        w.setHours(in.hours() == null ? "" : in.hours());
        if (in.pin() != null && in.pin().lat() != null && in.pin().lng() != null) {
            // Pin set by hand (DLG-301.02) wins over geocoding.
            w.setLat(BigDecimal.valueOf(in.pin().lat()).setScale(6, RoundingMode.HALF_UP));
            w.setLng(BigDecimal.valueOf(in.pin().lng()).setScale(6, RoundingMode.HALF_UP));
        } else if (addressChanged) {
            // No geocoder in inventory: the coordinates are unknown until a pin is set (UI shows GEO_MISSING).
            w.setLat(null);
            w.setLng(null);
        }
    }

    static SellerWarehouse toDto(Warehouse w, List<Batch> stock, String zones) {
        BigDecimal value = stock.stream().map(b -> b.getUnitCost().multiply(BigDecimal.valueOf(b.getOnHand())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        int units = stock.stream().mapToInt(Batch::getOnHand).sum();
        int fill = w.getCapacityUnits() <= 0 ? 0 : Math.min(100, (int) Math.round(units * 100.0 / w.getCapacityUnits()));
        return new SellerWarehouse(w.getId().toString(), w.getCode(), w.getName(), w.getAddress(),
                w.getLat() == null ? null : w.getLat().doubleValue(), w.getLng() == null ? null : w.getLng().doubleValue(),
                w.getDocks(), w.getHours(), zones, Dec.money(value), fill);
    }

    // Zones are entities now (V14): the response text is the zone codes; the request's `zones` is ignored.
    private com.marianciuc.nexifly.inventory.location.LocationService locations;

    @org.springframework.beans.factory.annotation.Autowired
    void setLocations(com.marianciuc.nexifly.inventory.location.LocationService locations) {
        this.locations = locations;
    }

    // Plan limit check (WS-0). Setter injection keeps the constructor and the lines above unchanged: the ArchUnit
    // freeze store records them.
    private com.marianciuc.nexifly.inventory.plan.EntitlementsProjection projection;

    @org.springframework.beans.factory.annotation.Autowired
    void setProjection(com.marianciuc.nexifly.inventory.plan.EntitlementsProjection projection) {
        this.projection = projection;
    }
}
