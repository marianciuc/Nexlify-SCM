package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.inventory.documents.Costing.CostIn;
import com.marianciuc.nexifly.inventory.documents.Costing.LineIn;
import com.marianciuc.nexifly.inventory.documents.Costing.LineOut;

class CostingTest {

    private static List<BigDecimal> w(String... values) {
        return Arrays.stream(values).map(BigDecimal::new).toList();
    }

    @Test
    void allocateUsesLargestRemainderAndSumsExactly() {
        assertThat(Costing.allocate(100, w("1", "1", "1"))).containsExactly(34, 33, 33);
        assertThat(Costing.allocate(1000, w("1", "1", "1"))).containsExactly(334, 333, 333);
        long[] parts = Costing.allocate(94_000, w("2880", "720", "900"));
        assertThat(Arrays.stream(parts).sum()).isEqualTo(94_000);
    }

    @Test
    void allocateKeepsTheSignAndHandlesDegenerateInput() {
        assertThat(Costing.allocate(-100, w("1", "1", "1"))).containsExactly(-34, -33, -33);
        assertThat(Costing.allocate(500, w("0", "0"))).containsExactly(0, 0);
        assertThat(Costing.allocate(0, w("1", "2"))).containsExactly(0, 0);
        assertThat(Costing.allocate(7, List.of())).isEmpty();
    }

    @Test
    void tiesGoToTheLowerIndexLikeTheFrontend() {
        // 5 / 2 = 2.5 each → the first line takes the extra grosz.
        assertThat(Costing.allocate(5, w("1", "1"))).containsExactly(3, 2);
    }

    @Test
    void toGrRoundsLikeJavascriptMathRound() {
        assertThat(Costing.toGr(new BigDecimal("12.40"))).isEqualTo(1240);
        assertThat(Costing.toGr(new BigDecimal("0.005"))).isEqualTo(1);
        assertThat(Costing.toGr(new BigDecimal("-0.005"))).isEqualTo(0);
        assertThat(Costing.toGr(new BigDecimal("-12.345"))).isEqualTo(-1234);
        assertThat(Costing.fromGr(-5).toPlainString()).isEqualTo("-0.05");
    }

    @Test
    void figmaReceiptPz0042() {
        List<LineIn> lines = List.of(
                new LineIn(1200, new BigDecimal("12.40"), new BigDecimal("2.4")),
                new LineIn(3600, new BigDecimal("1.55"), new BigDecimal("0.2")));
        List<CostIn> costs = List.of(new CostIn(94_000, "weight"), new CostIn(0, "value"));

        List<LineOut> out = Costing.priceLines(lines, costs);

        assertThat(out.get(0).allocatedGr()).isEqualTo(75_200);
        assertThat(out.get(0).valueGr()).isEqualTo(1_563_200);
        assertThat(out.get(0).unitCostGr()).isEqualTo(1303);
        assertThat(out.get(0).exactUnitCost()).isEqualByComparingTo("13.0267");
        assertThat(out.get(1).allocatedGr()).isEqualTo(18_800);
        assertThat(out.get(1).unitCostGr()).isEqualTo(160);
        assertThat(Costing.totalGr(lines, costs)).isEqualTo(2_140_000);
    }

    /** Vault note 34 §5.2: freight by weight, insurance by value, handling by weight → 14.8000 / 8.7170. */
    @Test
    void vaultLandedCostExample() {
        List<LineIn> lines = List.of(
                new LineIn(2000, new BigDecimal("14.00"), new BigDecimal("25")),
                new LineIn(1000, new BigDecimal("8.50"), new BigDecimal("5")));
        List<CostIn> costs = List.of(new CostIn(110_000, "weight"), new CostIn(36_500, "value"),
                new CostIn(35_200, "weight"));

        List<LineOut> out = Costing.priceLines(lines, costs);

        assertThat(out.get(0).allocatedGr()).isEqualTo(160_000);
        assertThat(out.get(1).allocatedGr()).isEqualTo(21_700);
        assertThat(out.get(0).exactUnitCost()).isEqualByComparingTo("14.8000");
        assertThat(out.get(1).exactUnitCost()).isEqualByComparingTo("8.7170");
        assertThat(out.get(0).allocatedGr() + out.get(1).allocatedGr()).isEqualTo(110_000 + 36_500 + 35_200);
    }

    @Test
    void lineWithoutQuantityKeepsThePrice() {
        List<LineOut> out = Costing.priceLines(List.of(new LineIn(0, new BigDecimal("3.10"), BigDecimal.ONE)),
                List.of(new CostIn(100, "weight")));
        assertThat(out.getFirst().unitCostGr()).isEqualTo(310);
        assertThat(out.getFirst().allocatedGr()).isZero();
    }

    @Test
    void stocktakeLineStatesMirrorTheFrontend() {
        StocktakeLine line = new StocktakeLine();
        line.setExpected(412);
        assertThat(StocktakeService.state(line, false)).isEqualTo("PENDING");
        line.setCounted(412);
        assertThat(StocktakeService.state(line, false)).isEqualTo("MATCH");
        line.setCounted(410);
        assertThat(StocktakeService.state(line, false)).isEqualTo("TOLERANCE");
        line.setCounted(408);
        assertThat(StocktakeService.state(line, false)).isEqualTo("RECOUNT");
        assertThat(StocktakeService.state(line, true)).isEqualTo("RESERVED");
        line.setRecounted(true);
        assertThat(StocktakeService.state(line, false)).isEqualTo("CONFIRMED");
        line.setExpected(10);
        line.setCounted(11);
        assertThat(StocktakeService.state(line, true)).isEqualTo("TOLERANCE");
    }
}
