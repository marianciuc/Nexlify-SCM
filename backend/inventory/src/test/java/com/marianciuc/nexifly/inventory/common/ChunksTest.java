package com.marianciuc.nexifly.inventory.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class ChunksTest {

    @Test
    void splitsIntoChunksOfAtMostTheSizeKeepingOrder() {
        List<Integer> items = IntStream.range(0, 2500).boxed().toList();
        List<List<Integer>> chunks = Chunks.of(items);
        assertThat(chunks).hasSize(3);
        assertThat(chunks.stream().mapToInt(List::size)).containsExactly(1000, 1000, 500);
        assertThat(chunks.stream().flatMap(List::stream).toList()).isEqualTo(items);
        assertThat(Chunks.of(List.of(), 10)).isEmpty();
        assertThat(Chunks.IN_LIMIT).isLessThan(32767);
    }
}
