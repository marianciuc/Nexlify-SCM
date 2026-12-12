package com.marianciuc.nexifly.logistic.access;

import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import org.springframework.http.HttpStatus;

/**
 * Which {@code drivers} profile a driver-app caller is (WS-6 §5.7): the one bound to the caller's {@code user_id}, and only
 * when it belongs to the caller's own carrier and is not {@code INACTIVE}. Only the platform path (scope = platform
 * carrier) may bind an unbound profile on first use by the verified e-mail, and then only a profile of that same carrier -
 * a partner driver is never bound by e-mail. Every other case is the same 404 {@code DRIVER_NOT_FOUND}.
 */
public final class DriverBinding {

    private final DriverRepository drivers;

    public DriverBinding(DriverRepository drivers) {
        this.drivers = drivers;
    }

    /** Must run inside a transaction when a first-use binding can happen (the bound profile is a managed entity). */
    public DriverEn resolve(CarrierScope scope, UUID userId, String email) {
        Optional<DriverEn> byUser = drivers.findByUserId(userId);
        if (byUser.isPresent()) {
            DriverEn d = byUser.get();
            if (scope.owns(d.getCarrierCompanyId()) && d.getStatus() != DriverStatus.INACTIVE) {
                return d;
            }
            throw notFound();
        }
        if (scope.isPlatform() && email != null && !email.isBlank()) {
            Optional<DriverEn> byEmail = drivers.findByCarrierCompanyIdAndEmailIgnoreCase(scope.carrierId(), email.trim());
            if (byEmail.isPresent() && byEmail.get().getUserId() == null
                    && byEmail.get().getStatus() != DriverStatus.INACTIVE) {
                DriverEn d = byEmail.get();
                d.setUserId(userId);
                d.setStatus(DriverStatus.ACTIVE);
                return d;
            }
        }
        throw notFound();
    }

    private static DomainException notFound() {
        return new DomainException("DRIVER_NOT_FOUND", HttpStatus.NOT_FOUND, "No driver profile for this account");
    }
}
