package com.marianciuc.nexifly.logistic.pod;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

/**
 * Proof-of-Delivery photos (vault 10 §4.3, §8; flow 40 checkpoint 7, flow 42 evidence).
 * <ul>
 *   <li>upload: the assigned DRIVER of a started trip, DELIVERY stop still open or delivered; JPEG / PNG / WebP by
 *       file signature, ≤ {@code logistics.pod.max-file-bytes} each (413), ≤ {@code max-photos-per-stop} (422);</li>
 *   <li>read: the buyer and the seller of a shipment served by the stop, the carrier (platform logistics staff; a
 *       DRIVER only on the own trip) and the moderator — everybody else 403 {@code POD_ACCESS_DENIED}.</li>
 * </ul>
 */
@Service
public class PodPhotoService {

    private static final Logger log = LoggerFactory.getLogger(PodPhotoService.class);
    private static final Set<String> MODERATOR_ROLES = Set.of("PLATFORM_MODERATOR", "PLATFORM_ADMIN");
    private static final Set<String> CARRIER_ROLES = Set.of("LOGISTICS_PLANNER", "LOGISTICS_OPERATOR", "HUB_OPERATOR",
            "PLATFORM_ADMIN");

    /** Photo metadata as served to the UI; {@code url} downloads the bytes. */
    public record PodPhoto(String id, String stopId, int seq, String contentType, int size, String sha256,
                           String createdAt, String url) {
    }

    /** Photos of one delivery stop of an order (buyer / seller order view). */
    public record StopPhotos(String stopId, String tripNumber, List<String> shipmentNumbers, String status,
                             String signerName, String signedAt, List<PodPhoto> photos) {
    }

    private final PodPhotoStore store;
    private final PodPhotoProperties props;
    private final TripStopRepository stops;
    private final TripRepository trips;
    private final ShipmentRepository shipments;
    private final DriverRepository drivers;
    private final LogisticsProperties logistics;
    private final Json json;
    private final Clock clock;

    public PodPhotoService(PodPhotoStore store, PodPhotoProperties props, TripStopRepository stops,
                           TripRepository trips, ShipmentRepository shipments, DriverRepository drivers,
                           LogisticsProperties logistics, Json json, Clock clock) {
        this.store = store;
        this.props = props;
        this.stops = stops;
        this.trips = trips;
        this.shipments = shipments;
        this.drivers = drivers;
        this.logistics = logistics;
        this.json = json;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ upload

    @Transactional
    public List<PodPhoto> upload(UUID stopId, List<MultipartFile> files, String email) {
        DriverEn driver = driver(email);
        TripStopEn stop = stops.findById(stopId).orElseThrow(() -> LogisticsErrors.notFound("Stop " + stopId));
        TripEn trip = trips.findById(stop.getTripId()).orElseThrow(() -> LogisticsErrors.notFound("Stop " + stopId));
        if (!driver.getId().equals(trip.getDriverId())) {
            // A foreign stop is not disclosed (T-LOG-04).
            throw LogisticsErrors.notFound("Stop " + stopId);
        }
        if (stop.getKind() != StopKind.DELIVERY) {
            throw LogisticsErrors.unprocessable("POD_PHOTO_NOT_DELIVERY_STOP", "PoD photos belong to a delivery stop");
        }
        if (trip.getStatus() != TripStatus.IN_PROGRESS && trip.getStatus() != TripStatus.COMPLETED) {
            throw LogisticsErrors.conflict("TRIP_NOT_STARTED", trip.getStatus().name());
        }
        if (stop.getStatus() != StopStatus.PENDING && stop.getStatus() != StopStatus.DELIVERED) {
            throw LogisticsErrors.conflict("POD_STOP_CLOSED", stop.getStatus().name());
        }
        List<MultipartFile> parts = files == null ? List.of() : files.stream().filter(Objects::nonNull).toList();
        if (parts.isEmpty()) {
            throw LogisticsErrors.unprocessable("POD_PHOTO_REQUIRED", "Multipart part 'file' with an image required");
        }
        int existing = store.count(stopId);
        if (existing + parts.size() > props.maxPhotosPerStop()) {
            throw LogisticsErrors.unprocessable("POD_PHOTO_LIMIT_EXCEEDED",
                    "At most " + props.maxPhotosPerStop() + " photos per stop (" + existing + " stored)");
        }
        List<byte[]> contents = new ArrayList<>();
        List<String> types = new ArrayList<>();
        for (MultipartFile part : parts) {
            byte[] bytes = bytes(part);
            String type = validate(bytes);
            contents.add(bytes);
            types.add(type);
        }
        UUID uploader = TenantContext.require().userId();
        List<PodPhoto> saved = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            PodPhotoStore.PhotoMeta meta = store.save(trip.getId(), stopId, types.get(i),
                    fileName(parts.get(i).getOriginalFilename()), contents.get(i), uploader);
            saved.add(view(meta));
        }
        if (stop.getStatus() == StopStatus.DELIVERED && stop.getPod() != null) {
            // Photos sent after the DELIVERED event (offline queue): the PoD summary follows the store.
            syncPodCount(stop);
        }
        log.info("PoD: {} photo(s) stored for stop {} of trip {}", saved.size(), stopId, trip.getNumber());
        return saved;
    }

