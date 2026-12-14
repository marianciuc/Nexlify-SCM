package com.marianciuc.nexifly.logistic.carrier;

import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CarrierScopeTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID PARTNER = UUID.fromString("00000000-0000-0000-0000-000000000030");
    final LogisticsProperties props = new LogisticsProperties(PLATFORM, null, null, null, null, null);

    @Test
    void factoriesPickTheKindFromThePlatformCarrier() {
        CarrierScope system = CarrierScope.platformSystem(props);
        assertThat(system.isPlatform()).isTrue();
        assertThat(system.actorId()).isNull();
        assertThat(system.actorEmail()).isEqualTo("system");
        assertThat(CarrierScope.ofCarrier(PLATFORM, props).kind()).isEqualTo(CarrierKind.PLATFORM);
        CarrierScope partner = CarrierScope.ofCarrier(PARTNER, props);
        assertThat(partner.kind()).isEqualTo(CarrierKind.PARTNER);
        assertThat(partner.owns(PARTNER)).isTrue();
        assertThat(partner.owns(PLATFORM)).isFalse();
    }

    @Test
    void requirePlatformRefusesAPartner() {
        assertThat(CarrierScope.platformSystem(props).requirePlatform().isPlatform()).isTrue();
        assertThatThrownBy(() -> CarrierScope.ofCarrier(PARTNER, props).requirePlatform())
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("FLEET_ACCESS_DENIED");
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                });
    }

    @Test
    void guardAnswersForeignAndMissingTheSame() {
        VehicleRepository repo = mock(VehicleRepository.class);
        VehicleEn foreign = new VehicleEn();
        foreign.setCarrierCompanyId(PARTNER);
        VehicleEn own = new VehicleEn();
        own.setCarrierCompanyId(PLATFORM);
        UUID foreignId = UUID.randomUUID();
        UUID ownId = UUID.randomUUID();
        when(repo.findById(foreignId)).thenReturn(Optional.of(foreign));
        when(repo.findById(ownId)).thenReturn(Optional.of(own));
        CarrierScope scope = CarrierScope.platformSystem(props);

        assertThat(CarrierGuard.load(repo, ownId, scope, VehicleEn::getCarrierCompanyId, "Vehicle")).isSameAs(own);
        DomainException missing = catchDomain(() -> CarrierGuard.load(repo, UUID.randomUUID(), scope, VehicleEn::getCarrierCompanyId, "Vehicle"));
        DomainException other = catchDomain(() -> CarrierGuard.load(repo, foreignId, scope, VehicleEn::getCarrierCompanyId, "Vehicle"));
        assertThat(other.getCode()).isEqualTo(missing.getCode()).isEqualTo("NOT_FOUND");
        assertThat(other.getMessage()).isEqualTo(missing.getMessage()).isEqualTo("Vehicle not found");
        assertThat(other.getHttpStatus()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private static DomainException catchDomain(Runnable r) {
        try {
            r.run();
        } catch (DomainException e) {
            return e;
        }
        throw new AssertionError("expected DomainException");
    }
}
