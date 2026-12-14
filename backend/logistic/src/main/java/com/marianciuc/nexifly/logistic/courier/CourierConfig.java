package com.marianciuc.nexifly.logistic.courier;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import com.marianciuc.nexifly.logistic.courier.fake.FakeCarrier;
import com.marianciuc.nexifly.logistic.courier.inpost.InPostShipXCarrier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Wiring of the carriers (WS-7): the Fake always, InPost ShipX only when its token and organization id are set. */
@Configuration
@EnableConfigurationProperties(CourierProperties.class)
public class CourierConfig {

    private static final Logger log = LoggerFactory.getLogger(CourierConfig.class);

    @Bean
    FakeCarrier fakeCarrier(JdbcTemplate jdbc, Clock clock, CourierProperties props) {
        return new FakeCarrier(jdbc, clock, props.fake().confirmDelay());
    }

    @Bean
    CarrierRegistry carrierRegistry(FakeCarrier fake, CourierProperties props) {
        List<CarrierPort> all = new ArrayList<>();
        all.add(fake);
        CarrierPort active = fake;
        if (props.inpost().configured()) {
            InPostShipXCarrier inpost = new InPostShipXCarrier(props.inpost());
            all.add(inpost);
            active = inpost;
        }
        log.info("Courier carriers: active {} ({})", active.code(), props.inpost());
        return new CarrierRegistry(all, active);
    }
}
