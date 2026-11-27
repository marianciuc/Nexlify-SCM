package com.marianciuc.nexifly.logistic.crew;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registered here (not in {@code config.LogisticsConfig}) so that {@code config} does not depend on {@code crew}. */
@Configuration
@EnableConfigurationProperties(CrewRatesProperties.class)
public class CrewRatesConfig {
}
