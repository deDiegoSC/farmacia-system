package pe.farmacia.erp.common;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pruebas unitarias de dominio puras (sin Spring) para el motor central de calculo.
 * Implementa las skills money-and-tax-calculation (#6) y testing-strategy (#4).
 */
class MoneyAndTaxCalculatorTest {

    @Test
    void shouldCalculateGravadoLineWithoutCentDiscrepancy() {
        // Caso tipico que genera descuadre de 1 centavo si se calcula IGV por separado: S/ 2.50 x 3 = S/ 7.50
        MoneyAndTaxCalculator.LineTaxBreakdown res = MoneyAndTaxCalculator.calculateSaleLine(
                new BigDecimal("2.50"),
                3,
                BigDecimal.ZERO,
                "GRAVADO",
                new BigDecimal("18.00")
        );

        assertEquals(new BigDecimal("7.50"), res.lineTotal());
        assertEquals(new BigDecimal("6.36"), res.taxableAmount());
        assertEquals(new BigDecimal("1.14"), res.igvAmount());
        // Regla SUNAT: base + igv == total linea exacto
        assertEquals(res.lineTotal(), res.taxableAmount().add(res.igvAmount()));
    }

    @Test
    void shouldSummarizeMixedGravadoAndExoneradoLines() {
        MoneyAndTaxCalculator.LineTaxBreakdown gravado = MoneyAndTaxCalculator.calculateSaleLine(
                new BigDecimal("11.80"), 1, BigDecimal.ZERO, "GRAVADO", new BigDecimal("18.00")
        );
        MoneyAndTaxCalculator.LineTaxBreakdown exonerado = MoneyAndTaxCalculator.calculateSaleLine(
                new BigDecimal("20.00"), 2, new BigDecimal("5.00"), "EXONERADO", BigDecimal.ZERO
        );

        MoneyAndTaxCalculator.DocumentTotals doc = MoneyAndTaxCalculator.summarizeDocument(List.of(gravado, exonerado));

        assertEquals(new BigDecimal("10.00"), doc.taxableAmount());
        assertEquals(new BigDecimal("1.80"), doc.igvAmount());
        assertEquals(new BigDecimal("35.00"), doc.exemptAmount());
        assertEquals(new BigDecimal("5.00"), doc.discountTotal());
        assertEquals(new BigDecimal("46.80"), doc.total());
    }

    @Test
    void shouldCalculateCascadingDiscountsAndWeightedAverageCostWithBonus() {
        // Compra de 10 cajas a S/ 20.00 + 2 cajas bonificadas (factor 100 tab/caja -> 1200 tabletas ingresadas)
        // Descuento 1 = 10%, Descuento 2 = 5% -> 200 * 0.90 * 0.95 = S/ 171.00
        BigDecimal netLine = MoneyAndTaxCalculator.calculatePurchaseNetLine(
                new BigDecimal("20.00"),
                10,
                new BigDecimal("10.00"),
                new BigDecimal("5.00")
        );
        assertEquals(new BigDecimal("171.00"), netLine);

        // Stock previo: 200 tabletas a S/ 0.1500 (S/ 30.00)
        // Nuevo COSP = (30.00 + 171.00) / (200 + 1200) = 201.00 / 1400 = 0.1436
        BigDecimal newCosp = MoneyAndTaxCalculator.calculateWeightedAverageCost(
                200,
                new BigDecimal("0.1500"),
                1200,
                netLine
        );
        assertEquals(new BigDecimal("0.1436"), newCosp);
    }
}
