package pe.farmacia.erp.modules.reports;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Implementa la skill testing-strategy (#3) y resilience-and-operations (#5):
 * Verificador en tiempo real de las 4 invariantes contables del sistema de farmacia.
 */
@Service
public class InvariantCheckService {

    private final JdbcClient jdbc;

    public InvariantCheckService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record InvariantResult(
            String code,
            String description,
            boolean passed,
            int discrepancyCount,
            List<Map<String, Object>> discrepancies
    ) {}

    public Map<String, Object> verifyAllInvariants() {
        // Invariante 1: stock_balances.stock_base == SUM(lot_stock.stock_base)
        List<Map<String, Object>> inv1Diffs = jdbc.sql("""
            SELECT sb.warehouse_id, sb.product_id, p.sku, p.name AS product_name,
                   sb.stock_base AS balance_stock,
                   COALESCE(SUM(ls.stock_base), 0) AS lots_sum_stock
            FROM stock_balances sb
            JOIN products p ON p.id = sb.product_id
            LEFT JOIN lots l ON l.product_id = sb.product_id
            LEFT JOIN lot_stock ls ON ls.warehouse_id = sb.warehouse_id AND ls.lot_id = l.id
            GROUP BY sb.warehouse_id, sb.product_id, p.sku, p.name, sb.stock_base
            HAVING sb.stock_base <> COALESCE(SUM(ls.stock_base), 0)
            """).query().listOfRows();

        // Invariante 2: Ultimo product_balance_after del Kardex == stock_balances.stock_base
        List<Map<String, Object>> inv2Diffs = jdbc.sql("""
            WITH last_mov AS (
                SELECT DISTINCT ON (warehouse_id, product_id)
                       warehouse_id, product_id, product_balance_after, id AS last_movement_id
                FROM inventory_movements
                ORDER BY warehouse_id, product_id, id DESC
            )
            SELECT sb.warehouse_id, sb.product_id, p.sku, p.name AS product_name,
                   sb.stock_base AS current_stock,
                   lm.product_balance_after AS kardex_last_balance
            FROM stock_balances sb
            JOIN products p ON p.id = sb.product_id
            JOIN last_mov lm ON lm.warehouse_id = sb.warehouse_id AND lm.product_id = sb.product_id
            WHERE sb.stock_base <> lm.product_balance_after
            """).query().listOfRows();

        // Invariante 3: SUM(sale_item_lots.quantity_base) == sale_items.quantity_base
        List<Map<String, Object>> inv3Diffs = jdbc.sql("""
            SELECT si.id AS sale_item_id, si.sale_id, si.product_id,
                   si.quantity_base AS line_quantity_base,
                   COALESCE(SUM(sil.quantity_base), 0) AS lots_allocated_sum
            FROM sale_items si
            JOIN sales s ON s.id = si.sale_id
            LEFT JOIN sale_item_lots sil ON sil.sale_item_id = si.id
            WHERE s.doc_type <> 'NOTA_CREDITO'
            GROUP BY si.id, si.sale_id, si.product_id, si.quantity_base
            HAVING si.quantity_base <> COALESCE(SUM(sil.quantity_base), 0)
            """).query().listOfRows();

        // Invariante 4: sales.total == SUM(sale_items.line_total) == SUM(sale_payments.amount)
        List<Map<String, Object>> inv4Diffs = jdbc.sql("""
            SELECT s.id AS sale_id, (s.series || '-' || LPAD(s.number::text, 8, '0')) AS document_number,
                   s.total AS header_total,
                   COALESCE((SELECT SUM(si.line_total) FROM sale_items si WHERE si.sale_id = s.id), 0) AS items_sum,
                   COALESCE((SELECT SUM(sp.amount) FROM sale_payments sp WHERE sp.sale_id = s.id), 0) AS payments_sum
            FROM sales s
            WHERE s.doc_type <> 'NOTA_CREDITO'
              AND (
                  s.total <> COALESCE((SELECT SUM(si.line_total) FROM sale_items si WHERE si.sale_id = s.id), 0)
                  OR s.total <> COALESCE((SELECT SUM(sp.amount) FROM sale_payments sp WHERE sp.sale_id = s.id), 0)
              )
            """).query().listOfRows();

        List<InvariantResult> results = List.of(
                new InvariantResult(
                        "INV-01_STOCK_VS_LOTS",
                        "stock_balances.stock_base = SUM(lot_stock.stock_base) por producto y almacén",
                        inv1Diffs.isEmpty(),
                        inv1Diffs.size(),
                        inv1Diffs
                ),
                new InvariantResult(
                        "INV-02_KARDEX_VS_STOCK",
                        "Saldo final del Kardex (product_balance_after) = stock_balances.stock_base",
                        inv2Diffs.isEmpty(),
                        inv2Diffs.size(),
                        inv2Diffs
                ),
                new InvariantResult(
                        "INV-03_SALE_LINE_VS_LOTS",
                        "Suma de sale_item_lots por línea = quantity_base de la línea vendida",
                        inv3Diffs.isEmpty(),
                        inv3Diffs.size(),
                        inv3Diffs
                ),
                new InvariantResult(
                        "INV-04_HEADER_VS_LINES_VS_PAYMENTS",
                        "Total de cabecera de venta = Suma de líneas = Suma de medios de pago",
                        inv4Diffs.isEmpty(),
                        inv4Diffs.size(),
                        inv4Diffs
                )
        );

        boolean allHealthy = results.stream().allMatch(InvariantResult::passed);
        return Map.of(
                "checkedAt", OffsetDateTime.now().toString(),
                "allHealthy", allHealthy,
                "invariants", results
        );
    }
}