    /** Signature + size check; returns the detected content type. */
    String validate(byte[] bytes) {
        if (bytes.length == 0) {
            throw LogisticsErrors.unprocessable("POD_PHOTO_EMPTY", "Empty file");
        }
        if (bytes.length > props.maxFileBytes()) {
            throw new DomainException("POD_PHOTO_TOO_LARGE", HttpStatus.CONTENT_TOO_LARGE,
                    "Photo of " + bytes.length + " B exceeds " + props.maxFileBytes() + " B");
        }
        String type = ImageSignature.detect(bytes).orElse(null);
        if (type == null || !props.allowedTypes().contains(type)) {
            throw LogisticsErrors.unprocessable("POD_PHOTO_TYPE_NOT_ALLOWED",
                    "Only " + String.join(", ", props.allowedTypes()) + " (checked by file signature)");
        }
        return type;
    }

    private void syncPodCount(TripStopEn stop) {
        Map<String, Object> next = new LinkedHashMap<>(Objects.requireNonNullElse(
                json.read(stop.getPod(), new TypeReference<Map<String, Object>>() {
                }), Map.of()));
        int claimed = next.get("photos") instanceof Number n ? n.intValue() : 0;
        next.put("photos", Math.max(claimed, store.count(stop.getId())));
        stop.setPod(json.write(next));
    }

    // ------------------------------------------------------------------------------------------------ read

