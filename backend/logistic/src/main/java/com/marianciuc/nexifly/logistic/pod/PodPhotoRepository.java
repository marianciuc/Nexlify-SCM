package com.marianciuc.nexifly.logistic.pod;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Spring Data access to {@code proof_of_delivery_photos}; metadata queries never load the bytes. */
public interface PodPhotoRepository extends JpaRepository<PodPhotoEn, UUID> {

    @Query("select new com.marianciuc.nexifly.logistic.pod.PodPhotoStore$PhotoMeta(p.id, p.stopId, p.seq, "
            + "p.contentType, p.sizeBytes, p.sha256, p.createdAt) from PodPhotoEn p where p.stopId in ?1 "
            + "order by p.stopId, p.seq")
    List<PodPhotoStore.PhotoMeta> metaOfStops(Collection<UUID> stopIds);

    @Query("select new com.marianciuc.nexifly.logistic.pod.PodPhotoStore$PhotoMeta(p.id, p.stopId, p.seq, "
            + "p.contentType, p.sizeBytes, p.sha256, p.createdAt) from PodPhotoEn p where p.id = ?1")
    Optional<PodPhotoStore.PhotoMeta> meta(UUID id);

    @Query("select coalesce(max(p.seq), 0) from PodPhotoEn p where p.stopId = ?1")
    int maxSeq(UUID stopId);

    long countByStopId(UUID stopId);

    Optional<PodPhotoEn> findByStopIdAndSha256(UUID stopId, String sha256);

    @Modifying
    @Query("delete from PodPhotoEn p where p.createdAt < ?1")
    int deleteOlderThan(Instant before);
}
