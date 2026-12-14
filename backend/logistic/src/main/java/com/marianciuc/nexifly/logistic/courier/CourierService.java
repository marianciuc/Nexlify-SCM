package com.marianciuc.nexifly.logistic.courier;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.NumberSequences;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.Address;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.LabelFormat;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ParcelRequest;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ProviderParcel;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.Receiver;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ServiceType;
import com.marianciuc.nexifly.logistic.courier.CourierShipmentEn.SourceType;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Courier delivery as the third delivery mode (WS-7 spec §5): a seller hands a parcel to an external carrier, downloads the
 * label and follows the status. Every method takes the caller's company as {@code seller} (from the token, never from the
 * request) and answers a foreign id like a missing one. The carrier is called outside database transactions.
 */
@Service
public class CourierService {

    private static final Logger log = LoggerFactory.getLogger(CourierService.class);
    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");
    private static final Duration FIRST_POLL = Duration.ofSeconds(5);
    private static final List<CourierStatus> ENDED = List.of(CourierStatus.CANCELLED, CourierStatus.FAILED, CourierStatus.RETURNED);

    private final CourierShipmentRepository repo;
    private final ShipmentRepository shipments;
    private final CarrierRegistry registry;
    private final LogisticEntitlements entitlements;
    private final NumberSequences numbers;
    private final LogisticsEventPublisher events;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final CourierProperties props;
    private final Clock clock;

    public CourierService(CourierShipmentRepository repo, ShipmentRepository shipments, CarrierRegistry registry,
                          LogisticEntitlements entitlements, NumberSequences numbers, LogisticsEventPublisher events,
                          JdbcTemplate jdbc, TransactionTemplate tx, CourierProperties props, Clock clock) {
        this.repo = repo;
        this.shipments = shipments;
        this.registry = registry;
        this.entitlements = entitlements;
        this.numbers = numbers;
        this.events = events;
        this.jdbc = jdbc;
        this.tx = tx;
        this.props = props;
        this.clock = clock;
    }

    /** What the seller asks for; {@code shipmentId} for ORDER, {@code salesOrderId}/{@code sourceNumber} for SALES_ORDER. */
    public record Create(SourceType sourceType, UUID shipmentId, UUID salesOrderId, String sourceNumber, ServiceType service,
                         String parcelSize, int weightGrams, Receiver receiver, String lockerCode, Address address,
                         String reference, String comments) {
    }

    public record LabelFile(byte[] content, String contentType, String filename) {
    }

    public record TimelineEntry(Instant at, CourierStatus status, String providerStatus, String note) {
    }

    public record Config(String provider, boolean live, boolean simulation, BigDecimal pricePerLabel) {
    }

    public record Usage(String month, long labels, BigDecimal amount, String currency) {
    }

    public Config config() {
        CarrierPort active = registry.active();
        return new Config(active.code(), "INPOST".equals(active.code()), active instanceof SimulatableCarrier,
                props.pricePerLabel());
    }

    // ------------------------------------------------------------------------------------------------ create

    public CourierShipmentEn create(UUID seller, String actor, Create c) {
        entitlements.forCompany(seller).requireModule(PlanModule.COURIERS);
        validate(c);
        CarrierPort carrier = registry.active();
        UUID id = tx.execute(s -> reserve(seller, actor, c, carrier.code()));
        ProviderParcel parcel;
        try {
            parcel = carrier.createShipment(new ParcelRequest(c.service(), c.parcelSize(), c.weightGrams(), c.receiver(),
                    c.lockerCode(), c.address(), c.reference(), c.comments()));
        } catch (CarrierException e) {
            tx.executeWithoutResult(s -> fail(id, e));
            throw toDomain(e);
        }
        return tx.execute(s -> {
            CourierShipmentEn en = repo.findById(id).orElseThrow();
            en.setProviderShipmentId(parcel.providerId());
            record(en, "Przesyłka zarejestrowana u przewoźnika");
            applyProvider(en, parcel, clock.instant(), true);
            en.setNextPollAt(clock.instant().plus(FIRST_POLL));
            return repo.save(en);
        });
    }

