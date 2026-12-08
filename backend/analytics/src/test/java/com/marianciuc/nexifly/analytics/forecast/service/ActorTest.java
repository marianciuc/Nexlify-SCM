package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken;

class ActorTest {

    static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-0000000000c1");

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    static void login(String email) {
        SecurityContextHolder.getContext().setAuthentication(new GatewayAuthenticationToken(
                new CurrentUser(USER, COMPANY, Set.of("OWNER"), Set.of("SELL"), email), List.of()));
    }

    @Test
    void currentTakesIdAndEmailOfTheCaller() {
        login("anna@firma.pl");
        assertThat(Actor.current()).isEqualTo(new Actor(USER, "anna@firma.pl"));
    }

    @Test
    void callerWithoutEmailIsRecordedByUserId() {
        login(null);
        assertThat(Actor.current().email()).isEqualTo("user:" + USER);
        login(" ");
        assertThat(Actor.current().email()).isEqualTo("user:" + USER);
    }

    @Test
    void systemAndNoCaller() {
        assertThat(Actor.SYSTEM).isEqualTo(new Actor(null, "system"));
        assertThatThrownBy(Actor::current).isInstanceOf(DomainException.class);
    }

    @Test
    void limitedTriggers() {
        assertThat(RunTrigger.MANUAL.limited()).isTrue();
        assertThat(RunTrigger.SETTINGS.limited()).isTrue();
        assertThat(RunTrigger.NIGHTLY.limited()).isFalse();
        assertThat(RunTrigger.PRODUCT.limited()).isFalse();
    }

    @Test
    void salesSdOfShortAndFlatSeries() {
        assertThat(ForecastCalculator.salesSd(new double[] {5})).isZero();
        assertThat(ForecastCalculator.salesSd(new double[] {2, 4})).isEqualTo(Math.sqrt(2));
    }
}
