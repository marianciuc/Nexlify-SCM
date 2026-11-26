package com.marianciuc.nexifly.notification.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Frontend {@code account/types.ts:NotificationPreferences}. */
public record NotificationPreferences(
        Map<String, Map<String, ChannelSetting>> categories,
        boolean sound,
        boolean dailyDigest) {

    public static final List<String> CATEGORIES = List.of("orders", "invoices", "rfq", "risk", "platform");
    public static final List<String> CHANNELS = List.of("inApp", "email");

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChannelSetting(boolean enabled, Boolean locked) {
        public boolean locks() {
            return Boolean.TRUE.equals(locked);
        }
    }

    /** Same as the frontend {@code INITIAL_PREFERENCES}; locked = transactional e-mails (82 SCR-015). */
    public static NotificationPreferences defaults() {
        Map<String, Map<String, ChannelSetting>> c = new LinkedHashMap<>();
        c.put("orders", channels(on(), on()));
        c.put("invoices", channels(on(), locked()));
        c.put("rfq", channels(on(), off()));
        c.put("risk", channels(on(), locked()));
        c.put("platform", channels(off(), off()));
        return new NotificationPreferences(c, true, false);
    }

    /**
     * Fills missing categories/channels from the defaults and forces locked channels on: a client cannot switch
     * off transactional messages or unlock them.
     */
    public NotificationPreferences normalized() {
        NotificationPreferences d = defaults();
        Map<String, Map<String, ChannelSetting>> out = new LinkedHashMap<>();
        for (String category : CATEGORIES) {
            Map<String, ChannelSetting> given = categories == null ? null : categories.get(category);
            Map<String, ChannelSetting> merged = new LinkedHashMap<>();
            for (String channel : CHANNELS) {
                ChannelSetting def = d.categories().get(category).get(channel);
                ChannelSetting value = given == null ? null : given.get(channel);
                if (def.locks()) {
                    merged.put(channel, locked());
                } else {
                    merged.put(channel, new ChannelSetting(value == null ? def.enabled() : value.enabled(), null));
                }
            }
            out.put(category, merged);
        }
        return new NotificationPreferences(out, sound, dailyDigest);
    }

    public boolean allows(String category, String channel) {
        Map<String, ChannelSetting> byChannel = categories == null ? null : categories.get(category);
        ChannelSetting s = byChannel == null ? null : byChannel.get(channel);
        if (s == null) {
            Map<String, ChannelSetting> def = defaults().categories().get(category);
            ChannelSetting d = def == null ? null : def.get(channel);
            return d == null || d.enabled();
        }
        return s.enabled() || s.locks();
    }

    private static Map<String, ChannelSetting> channels(ChannelSetting inApp, ChannelSetting email) {
        Map<String, ChannelSetting> m = new LinkedHashMap<>();
        m.put("inApp", inApp);
        m.put("email", email);
        return m;
    }

    private static ChannelSetting on() {
        return new ChannelSetting(true, null);
    }

    private static ChannelSetting off() {
        return new ChannelSetting(false, null);
    }

    private static ChannelSetting locked() {
        return new ChannelSetting(true, true);
    }
}