    private void validate(Create c) {
        if (c.service() == ServiceType.LOCKER && (c.lockerCode() == null || c.address() != null)) {
            throw LogisticsErrors.unprocessable("COURIER_SOURCE_INVALID", "A locker shipment needs a locker code and no address");
        }
        if (c.service() == ServiceType.COURIER && (c.address() == null || c.lockerCode() != null)) {
            throw LogisticsErrors.unprocessable("COURIER_SOURCE_INVALID", "A courier shipment needs an address and no locker code");
        }
        if (c.sourceType() == SourceType.ORDER && c.shipmentId() == null
                || c.sourceType() == SourceType.SALES_ORDER && c.salesOrderId() == null) {
            throw LogisticsErrors.unprocessable("COURIER_SOURCE_INVALID", "The source id is missing");
        }
    }

    private UUID reserve(UUID seller, String actor, Create c, String provider) {
        Instant now = clock.instant();
        CourierShipmentEn en = new CourierShipmentEn();
        en.setId(UUID.randomUUID());
        en.setSellerCompanyId(seller);
        en.setSourceType(c.sourceType());
        if (c.sourceType() == SourceType.ORDER) {
            ShipmentEn s = shipments.findById(c.shipmentId()).filter(x -> seller.equals(x.getCarrierCompanyId())
                    && seller.equals(x.getSellerCompanyId()) && x.getKind() == ShipmentKind.ORDER)
                    .orElseThrow(() -> LogisticsErrors.notFound("Shipment"));
            if (s.getStatus() != ShipmentStatus.READY_FOR_PLANNING) {
                throw LogisticsErrors.unprocessable("COURIER_SOURCE_INVALID", "The shipment is not ready for dispatch");
            }
            if (repo.existsByShipmentIdAndStatusNotIn(s.getId(), ENDED)) {
                throw LogisticsErrors.conflict("COURIER_ALREADY_EXISTS", "The shipment already has a courier parcel");
            }
            s.transitionTo(ShipmentStatus.PLANNED, now);
            shipments.save(s);
            en.setShipmentId(s.getId());
            en.setOrderId(s.getOrderId());
            en.setSourceId(s.getOrderId());
            en.setSourceNumber(s.getOrderNumber());
            en.setBuyerCompanyId(s.getBuyerCompanyId());
        } else if (c.sourceType() == SourceType.SALES_ORDER) {
            en.setSourceId(c.salesOrderId());
            en.setSourceNumber(c.sourceNumber());
        }
        en.setNumber(nextNumber(now));
        en.setProvider(provider);
        en.setService(c.service());
        en.setParcelSize(c.parcelSize());
        en.setWeightKg(BigDecimal.valueOf(c.weightGrams(), 3).setScale(2, java.math.RoundingMode.UP));
        en.setReceiverCompany(blankToNull(c.receiver().companyName()));
        en.setReceiverFirstName(c.receiver().firstName());
        en.setReceiverLastName(c.receiver().lastName());
        en.setReceiverEmail(c.receiver().email());
        en.setReceiverPhone(c.receiver().phone());
        en.setLockerCode(c.lockerCode());
        if (c.address() != null) {
            en.setAddressStreet(c.address().street());
            en.setAddressBuilding(c.address().buildingNumber());
            en.setAddressCity(c.address().city());
            en.setAddressPostCode(c.address().postCode());
        }
        en.setReference(blankToNull(c.reference()));
        en.setComments(blankToNull(c.comments()));
        en.setStatus(CourierStatus.CREATED);
        en.setCreatedBy(actor);
        en.setCreatedAt(now);
        en.setUpdatedAt(now);
        repo.save(en);
        return en.getId();
    }

