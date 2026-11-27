package com.marianciuc.nexifly.logistic.pod;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Storage port of PoD photos. The vault keeps PoD in the database (note 10 §8); {@link JpaPodPhotoStore} stores the
 * bytes in PostgreSQL ({@code bytea}, size-limited by {@link PodPhotoProperties}). An object-store adapter (S3 / MinIO:
 * key {@code pod/<tripId>/<stopId>/<photoId>}) can implement the same port when the volume grows — the API and the
 * access rules stay in {@link PodPhotoService}.
 */
public interface PodPhotoStore {

    record PhotoMeta(UUID id, UUID stopId, int seq, String contentType, int sizeBytes, String sha256,
                     Instant createdAt) {
    }

    record Photo(PhotoMeta meta, byte[] content) {
    }

    /** Stores a validated photo; the same bytes uploaded twice for one stop return the existing photo (retries). */
    PhotoMeta save(UUID tripId, UUID stopId, String contentType, String fileName, byte[] content, UUID uploadedBy);

    List<PhotoMeta> list(Collection<UUID> stopIds);

    Optional<PhotoMeta> meta(UUID photoId);

    Optional<Photo> load(UUID photoId);

    int count(UUID stopId);

    /** Retention (A04): deletes photos older than {@code before}; returns how many. */
    int deleteOlderThan(Instant before);
}
