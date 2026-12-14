package com.marianciuc.nexifly.billing.common;

import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

/**
 * Entities whose id is assigned in code (UUIDs). Without this, Spring Data treats a non-null id as "existing" and
 * {@code save()} does a {@code merge()} that returns a different managed copy — later changes to the original
 * object would silently be lost. New instances are persisted; loaded/persisted ones are merged as usual.
 */
@MappedSuperclass
public abstract class AssignedIdEntity<ID> implements Persistable<ID> {

    @Transient
    private boolean fresh = true;

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        fresh = false;
    }
}
