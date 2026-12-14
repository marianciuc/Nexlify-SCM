package com.marianciuc.nexifly.integration.registry;

import java.io.Serializable;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** {@code registry_cache}: FOUND / NOT_FOUND answers per registry and key, 24 h (note 24 §5.5). */
@Entity
@Table(name = "registry_cache")
@IdClass(RegistryCacheEn.Key.class)
@Getter
@Setter
public class RegistryCacheEn {

    @Id
    private String registry;
    @Id
    @Column(name = "cache_key")
    private String cacheKey;
    private String status;
    private String mode;
    private String record;
    @Column(name = "fetched_at")
    private Instant fetchedAt;

    @lombok.Data
    @lombok.NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class Key implements Serializable {
        private String registry;
        private String cacheKey;
    }
}
