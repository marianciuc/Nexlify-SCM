package com.marianciuc.nexifly.integration.importing;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.connection.MappingStore;
import com.marianciuc.nexifly.integration.domain.DomainGateway;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Configuration
public class ImportConfig {

    @Bean
    public ImportProcessor importProcessor(ImportJobRepository jobs, ImportRowRepository rows,
                                           ExternalRefRepository refs, ConnectionRepository connections,
                                           MappingStore mappings, DomainGateway gateway, IntegrationEvents events,
                                           PlatformTransactionManager txManager, Clock clock, JsonMapper json,
                                           IntegrationProperties props) {
        return new ImportProcessor(jobs, rows, refs, connections, mappings, gateway, events,
                new TransactionTemplate(txManager), clock, json, props.importing(), Sleeper.REAL);
    }
}
