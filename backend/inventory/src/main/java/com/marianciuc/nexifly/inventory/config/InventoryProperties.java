package com.marianciuc.nexifly.inventory.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "inventory")
public record InventoryProperties(Topics topics, Reservation reservation, Integer provisionalTtlDays,
                                  String integrationUrl) {

    public InventoryProperties {
        topics = topics == null ? new Topics(null, null) : topics;
        reservation = reservation == null ? new Reservation(null) : reservation;
        provisionalTtlDays = provisionalTtlDays == null ? 30 : provisionalTtlDays;
        integrationUrl = integrationUrl == null || integrationUrl.isBlank() ? "http://localhost:8089" : integrationUrl;
    }

    public record Topics(String commands, String events) {
        public Topics {
            commands = commands == null ? "inventory-commands" : commands;
            events = events == null ? "inventory-events" : events;
        }
    }

    public record Reservation(Duration defaultTtl) {
        public Reservation {
            defaultTtl = defaultTtl == null ? Duration.ofHours(49) : defaultTtl;
        }
    }
}
