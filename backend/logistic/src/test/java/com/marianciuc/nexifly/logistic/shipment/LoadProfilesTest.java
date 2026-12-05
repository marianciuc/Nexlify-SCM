package com.marianciuc.nexifly.logistic.shipment;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.ProductLoadProfileEn;
import com.marianciuc.nexifly.logistic.domain.repo.ProductLoadProfileRepository;
import com.marianciuc.nexifly.logistic.load.LoadLine;
import com.marianciuc.nexifly.logistic.load.PackagingLevel;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Order lines → load lines with the projected packaging profile (inventory {@code ProductLogisticsProfileChanged}). */
class LoadProfilesTest {

    final Json json = new Json(JsonMapper.builder().build());
    final ProductLoadProfileRepository repo = mock(ProductLoadProfileRepository.class);
    final LoadProfiles profiles = new LoadProfiles(repo, json);

    @Test
    void linesUseTheProductProfileAndRoundQuantitiesUp() {
        UUID product = UUID.randomUUID();
        ProductLoadProfileEn p = new ProductLoadProfileEn();
        p.setProductId(product);
        p.setPackaging(json.write(List.of(new PackagingLevel("UNIT", 1, null, 300, 200, 100, 2.5, true, 0, false, false),
                new PackagingLevel("PALLET", 100, "EUR", 1200, 800, 1200, 280, true, 2, false, false))));
        when(repo.findById(product)).thenReturn(Optional.of(p));
        when(repo.findById(any())).thenAnswer(inv -> product.equals(inv.getArgument(0)) ? Optional.of(p) : Optional.empty());

        List<LoadLine> lines = profiles.lines(json.tree(json.write(List.of(
                Map.of("productId", product.toString(), "offerId", "o-1", "qty", 7.2),
                Map.of("offerId", "o-2", "qty", 3),
                Map.of("productId", UUID.randomUUID().toString())))));

        assertThat(lines).hasSize(3);
        assertThat(lines.get(0).productKey()).isEqualTo(product.toString());
        assertThat(lines.get(0).qty()).isEqualTo(8);
        assertThat(lines.get(0).packaging()).extracting(PackagingLevel::level).containsExactly("UNIT", "PALLET");
        assertThat(lines.get(1).productKey()).as("offer id when the product is unknown").isEqualTo("o-2");
        assertThat(lines.get(1).packaging()).isEmpty();
        assertThat(lines.get(2).qty()).isZero();
        assertThat(lines.get(2).packaging()).as("no projected profile").isEmpty();
    }

    @Test
    void nonArrayOrMissingLinesGiveNothingAndNonUuidProductsHaveNoProfile() {
        assertThat(profiles.lines(null)).isEmpty();
        assertThat(profiles.lines(json.tree("{\"a\":1}"))).isEmpty();
        assertThat(profiles.packaging(null)).isEmpty();
        assertThat(profiles.packaging("SKU-1")).isEmpty();
        verifyNoInteractions(repo);
        profiles.packaging(UUID.randomUUID().toString());
        verify(repo).findById(any());
    }
}