    @Transactional(readOnly = true)
    public List<PodPhoto> ofStop(UUID stopId) {
        TripStopEn stop = stops.findById(stopId).orElseThrow(() -> LogisticsErrors.notFound("Stop " + stopId));
        TripEn trip = trips.findById(stop.getTripId()).orElseThrow(() -> LogisticsErrors.notFound("Stop " + stopId));
        requireAccess(trip, stop);
        return store.list(List.of(stopId)).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public PodPhotoStore.Photo download(UUID photoId) {
        PodPhotoStore.PhotoMeta meta = store.meta(photoId).orElseThrow(() -> LogisticsErrors.notFound("Photo " + photoId));
        TripStopEn stop = stops.findById(meta.stopId()).orElseThrow(() -> LogisticsErrors.notFound("Photo " + photoId));
        TripEn trip = trips.findById(stop.getTripId()).orElseThrow(() -> LogisticsErrors.notFound("Photo " + photoId));
        requireAccess(trip, stop);
        return store.load(photoId).orElseThrow(() -> LogisticsErrors.notFound("Photo " + photoId));
    }

    /** Delivery stops of the order's shipments with their PoD photos (order parties, carrier, moderator). */
    @Transactional(readOnly = true)
    public List<StopPhotos> ofOrder(UUID orderId) {
        List<ShipmentEn> ofOrder = shipments.findByOrderIdOrderByCreatedAt(orderId).stream()
                .filter(s -> s.getStatus() != ShipmentStatus.CANCELLED).toList();
        if (ofOrder.isEmpty()) {
            throw LogisticsErrors.notFound("Shipment of order " + orderId);
        }
        CurrentUser user = TenantContext.require();
        if (!moderator(user) && !carrierStaff(user) && ofOrder.stream().noneMatch(s -> party(user, s))) {
            throw denied();
        }
        List<StopPhotos> result = new ArrayList<>();
        for (ShipmentEn s : ofOrder) {
            if (s.getTripId() == null) {
                continue;
            }
            TripEn trip = trips.findById(s.getTripId()).orElse(null);
            if (trip == null || (driverRole(user) && !ownTrip(user, trip))) {
                continue;
            }
            for (TripStopEn stop : stops.findByTripIdOrderBySeq(trip.getId())) {
                if (stop.getKind() != StopKind.DELIVERY || !json.strings(stop.getShipmentIds()).contains(s.getId().toString())) {
                    continue;
                }
                JsonNode pod = stop.getPod() == null ? null : json.tree(stop.getPod());
                // Only the own shipments of the stop are named (other customers of the trip stay private).
                List<String> numbers = shipments.findByIdIn(json.uuids(stop.getShipmentIds())).stream()
                        .filter(x -> moderator(user) || carrierStaff(user) || party(user, x))
                        .map(ShipmentEn::getNumber).sorted().toList();
                result.add(new StopPhotos(stop.getId().toString(), trip.getNumber(), numbers, stop.getStatus().name(),
                        pod == null ? null : pod.path("signerName").asString(null),
                        pod == null ? null : pod.path("signedAt").asString(null),
                        store.list(List.of(stop.getId())).stream().map(this::view).toList()));
            }
        }
        result.sort(Comparator.comparing(StopPhotos::stopId));
        return result;
    }

    // ------------------------------------------------------------------------------------------------ retention

    /** A04: PoD photos are personal data of the receiver — deleted after {@code logistics.pod.retention}. */
    @Scheduled(cron = "0 30 3 * * *", zone = "Europe/Warsaw")
    @SchedulerLock(name = "logistic-pod-photo-retention", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void purgeExpired() {
        Instant before = clock.instant().minus(props.retention());
        int deleted = store.deleteOlderThan(before);
        if (deleted > 0) {
            log.info("PoD retention: {} photo(s) older than {} deleted", deleted, before);
        }
    }

    // ------------------------------------------------------------------------------------------------ access

    void requireAccess(TripEn trip, TripStopEn stop) {
        CurrentUser user = TenantContext.require();
        if (moderator(user) || carrierStaff(user)) {
            return;
        }
        if (driverRole(user) && ownTrip(user, trip)) {
            return;
        }
        boolean party = shipments.findByIdIn(json.uuids(stop.getShipmentIds())).stream().anyMatch(s -> party(user, s));
        if (!party) {
            throw denied();
        }
    }

    private static DomainException denied() {
        return new ForbiddenException("POD_ACCESS_DENIED", "Only the order parties, the carrier and the moderator see the PoD");
    }

    private static boolean moderator(CurrentUser user) {
        return user.roles().stream().anyMatch(MODERATOR_ROLES::contains);
    }

    private boolean carrierStaff(CurrentUser user) {
        return logistics.platformCarrierId().equals(user.companyId())
                && user.roles().stream().anyMatch(CARRIER_ROLES::contains);
    }

    private static boolean driverRole(CurrentUser user) {
        return user.hasRole("DRIVER");
    }

    private boolean ownTrip(CurrentUser user, TripEn trip) {
        return trip.getDriverId() != null && drivers.findByUserId(user.userId())
                .map(d -> d.getId().equals(trip.getDriverId())).orElse(false);
    }

    private static boolean party(CurrentUser user, ShipmentEn s) {
        UUID company = user.companyId();
        return company != null && (company.equals(s.getBuyerCompanyId()) || company.equals(s.getSellerCompanyId()));
    }

    /** The DRIVER profile of the caller: by user id, else (first use) by the verified e-mail. */
    private DriverEn driver(String email) {
        UUID userId = TenantContext.require().userId();
        return drivers.findByUserId(userId)
                .or(() -> email == null || email.isBlank() ? java.util.Optional.empty()
                        : drivers.findByCarrierCompanyIdAndEmailIgnoreCase(   // WS6-T3
                                logistics.platformCarrierId(), email.trim())
                                .filter(d -> d.getUserId() == null || userId.equals(d.getUserId())))
                .orElseThrow(() -> new DomainException("DRIVER_NOT_FOUND", HttpStatus.NOT_FOUND,
                        "No driver profile for this account"));
    }

    private PodPhoto view(PodPhotoStore.PhotoMeta m) {
        return new PodPhoto(m.id().toString(), m.stopId().toString(), m.seq(), m.contentType(), m.sizeBytes(),
                m.sha256(), m.createdAt() == null ? null : m.createdAt().toString(),
                "/api/v1/logistics/pod/photos/" + m.id());
    }

    private static byte[] bytes(MultipartFile part) {
        try {
            return part.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String fileName(String original) {
        if (original == null || original.isBlank()) {
            return null;
        }
        String name = original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
        return name.length() > 128 ? name.substring(name.length() - 128) : name;
    }
}
