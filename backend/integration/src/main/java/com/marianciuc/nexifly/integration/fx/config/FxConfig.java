package com.marianciuc.nexifly.integration.fx.config;

import java.time.Clock;

import com.marianciuc.nexifly.integration.fx.FxProperties;
import com.marianciuc.nexifly.integration.fx.FxRateCache;
import com.marianciuc.nexifly.integration.fx.FxRateRepository;
import com.marianciuc.nexifly.integration.fx.FxRateService;
import com.marianciuc.nexifly.integration.fx.FxRateSource;
import com.marianciuc.nexifly.integration.fx.JpaFxRateCache;
import com.marianciuc.nexifly.integration.fx.MockFxRateSource;
import com.marianciuc.nexifly.integration.fx.NbpFxRateSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/** Wiring of the NBP exchange-rate source (MOCK by default, LIVE with {@code nexlify.integration.fx.mode=LIVE}). */
@Configuration
public class FxConfig {

    private static final Logger log = LoggerFactory.getLogger(FxConfig.class);

    @Bean
    FxRateSource fxRateSource(FxProperties props, JsonMapper json) {
        log.info("FX rates: mode {}{}", props.mode(), props.live() ? " (" + props.baseUrl() + ")" : "");
        return props.live() ? new NbpFxRateSource(props.baseUrl(), props.timeout(), json) : new MockFxRateSource();
    }

    @Bean
    FxRateService fxRateService(FxRateSource source, FxRateRepository repo, Clock clock, FxProperties props) {
        FxRateCache cache = new JpaFxRateCache(repo, clock);
        return new FxRateService(source, cache, clock, props.maxLookbackDays());
    }
}