    private void fail(UUID id, CarrierException e) {
        CourierShipmentEn en = repo.findById(id).orElseThrow();
        en.setStatus(CourierStatus.FAILED);
        en.setErrorCode(e.kind().name());
        en.setNextPollAt(null);
        releaseShipment(en, clock.instant());
        record(en, "Błąd przewoźnika: " + e.kind());
        repo.save(en);
    }

    private String nextNumber(Instant now) {
        YearMonth ym = YearMonth.from(now.atZone(WARSAW));
        long n = numbers.nextGlobal("KU/" + ym.getYear() + "/" + String.format("%02d", ym.getMonthValue()), 0);
        return String.format("KU/%d/%02d/%04d", ym.getYear(), ym.getMonthValue(), n);
    }

    // ------------------------------------------------------------------------------------------------ reads

    public CourierShipmentEn get(UUID seller, UUID id) {
        return repo.findByIdAndSellerCompanyId(id, seller).orElseThrow(() -> LogisticsErrors.notFound("Courier shipment"));
    }

    public List<CourierShipmentEn> list(UUID seller, CourierStatus status, UUID sourceId, UUID orderId, int limit) {
        return repo.search(seller, status, sourceId, orderId, PageRequest.of(0, Math.max(1, Math.min(limit, 100))));
    }

    /** Parcels of an order for its seller or buyer; anyone else gets an empty list, as for an order without parcels. */
    public List<CourierShipmentEn> forOrder(UUID company, UUID orderId) {
        return repo.findOfOrderForParty(orderId, company);
    }

    public List<TimelineEntry> timeline(UUID courierShipmentId) {
        return jdbc.query("SELECT at, status, provider_status, note FROM courier_events WHERE courier_shipment_id = ? ORDER BY id",
                (rs, n) -> new TimelineEntry(rs.getTimestamp(1).toInstant(), CourierStatus.valueOf(rs.getString(2)),
                        rs.getString(3), rs.getString(4)), courierShipmentId);
    }

    public Usage usage(UUID seller, YearMonth month) {
        Instant from = month.atDay(1).atStartOfDay(WARSAW).toInstant();
        Instant to = month.plusMonths(1).atDay(1).atStartOfDay(WARSAW).toInstant();
        return jdbc.queryForObject("""
                SELECT count(*), COALESCE(sum(amount), 0) FROM courier_label_charges
                WHERE seller_company_id = ? AND issued_at >= ? AND issued_at < ?""",
                (rs, n) -> new Usage(month.toString(), rs.getLong(1), rs.getBigDecimal(2), "PLN"),
                seller, Timestamp.from(from), Timestamp.from(to));
    }

    // ------------------------------------------------------------------------------------------------ actions

    /** Asks the carrier for the current state now and re-arms polling. */
    public CourierShipmentEn refresh(UUID seller, UUID id) {
        CourierShipmentEn en = get(seller, id);
        if (!en.getStatus().terminal() && en.getProviderShipmentId() != null) {
            pollOne(id, true);
        }
        return get(seller, id);
    }

    public CourierShipmentEn cancel(UUID seller, UUID id) {
        CourierShipmentEn en = get(seller, id);
        if (en.getStatus() != CourierStatus.CREATED && en.getStatus() != CourierStatus.LABEL_READY) {
            throw LogisticsErrors.conflict("COURIER_INVALID_STATE", "A parcel in status " + en.getStatus() + " cannot be cancelled");
        }
        try {
            carrierOf(en).cancel(en.getProviderShipmentId());
        } catch (CarrierException e) {
            if (e.kind() == CarrierException.Kind.REJECTED) {
                throw LogisticsErrors.conflict("COURIER_INVALID_STATE", "The carrier no longer accepts a cancellation");
            }
            throw toDomain(e);
        }
        return tx.execute(s -> {
            CourierShipmentEn cur = repo.findById(id).orElseThrow();
            moveTo(cur, CourierStatus.CANCELLED, "canceled", clock.instant(), "Anulowano przesyłkę");
            return repo.save(cur);
        });
    }

