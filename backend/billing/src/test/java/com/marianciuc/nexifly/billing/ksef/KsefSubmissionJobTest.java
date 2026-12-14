package com.marianciuc.nexifly.billing.ksef;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.Test;

/** The scheduled entry point: nothing with KSeF off, one processor run otherwise. */
class KsefSubmissionJobTest {

    private final KsefSubmissionProcessor processor = mock(KsefSubmissionProcessor.class);

    private static KsefProperties mode(String mode) {
        return new KsefProperties(mode, true, URI.create("https://api-test.ksef.mf.gov.pl/v2"),
                "https://qr-test.ksef.mf.gov.pl", "off".equals(mode) ? "" : java.util.Base64.getEncoder()
                .encodeToString(new java.security.SecureRandom().generateSeed(32)), Duration.ofSeconds(30), 20);
    }

    @Test
    void offDoesNothing() {
        new KsefSubmissionJob(processor, mode("off")).run();
        verifyNoInteractions(processor);
    }

    @Test
    void onRunsTheProcessorOnce() {
        when(processor.runOnce()).thenReturn(new KsefSubmissionProcessor.Run(1, 2));
        new KsefSubmissionJob(processor, mode("fake")).run();
        when(processor.runOnce()).thenReturn(KsefSubmissionProcessor.Run.NONE);
        new KsefSubmissionJob(processor, mode("fake")).run();
        verify(processor, org.mockito.Mockito.times(2)).runOnce();
    }
}
