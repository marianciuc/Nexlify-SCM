package com.marianciuc.nexifly.logistic.carrier;

import java.util.UUID;
import java.util.function.Function;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * The only way to read a carrier-owned row by its primary key: a missing row and a row of another carrier answer the
 * same {@code NOT_FOUND} (the message names the kind, never the key; same body as {@code LogisticsErrors.notFound},
 * built here because slice {@code common} already depends on {@code carrier}).
 */
public final class CarrierGuard {

    private CarrierGuard() {
    }

    public static <T> T load(JpaRepository<T, UUID> repo, UUID id, CarrierScope scope,
                             Function<T, UUID> carrierOf, String what) {
        return repo.findById(id)
                .filter(row -> scope.owns(carrierOf.apply(row)))
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", what + " not found"));
    }
}
