package com.marianciuc.nexifly.integration.registry;

import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import com.marianciuc.nexifly.integration.registry.adapter.Bir1RegonTransport;
import com.marianciuc.nexifly.integration.registry.adapter.LiveRegistryTransport;
import com.marianciuc.nexifly.integration.registry.adapter.MockRegistryTransport;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryAdapters;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransports;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Wiring of the KYB registry ACL (ports → adapters → MOCK/LIVE transport). */
@Configuration
public class RegistryConfig {

    private static final Logger log = LoggerFactory.getLogger(RegistryConfig.class);
    /** GUS ends a BIR1 session after 60 min without calls; renew a little earlier. */
    private static final java.time.Duration BIR1_SESSION_TTL = java.time.Duration.ofMinutes(50);

    @Bean(destroyMethod = "shutdownNow")
    ExecutorService registryExecutor() {
        return Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("registry-", 0).factory());
    }

    @Bean
    RegistryTransports registryTransports(IntegrationProperties props, JsonMapper json, Clock clock) {
        IntegrationProperties.Registries cfg = props.registries();
        MockRegistryTransport mock = new MockRegistryTransport(json, clock, cfg.mockFixturesDir());
        Bir1RegonTransport bir1 = cfg.live() && cfg.regonLive()
                ? new Bir1RegonTransport(cfg.liveUrls().get("REGON"), cfg.regonKey(), cfg.timeout(), BIR1_SESSION_TTL,
                        clock, json)
                : null;
        LiveRegistryTransport live = cfg.live() ? new LiveRegistryTransport(cfg.liveUrls(), cfg.timeout(), bir1) : null;
        log.info("KYB registries: mode {}{}", cfg.mode(), cfg.live() ? " (live: " + cfg.liveRegistries() + ")" : "");
        return new RegistryTransports(cfg, mock, live);
    }

    @Bean
    RegistryCheckRunner registryCheckRunner(RegistryTransports transports, RegistryCacheRepository cacheRepo,
                                            IntegrationProperties props, JsonMapper json, Clock clock,
                                            ExecutorService registryExecutor) {
        IntegrationProperties.Registries cfg = props.registries();
        return new RegistryCheckRunner(
                new RegistryAdapters.WhiteListAdapter(transports, json, clock),
                new RegistryAdapters.RegonAdapter(transports, json, clock),
                new RegistryAdapters.KrsAdapter(transports, json, clock),
                new RegistryAdapters.CeidgAdapter(transports, json, clock),
                new RegistryAdapters.ViesAdapter(transports, json, clock),
                transports, new JpaRegistryCache(cacheRepo, json, clock, cfg.cacheTtl()), registryExecutor,
                cfg.timeout(), clock);
    }

    @Bean
    RegistryCheckService registryCheckService(RegistryCheckRepository checks, RegistryCheckRunner runner,
                                              IntegrationEvents events, TransactionTemplate tx, JsonMapper json,
                                              Clock clock, ExecutorService registryExecutor) {
        return new RegistryCheckService(checks, runner, events, tx, json, clock, registryExecutor);
    }

    @Bean
    RegistryCheckSweeper registryCheckSweeper(RegistryCheckService service, IntegrationProperties props) {
        return new RegistryCheckSweeper(service, props.registries());
    }
}
