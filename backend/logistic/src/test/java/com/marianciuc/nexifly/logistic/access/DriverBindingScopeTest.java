package com.marianciuc.nexifly.logistic.access;

import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The e-mail binding exists on the platform scope only (WS-6 §5.7), even if a caller got past the resolver. */
class DriverBindingScopeTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID PARTNER = UUID.randomUUID();
    final DriverRepository drivers = mock(DriverRepository.class);
    final DriverBinding binding = new DriverBinding(drivers);

    private DriverEn unbound(UUID carrier) {
        DriverEn d = new DriverEn();
        d.setId(UUID.randomUUID());
        d.setCarrierCompanyId(carrier);
        d.setStatus(DriverStatus.INVITED);
        return d;
    }

    @Test
    void partnerScopeNeverBindsByEmail() {
        DriverEn profile = unbound(PARTNER);
        UUID user = UUID.randomUUID();
        when(drivers.findByUserId(user)).thenReturn(Optional.empty());
        when(drivers.findByCarrierCompanyIdAndEmailIgnoreCase(PARTNER, "a@mega.test")).thenReturn(Optional.of(profile));
        CarrierScope partner = new CarrierScope(PARTNER, CarrierKind.PARTNER, user, "a@mega.test");
        assertThatThrownBy(() -> binding.resolve(partner, user, "a@mega.test")).isInstanceOf(DomainException.class)
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("DRIVER_NOT_FOUND"));
        assertThat(profile.getUserId()).isNull();
        assertThat(profile.getStatus()).isEqualTo(DriverStatus.INVITED);
    }

    @Test
    void platformScopeBindsItsOwnUnboundProfile() {
        DriverEn profile = unbound(PLATFORM);
        UUID user = UUID.randomUUID();
        when(drivers.findByUserId(user)).thenReturn(Optional.empty());
        when(drivers.findByCarrierCompanyIdAndEmailIgnoreCase(PLATFORM, "p@nexlify.test")).thenReturn(Optional.of(profile));
        CarrierScope platform = new CarrierScope(PLATFORM, CarrierKind.PLATFORM, user, "p@nexlify.test");
        assertThat(binding.resolve(platform, user, "p@nexlify.test")).isSameAs(profile);
        assertThat(profile.getUserId()).isEqualTo(user);
    }
}
