package com.marianciuc.nexifly.integration.registry.adapter;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.registry.RegistryName;

/** Picks MOCK or LIVE per registry ({@code integration.registries.mode} + {@code live-registries}). */
public class RegistryTransports {

    private final IntegrationProperties.Registries cfg;
    private final RegistryTransport mock;
    private final RegistryTransport live;

    public RegistryTransports(IntegrationProperties.Registries cfg, RegistryTransport mock, RegistryTransport live) {
        this.cfg = cfg;
        this.mock = mock;
        this.live = live;
    }

    public boolean isLive(RegistryName registry) {
        return cfg.live() && live != null && cfg.liveRegistries().contains(registry.name());
    }

    public String mode(RegistryName registry) {
        return isLive(registry) ? "LIVE" : "MOCK";
    }

    public RegistryTransport.Reply get(RegistryName registry, String pathAndQuery) {
        return (isLive(registry) ? live : mock).get(registry, pathAndQuery);
    }
}