    /** The label; the first successful download of a shipment records the per-label charge, later ones are free. */
    public LabelFile label(UUID seller, UUID id, LabelFormat format) {
        entitlements.forCompany(seller).requireModule(PlanModule.COURIERS);
        CourierShipmentEn en = get(seller, id);
        if (en.getStatus() == CourierStatus.CREATED && en.getProviderShipmentId() != null) {
            pollOne(id, false);
            en = get(seller, id);
        }
        if (en.getStatus() == CourierStatus.CREATED || en.getStatus() == CourierStatus.CANCELLED
                || en.getStatus() == CourierStatus.FAILED || en.getProviderShipmentId() == null) {
            throw LogisticsErrors.conflict("COURIER_LABEL_NOT_READY", "The label is not available in status " + en.getStatus());
        }
        byte[] bytes;
        try {
            bytes = carrierOf(en).getLabel(en.getProviderShipmentId(), format);
        } catch (CarrierException e) {
            throw toDomain(e);
        }
        UUID shipmentId = en.getId();
        tx.executeWithoutResult(s -> {
            Instant now = clock.instant();
            int inserted = jdbc.update("""
                    INSERT INTO courier_label_charges (id, courier_shipment_id, seller_company_id, amount, currency, format, issued_at)
                    VALUES (?, ?, ?, ?, 'PLN', ?, ?) ON CONFLICT (courier_shipment_id) DO NOTHING""",
                    UUID.randomUUID(), shipmentId, seller, props.pricePerLabel(), format.extension(), Timestamp.from(now));
            if (inserted > 0) {
                CourierShipmentEn cur = repo.findById(shipmentId).orElseThrow();
                cur.setLabelIssuedAt(now);
                cur.setUpdatedAt(now);
                repo.save(cur);
            }
        });
        return new LabelFile(bytes, format.contentType(), "label-" + en.getNumber().replace('/', '-') + "." + format.extension());
    }

    /** Fake carrier only: moves the parcel as the carrier's scans would, then reads the state back through the normal path. */
    public CourierShipmentEn simulate(UUID seller, UUID id, CourierStatus target) {
        CourierShipmentEn en = get(seller, id);
        if (!(registry.byCode(en.getProvider()).orElse(null) instanceof SimulatableCarrier fake)) {
            throw LogisticsErrors.conflict("COURIER_SIMULATION_UNAVAILABLE", "Only parcels of the test carrier can be simulated");
        }
        if (en.getStatus().terminal() || en.getProviderShipmentId() == null) {
            throw LogisticsErrors.conflict("COURIER_INVALID_STATE", "A parcel in status " + en.getStatus() + " cannot move");
        }
        try {
            fake.simulate(en.getProviderShipmentId(), target);
        } catch (CarrierException e) {
            throw LogisticsErrors.unprocessable("COURIER_SOURCE_INVALID", e.getMessage());
        }
        pollOne(id, true);
        return get(seller, id);
    }

    // ------------------------------------------------------------------------------------------------ polling

    /** Scheduled job body: reads the state of at most {@code batch} due parcels; returns how many were read. */
    public int pollDue() {
        List<UUID> due = repo.dueForPoll(clock.instant(), PageRequest.of(0, Math.max(1, props.poll().batch())));
        for (UUID id : due) {
            try {
                pollOne(id, false);
            } catch (RuntimeException e) {
                log.warn("Courier poll of {} failed: {}", id, e.toString());
            }
        }
        return due.size();
    }

