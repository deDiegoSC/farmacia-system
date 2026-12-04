package pe.farmacia.erp.common;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Motor unico de calculo monetario, IGV, descuentos en cascada y Costo Promedio Ponderado (COSP).
 * Implementa la skill money-and-tax-calculation:
 * - Solo BigDecimal (prohibido double/float).
 * - Escala monetaria = 2 decimales (HALF_UP); Escala de costos (COSP) = 4 decimales (HALF_UP).
 * - Precio publico incluye IGV; la base imponible se deriva por linea y la cabecera es la suma exacta de lineas.
 */
public final class MoneyAndTaxCalculator {

    public static final int MONEY_SCALE = 2;
    public static final int COST_SCALE = 4;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100.0000");

    private MoneyAndTaxCalculator() {
    }

    public record LineTaxBreakdown(
            BigDecimal grossInclIgv,
            BigDecimal discountAmount,
            BigDecimal lineTotal,
            BigDecimal taxableAmount,
            BigDecimal exemptAmount,
            BigDecimal unaffectedAmount,
            BigDecimal igvAmount
    ) {}

    public record DocumentTotals(
            BigDecimal taxableAmount,
            BigDecimal exemptAmount,
            BigDecimal unaffectedAmount,
            BigDecimal igvAmount,
            BigDecimal discountTotal,
            BigDecimal total
    ) {}

    /**
     * Calcula el desglose tributario exacto de una linea de venta a partir del precio con IGV.
     * Garantiza que en GRAVADO: taxableAmount + igvAmount == lineTotal (cero descuadre de centavos SUNAT).
     */
    public static LineTaxBreakdown calculateSaleLine(
            BigDecimal unitPriceInclIgv,
            int quantityDisplay,
            BigDecimal discountInput,
            String taxTypeCode,
            BigDecimal taxRatePct
    ) {
        if (quantityDisplay <= 0) {
            throw new BusinessException("La cantidad vendida debe ser mayor a 0.");
        }
        BigDecimal price = (unitPriceInclIgv != null ? unitPriceInclIgv : BigDecimal.ZERO)
                .setScale(MONEY_SCALE, ROUNDING);
        BigDecimal gross = price.multiply(BigDecimal.valueOf(quantityDisplay))
                .setScale(MONEY_SCALE, ROUNDING);
        BigDecimal discount = (discountInput != null ? discountInput : BigDecimal.ZERO)
                .setScale(MONEY_SCALE, ROUNDING);

        if (discount.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("El descuento no puede ser negativo.");
        }
        if (discount.compareTo(gross) > 0) {
            discount = gross;
        }

        BigDecimal lineTotal = gross.subtract(discount).setScale(MONEY_SCALE, ROUNDING);
        String type = (taxTypeCode != null) ? taxTypeCode.trim().toUpperCase() : "GRAVADO";
        BigDecimal rate = (taxRatePct != null) ? taxRatePct : new BigDecimal("18.00");

        BigDecimal taxable = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
        BigDecimal exempt = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
        BigDecimal unaffected = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
        BigDecimal igv = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);

        if ("GRAVADO".equals(type) && rate.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal divisor = BigDecimal.ONE.add(rate.divide(ONE_HUNDRED, 6, ROUNDING));
            taxable = lineTotal.divide(divisor, MONEY_SCALE, ROUNDING);
            // El IGV de la linea es exactamente lineTotal - taxable para evitar descuadre de 1 centavo
            igv = lineTotal.subtract(taxable).setScale(MONEY_SCALE, ROUNDING);
        } else if ("EXONERADO".equals(type)) {
            exempt = lineTotal;
        } else {
            unaffected = lineTotal;
        }

        return new LineTaxBreakdown(gross, discount, lineTotal, taxable, exempt, unaffected, igv);
    }

    /**
     * Consolida los totales de cabecera sumando estrictamente los importes redondeados por linea.
     */
    public static DocumentTotals summarizeDocument(List<LineTaxBreakdown> lines) {
        BigDecimal taxable = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
        BigDecimal exempt = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
        BigDecimal unaffected = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
        BigDecimal igv = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
        BigDecimal discount = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
        BigDecimal total = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);

        for (LineTaxBreakdown l : lines) {
            taxable = taxable.add(l.taxableAmount());
            exempt = exempt.add(l.exemptAmount());
            unaffected = unaffected.add(l.unaffectedAmount());
            igv = igv.add(l.igvAmount());
            discount = discount.add(l.discountAmount());
            total = total.add(l.lineTotal());
        }

        return new DocumentTotals(taxable, exempt, unaffected, igv, discount, total);
    }

    /**
     * Calcula el importe neto de una linea de compra aplicando descuentos en cascada (d1% y luego d2%).
     */
    public static BigDecimal calculatePurchaseNetLine(
            BigDecimal unitPrice,
            int quantityPurchased,
            BigDecimal discount1Pct,
            BigDecimal discount2Pct
    ) {
        BigDecimal gross = unitPrice.multiply(BigDecimal.valueOf(quantityPurchased));
        BigDecimal d1 = (discount1Pct != null) ? discount1Pct : BigDecimal.ZERO;
        BigDecimal d2 = (discount2Pct != null) ? discount2Pct : BigDecimal.ZERO;

        BigDecimal factor1 = ONE_HUNDRED.subtract(d1).divide(ONE_HUNDRED, 6, ROUNDING);
        BigDecimal factor2 = ONE_HUNDRED.subtract(d2).divide(ONE_HUNDRED, 6, ROUNDING);

        return gross.multiply(factor1).multiply(factor2).setScale(MONEY_SCALE, ROUNDING);
    }

    /**
     * Calcula el nuevo Costo Promedio Ponderado (COSP) por unidad base a 4 decimales.
     * La bonificacion entra en totalEnteredBase = (cantComprada + cantBoni) * factorBase.
     */
    public static BigDecimal calculateWeightedAverageCost(
            int previousStockBase,
            BigDecimal previousAvgCost,
            int totalEnteredBase,
            BigDecimal netLineCost
    ) {
        if (totalEnteredBase <= 0) {
            throw new BusinessException("La cantidad total ingresada en unidad base debe ser mayor a 0.");
        }
        int safePrevStock = Math.max(0, previousStockBase);
        BigDecimal safePrevCost = (previousAvgCost != null ? previousAvgCost : BigDecimal.ZERO)
                .setScale(COST_SCALE, ROUNDING);

        BigDecimal previousValued = safePrevCost.multiply(BigDecimal.valueOf(safePrevStock));
        BigDecimal newTotalValued = previousValued.add(netLineCost != null ? netLineCost : BigDecimal.ZERO);
        int newTotalUnits = safePrevStock + totalEnteredBase;

        return newTotalValued.divide(BigDecimal.valueOf(newTotalUnits), COST_SCALE, ROUNDING);
    }
}
