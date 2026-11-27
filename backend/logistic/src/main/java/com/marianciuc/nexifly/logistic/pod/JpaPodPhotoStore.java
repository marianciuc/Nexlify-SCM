package com.marianciuc.nexifly.logistic.pod;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** {@link PodPhotoStore} on PostgreSQL ({@code proof_of_delivery_photos.content bytea}). */
@Component
public class JpaPodPhotoStore implements PodPhotoStore {

    private final PodPhotoRepository photos;
    private final Clock clock;

    public JpaPodPhotoStore(PodPhotoRepository photos, Clock clock) {
        this.photos = photos;
        this.clock = clock;
    }

    @Override
    @Transactional
    public PhotoMeta save(UUID tripId, UUID stopId, String contentType, String fileName, byte[] content,
                          UUID uploadedBy) {
        String sha = sha256(content);
        Optional<PodPhotoEn> same = photos.findByStopIdAndSha256(stopId, sha);
        if (same.isPresent()) {
            return meta(same.get());
        }
        PodPhotoEn p = new PodPhotoEn();
        p.setId(UUID.randomUUID());
        p.setStopId(stopId);
        p.setTripId(tripId);
        p.setSeq(photos.maxSeq(stopId) + 1);
        p.setContentType(contentType);
        p.setSizeBytes(content.length);
        p.setSha256(sha);
        p.setFileName(fileName);
        p.setContent(content);
        p.setUploadedBy(uploadedBy);
        p.setCreatedAt(clock.instant());
        photos.saveAndFlush(p);
        return meta(p);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PhotoMeta> list(Collection<UUID> stopIds) {
        return stopIds.isEmpty() ? List.of() : photos.metaOfStops(stopIds);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PhotoMeta> meta(UUID photoId) {
        return photos.meta(photoId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Photo> load(UUID photoId) {
        return photos.findById(photoId).map(p -> new Photo(meta(p), p.getContent()));
    }

    @Override
    @Transactional(readOnly = true)
    public int count(UUID stopId) {
        return (int) photos.countByStopId(stopId);
    }

    @Override
    @Transactional
    public int deleteOlderThan(Instant before) {
        return photos.deleteOlderThan(before);
    }

    private static PhotoMeta meta(PodPhotoEn p) {
        return new PhotoMeta(p.getId(), p.getStopId(), p.getSeq(), p.getContentType(), p.getSizeBytes(), p.getSha256(),
                p.getCreatedAt());
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
