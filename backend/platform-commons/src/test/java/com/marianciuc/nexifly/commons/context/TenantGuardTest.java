package com.marianciuc.nexifly.commons.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

class TenantGuardTest {

    private final TenantGuard guard = new TenantGuard();
    private final UUID myCompany = UUID.randomUUID();

    record Doc(UUID owner) {
    }

    private void signIn(UUID company, String... caps) {
        CurrentUser user = new CurrentUser(UUID.randomUUID(), company, Set.of("PURCHASER"), Set.of(caps));
        SecurityContextHolder.getContext().setAuthentication(new GatewayAuthenticationToken(user, List.of()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void sameTenantPasses() {
        signIn(myCompany);
        assertThatCode(() -> guard.requireSameTenant(myCompany)).doesNotThrowAnyException();
        assertThat(guard.requireOwned(Optional.of(new Doc(myCompany)), Doc::owner).owner()).isEqualTo(myCompany);
    }

    @Test
    void foreignTenantIsNotFoundNotForbidden() {
        signIn(myCompany);
        assertThatThrownBy(() -> guard.requireSameTenant(UUID.randomUUID()))
                .isInstanceOf(NotFoundException.class)
                .satisfies(e -> assertThat(((NotFoundException) e).getHttpStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> guard.requireOwned(Optional.of(new Doc(UUID.randomUUID())), Doc::owner))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void missingResourceAndAnonymousCallerAreNotFound() {
        signIn(myCompany);
        assertThatThrownBy(() -> guard.requireOwned(Optional.<Doc>empty(), Doc::owner))
                .isInstanceOf(NotFoundException.class);
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> guard.requireSameTenant(myCompany)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void eitherSideOfTwoSidedResource() {
        signIn(myCompany);
        record Order(UUID buyer, UUID seller) {
        }
        UUID other = UUID.randomUUID();
        assertThatCode(() -> guard.requireEitherSide(Optional.of(new Order(other, myCompany)), Order::buyer, Order::seller))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.requireEitherSide(Optional.of(new Order(other, other)), Order::buyer, Order::seller))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void capabilityCheckIsForbidden() {
        signIn(myCompany, "BUY");
        assertThatCode(() -> guard.requireCapability("BUY")).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.requireCapability("SELL")).isInstanceOf(ForbiddenException.class);
    }
}
