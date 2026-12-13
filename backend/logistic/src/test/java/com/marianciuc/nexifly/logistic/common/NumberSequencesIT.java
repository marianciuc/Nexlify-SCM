package com.marianciuc.nexifly.logistic.common;

import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.V9Db;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
class NumberSequencesIT {

    static final UUID PLATFORM_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID PARTNER_ID = UUID.fromString("00000000-0000-0000-0000-000000000030");
    static final CarrierScope PLATFORM = new CarrierScope(PLATFORM_ID, CarrierKind.PLATFORM, null, "system");
    static final CarrierScope PARTNER = new CarrierScope(PARTNER_ID, CarrierKind.PARTNER, null, "system");

    JdbcTemplate jdbc;
    NumberSequences sequences;
    CarrierNumbers numbers;

    @BeforeEach
    void db() {
        jdbc = V9Db.migrated(null);
        sequences = new NumberSequences(jdbc);
        numbers = new CarrierNumbers(sequences);
    }

    @Test
    @DisplayName("platformKeysUnchanged")
    void platformKeysUnchanged() {
        assertThat(sequences.next(PLATFORM, "TR", 420)).isEqualTo(421);
        assertThat(sequences.next(PLATFORM, "TR", 420)).isEqualTo(422);
        assertThat(jdbc.queryForList("SELECT seq_key FROM number_sequences", String.class)).containsExactly("TR");
        assertThat(numbers.tripNumber(PLATFORM)).isEqualTo("TR-0423");
        assertThat(numbers.shipmentNumber(PLATFORM, LocalDate.of(2026, 12, 8))).isEqualTo("DST/2026/12/0101");
    }

    @Test
    @DisplayName("partnerHasOwnCounterAndPrefix")
    void partnerHasOwnCounterAndPrefix() {
        assertThat(numbers.tripNumber(PARTNER)).isEqualTo("TW-0001");
        assertThat(numbers.tripNumber(PARTNER)).isEqualTo("TW-0002");
        assertThat(jdbc.queryForList("SELECT seq_key FROM number_sequences", String.class))
                .containsExactly("00000000-0000-0000-0000-000000000030:TW");
        assertThat(numbers.shipmentNumber(PARTNER, LocalDate.of(2026, 12, 8))).isEqualTo("DW/2026/12/0001");
        assertThat(jdbc.queryForList("SELECT seq_key FROM number_sequences ORDER BY 1", String.class))
                .contains("00000000-0000-0000-0000-000000000030:DW/2026/12");
        // the platform counter is independent of the partner's
        assertThat(numbers.tripNumber(PLATFORM)).isEqualTo("TR-0421");
        assertThat(CarrierNumbers.shipmentPrefix(PARTNER)).isEqualTo("DW");
        assertThat(CarrierNumbers.tripPrefix(PLATFORM)).isEqualTo("TR");
    }

    @Test
    @DisplayName("ssccAndSealGlobal")
    void ssccAndSealGlobal() {
        assertThat(sequences.nextGlobal("sscc", 1000)).isEqualTo(1001);
        assertThat(sequences.nextGlobal("sscc", 1000)).isEqualTo(1002);
        assertThat(jdbc.queryForList("SELECT seq_key FROM number_sequences", String.class)).containsExactly("sscc");
        assertThat(sequences.nextGlobal("seal", 4_402_000)).isEqualTo(4_402_001);
    }
}
