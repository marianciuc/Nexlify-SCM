package com.marianciuc.nexifly.billing.ksef;

import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Schema;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Compiles the bundled FA(3) schema when the application starts: the first issue is then not slowed by the
 * compilation, and a broken schema bundle fails the start instead of every issue.
 */
@Slf4j
@Component
public class Fa3SchemaWarmup {

    @PostConstruct
    void compile() {
        long start = System.nanoTime();
        Fa3Schema.warmUp();
        log.info("FA(3) schema compiled in {} ms", (System.nanoTime() - start) / 1_000_000);
    }
}