    void pollOne(UUID id, boolean rearm) {
        CourierShipmentEn en = repo.findById(id).orElse(null);
        if (en == null || en.getStatus().terminal() || en.getProviderShipmentId() == null) {
            return;
        }
        ProviderParcel parcel;
        try {
            parcel = carrierOf(en).getStatus(en.getProviderShipmentId());
        } catch (CarrierException e) {
            tx.executeWithoutResult(s -> {
                CourierShipmentEn cur = repo.findById(id).orElseThrow();
                cur.setErrorCode(e.kind().name());
                schedule(cur, false, clock.instant());
                repo.save(cur);
            });
            if (rearm) {
                throw toDomain(e);
            }
            return;
        }
        tx.executeWithoutResult(s -> {
            CourierShipmentEn cur = repo.findById(id).orElseThrow();
            if (cur.getStatus().terminal()) {
                return;
            }
            cur.setErrorCode(null);
            if (rearm) {
                cur.setPollAttempts(0);
            }
            applyProvider(cur, parcel, clock.instant(), false);
            repo.save(cur);
        });
    }

    // ------------------------------------------------------------------------------------------------ state machine

    private CarrierPort carrierOf(CourierShipmentEn en) {
        return registry.byCode(en.getProvider()).orElseThrow(() ->
                new DomainException("COURIER_PROVIDER_UNAVAILABLE", HttpStatus.BAD_GATEWAY,
                        "The carrier " + en.getProvider() + " is not configured on this deployment"));
    }

    /** Stores the carrier's report: tracking number, raw status and, when it is a forward move, the platform status. */
    private void applyProvider(CourierShipmentEn c, ProviderParcel p, Instant now, boolean created) {
        boolean changed = false;
        if (p.trackingNumber() != null && !p.trackingNumber().equals(c.getTrackingNumber())) {
            c.setTrackingNumber(p.trackingNumber());
            changed = true;
        }
        CourierStatus mapped = CourierStatus.fromProvider(p.rawStatus());
        if (p.rawStatus() != null && !p.rawStatus().equals(c.getProviderStatus())) {
            c.setProviderStatus(p.rawStatus());
            changed = true;
        }
        if (c.getStatus().canMoveTo(mapped)) {
            moveTo(c, mapped, p.rawStatus(), now, null);
            changed = true;
        } else if (changed && !created) {
            record(c, c.getStatus(), p.rawStatus(), c.getTrackingNumber() != null && p.trackingNumber() != null
                    ? "Numer przesyłki: " + p.trackingNumber() : "Status przewoźnika: " + p.rawStatus());
        }
        c.setUpdatedAt(now);
        schedule(c, changed, now);
    }

    private void moveTo(CourierShipmentEn c, CourierStatus next, String raw, Instant now, String note) {
        c.setStatus(next);
        c.setProviderStatus(raw == null ? c.getProviderStatus() : raw);
        c.setUpdatedAt(now);
        if (next == CourierStatus.DELIVERED) {
            c.setDeliveredAt(now);
        }
        record(c, next, raw, note);
        syncShipment(c, next, now);
        schedule(c, true, now);
    }

    private void schedule(CourierShipmentEn c, boolean changed, Instant now) {
        if (c.getStatus().terminal()) {
            c.setNextPollAt(null);
            return;
        }
        c.setPollAttempts(changed ? 0 : c.getPollAttempts() + 1);
        CourierProperties.Poll poll = props.poll();
        if (c.getPollAttempts() >= poll.maxAttempts()) {
            c.setNextPollAt(null);
            return;
        }
        long factor = 1L << Math.min(c.getPollAttempts(), 20);
        Duration delay = poll.baseDelay().multipliedBy(factor);
        c.setNextPollAt(now.plus(delay.compareTo(poll.maxDelay()) > 0 ? poll.maxDelay() : delay));
    }

    private void record(CourierShipmentEn c, String note) {
        record(c, c.getStatus(), c.getProviderStatus(), note);
    }

    private void record(CourierShipmentEn c, CourierStatus status, String raw, String note) {
        jdbc.update("INSERT INTO courier_events (courier_shipment_id, at, status, provider_status, note) VALUES (?, ?, ?, ?, ?)",
                c.getId(), Timestamp.from(clock.instant()), status.name(), raw, note);
    }

