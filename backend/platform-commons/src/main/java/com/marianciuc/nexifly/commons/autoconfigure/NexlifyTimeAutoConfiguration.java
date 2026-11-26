package com.marianciuc.nexifly.commons.autoconfigure;

import java.time.Clock;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** {@link Clock} in Europe/Warsaw; tests replace it with {@code Clock.fixed(...)}. */
@AutoConfiguration
public class NexlifyTimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public Clock clock() {
        return Clock.system(NexlifyTime.ZONE);
    }
}
