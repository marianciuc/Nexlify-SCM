package com.marianciuc.nexifly.logistic.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Every {@code events.publish("X", ...)} site of logistic must stamp {@code carrierCompanyId} into its payload
 * (WS-6 §5.10): without it the envelope tenant silently falls back to the platform. Source scan: the number of
 * carrier stamps in a file must cover its publish sites.
 */
class EventPublishSitesCarrierTest {

    static final Path MAIN = Path.of("src/main/java/com/marianciuc/nexifly/logistic");
    static final Pattern PUBLISH = Pattern.compile("events\\.publish\\(");
    static final Pattern STAMP = Pattern.compile("put\\(\"carrierCompanyId\"");

    @Test
    void everyPublishSiteStampsTheCarrier() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN)) {
            List<Path> java = files.filter(f -> f.toString().endsWith(".java")).toList();
            int sites = 0;
            for (Path f : java) {
                String src = Files.readString(f);
                int publish = count(PUBLISH, src);
                sites += publish;
                assertThat(count(STAMP, src)).as("carrier stamps in " + f.getFileName())
                        .isGreaterThanOrEqualTo(publish);
            }
            assertThat(sites).as("publish sites found").isGreaterThanOrEqualTo(6);
        }
    }

    private static int count(Pattern p, String s) {
        Matcher m = p.matcher(s);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }
}