    /** Keeps the pool shipment of a marketplace order in step, so the order saga sees picked up / delivered / failed. */
    private void syncShipment(CourierShipmentEn c, CourierStatus status, Instant now) {
        if (c.getShipmentId() == null) {
            return;
        }
        ShipmentEn s = shipments.findById(c.getShipmentId()).orElse(null);
        if (s == null) {
            return;
        }
        switch (status) {
            case IN_TRANSIT, OUT_FOR_DELIVERY, READY_FOR_PICKUP -> pickUp(c, s, now);
            case DELIVERED -> {
                pickUp(c, s, now);
                if (s.getStatus() == ShipmentStatus.PICKED_UP) {
                    s.transitionTo(ShipmentStatus.DELIVERED, now);
                    s.setDeliveredAt(now);
                    Map<String, Object> extra = courierExtra(c);
                    extra.put("deliveredAt", now);
                    extra.put("receivedBy", "Kurier " + c.getProvider());
                    extra.put("inFull", true);
                    extra.put("shortages", List.of());
                    extra.put("withinWindow", true);
                    events.shipmentEvent("ShipmentDelivered", s, extra);
                }
            }
            case RETURNED -> {
                if (s.getStatus() == ShipmentStatus.PLANNED || s.getStatus() == ShipmentStatus.PICKED_UP) {
                    s.transitionTo(ShipmentStatus.DELIVERY_FAILED, now);
                    Map<String, Object> extra = courierExtra(c);
                    extra.put("stage", "DELIVERY");
                    extra.put("reason", "Przesyłka zwrócona do nadawcy");
                    extra.put("attempt", s.getAttempts() + 1);
                    extra.put("willRetry", false);
                    events.shipmentEvent("ShipmentDeliveryFailed", s, extra);
                }
            }
            case CANCELLED, FAILED -> releaseShipment(c, now);
            default -> { }
        }
        shipments.save(s);
    }

    private void pickUp(CourierShipmentEn c, ShipmentEn s, Instant now) {
        if (s.getStatus() == ShipmentStatus.PLANNED) {
            s.transitionTo(ShipmentStatus.PICKED_UP, now);
            s.setPickedUpAt(now);
            Map<String, Object> extra = courierExtra(c);
            extra.put("pickedUpAt", now);
            extra.put("handlingUnits", List.of());
            extra.put("partial", false);
            events.shipmentEvent("ShipmentPickedUp", s, extra);
        }
    }

    private Map<String, Object> courierExtra(CourierShipmentEn c) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("courierShipmentId", c.getId());
        extra.put("courierNumber", c.getNumber());
        extra.put("trackingNumber", c.getTrackingNumber());
        return extra;
    }

    /** A cancelled or failed parcel gives its pool shipment back to the seller's own pool. */
    private void releaseShipment(CourierShipmentEn c, Instant now) {
        if (c.getShipmentId() == null) {
            return;
        }
        shipments.findById(c.getShipmentId()).ifPresent(s -> {
            if (s.getStatus() == ShipmentStatus.PLANNED) {
                s.transitionTo(ShipmentStatus.READY_FOR_PLANNING, now);
                shipments.save(s);
            }
        });
    }

    private DomainException toDomain(CarrierException e) {
        return switch (e.kind()) {
            case TIMEOUT -> new DomainException("COURIER_PROVIDER_TIMEOUT", HttpStatus.GATEWAY_TIMEOUT, e.getMessage());
            case REJECTED -> new DomainException("COURIER_PROVIDER_REJECTED", HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
            case NOT_READY -> new DomainException("COURIER_LABEL_NOT_READY", HttpStatus.CONFLICT, e.getMessage());
            default -> new DomainException("COURIER_PROVIDER_UNAVAILABLE", HttpStatus.BAD_GATEWAY, e.getMessage());
        };
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
