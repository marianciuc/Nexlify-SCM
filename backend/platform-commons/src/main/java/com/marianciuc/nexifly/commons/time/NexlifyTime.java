package com.marianciuc.nexifly.commons.time;

import java.time.ZoneId;

/** Business time zone. Inject {@link java.time.Clock} (bean from commons) instead of calling {@code now()}. */
public final class NexlifyTime {

    public static final String ZONE_ID = "Europe/Warsaw";
    public static final ZoneId ZONE = ZoneId.of(ZONE_ID);

    private NexlifyTime() {
    }
}
