package com.marianciuc.nexifly.notification.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.marianciuc.nexifly.notification.web.NotificationPreferences.ChannelSetting;
import org.junit.jupiter.api.Test;

class NotificationPreferencesTest {

    @Test
    void defaultsMatchTheFrontend() {
        NotificationPreferences d = NotificationPreferences.defaults();
        assertThat(d.categories()).containsOnlyKeys("orders", "invoices", "rfq", "risk", "platform");
        assertThat(d.categories().get("invoices").get("email")).isEqualTo(new ChannelSetting(true, true));
        assertThat(d.categories().get("platform").get("inApp").enabled()).isFalse();
        assertThat(d.sound()).isTrue();
        assertThat(d.dailyDigest()).isFalse();
    }

    @Test
    void lockedChannelsCannotBeSwitchedOffAndMissingOnesAreFilled() {
        NotificationPreferences input = new NotificationPreferences(Map.of(
                "risk", Map.of("email", new ChannelSetting(false, false)),
                "orders", Map.of("email", new ChannelSetting(false, null))), false, true);
        NotificationPreferences n = input.normalized();
        assertThat(n.categories().get("risk").get("email")).isEqualTo(new ChannelSetting(true, true));
        assertThat(n.categories().get("orders").get("email").enabled()).isFalse();
        assertThat(n.categories().get("rfq").get("inApp").enabled()).isTrue();
        assertThat(n.sound()).isFalse();
        assertThat(n.allows("risk", "email")).isTrue();
        assertThat(n.allows("orders", "email")).isFalse();
    }
}
