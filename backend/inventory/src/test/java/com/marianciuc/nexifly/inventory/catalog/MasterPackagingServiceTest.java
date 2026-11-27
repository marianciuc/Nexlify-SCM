package com.marianciuc.nexifly.inventory.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.MasterPackagingService.Packaging;
import com.marianciuc.nexifly.inventory.catalog.MasterPackagingService.SavePackagingInput;

/** Vault note 33 §3: packaging levels of the master product, validation and the logistics profile payload. */
class MasterPackagingServiceTest {

    static ProductPackaging row(String level, int units, String gross, String dims) {
        ProductPackaging p = new ProductPackaging();
        p.setLevel(level);
        p.setUnitsPerLevel(units);
        p.setGrossWeightKg(new BigDecimal(gross));
        p.setDimensionsMm(dims);
        return p;
    }

    @Test
    void validation() {
        Packaging ok = MasterPackagingService.validate(new SavePackagingInput(6, 40, "2,45", " 500 × 100 × 100 ", null));
        assertThat(ok.unitsPerCarton()).isEqualTo(6);
        assertThat(ok.grossWeightKg()).isEqualByComparingTo("2.450");
        assertThat(ok.dimensionsMm()).isEqualTo("500 × 100 × 100");
        for (SavePackagingInput bad : List.of(new SavePackagingInput(0, 40, "1", "", null),
                new SavePackagingInput(6, 0, "1", "", null), new SavePackagingInput(6, 40, "-1", "", null),
                new SavePackagingInput(6, 40, "abc", "", null), new SavePackagingInput(null, 40, "1", "", null),
                new SavePackagingInput(6, 40, "1", "x".repeat(65), null))) {
            assertThatThrownBy(() -> MasterPackagingService.validate(bad))
                    .isInstanceOf(ValidationException.class).hasFieldOrPropertyWithValue("code", "PACKAGING_INVALID");
        }
        assertThatThrownBy(() -> MasterPackagingService.validate(null)).isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("Effective packaging = CARTON level + cartons per PALLET; none without a CARTON row")
    void effective() {
        assertThat(MasterPackagingService.effective(List.of(row("UNIT", 1, "0.4", "")))).isEmpty();
        Packaging p = MasterPackagingService.effective(List.of(row("UNIT", 1, "0.4", ""),
                row("CARTON", 6, "2.45", "500x100x100"), row("PALLET", 40, "98", ""))).orElseThrow();
        assertThat(p.sameAs(new Packaging(6, 40, new BigDecimal("2.450"), "500x100x100"))).isTrue();
        assertThat(p.sameAs(new Packaging(6, 41, new BigDecimal("2.45"), "500x100x100"))).isFalse();
        assertThat(p.sameAs(null)).isFalse();
        assertThat(MasterPackagingService.effective(List.of(row("CARTON", 3, "1", "")))
                .orElseThrow().cartonsPerPallet()).isEqualTo(1);
    }

    @Test
    @DisplayName("ProductLogisticsProfileChanged payload keeps the note 06 §4.3 shape (CARTON + EUR PALLET)")
    @SuppressWarnings("unchecked")
    void logisticsProfile() {
        Offer offer = new Offer();
        offer.setId(UUID.randomUUID());
        offer.setMasterProductId(UUID.randomUUID());
        offer.setSellerCompanyId(UUID.randomUUID());
        offer.setMoq(12);
        offer.setMultiple(6);
        Map<String, Object> payload = MasterPackagingService.logisticsProfile(offer,
                new Packaging(6, 40, new BigDecimal("2.450"), "500 × 100 × 120"));
        assertThat(payload.get("productId")).isEqualTo(offer.getId().toString());
        assertThat(payload.get("masterProductId")).isEqualTo(offer.getMasterProductId().toString());
        List<Map<String, Object>> levels = (List<Map<String, Object>>) payload.get("packaging");
        assertThat(levels.get(0)).containsEntry("level", "CARTON").containsEntry("unitsPerLevel", 6)
                .containsEntry("lengthMm", 500).containsEntry("heightMm", 120).containsEntry("grossWeightKg", "2.45");
        assertThat(levels.get(1)).containsEntry("level", "PALLET").containsEntry("unitsPerLevel", 40)
                .containsEntry("grossWeightKg", "98.00");
        Map<String, Object> noDims = MasterPackagingService.logisticsProfile(offer, new Packaging(1, 1, BigDecimal.ZERO, ""));
        assertThat(((List<Map<String, Object>>) noDims.get("packaging")).get(0).get("lengthMm")).isNull();
    }

    @Test
    void mirrorAndWeight() {
        Offer offer = new Offer();
        offer.setUnitsPerCarton(0);
        offer.setCartonsPerPallet(5);
        offer.setGrossWeightKg(null);
        offer.setDimensionsMm(null);
        Packaging m = MasterPackagingService.mirror(offer);
        assertThat(m.unitsPerCarton()).isEqualTo(1);
        assertThat(m.cartonsPerPallet()).isEqualTo(5);
        assertThat(m.grossWeightKg()).isEqualByComparingTo("0");
        assertThat(m.dimensionsMm()).isEmpty();
        assertThat(MasterPackagingService.weight(null)).isEqualTo("0.00");
        assertThat(MasterPackagingService.weight(new BigDecimal("0.375"))).isEqualTo("0.375");
        assertThat(MasterPackagingService.weight(new BigDecimal("2.400"))).isEqualTo("2.40");
    }
}
