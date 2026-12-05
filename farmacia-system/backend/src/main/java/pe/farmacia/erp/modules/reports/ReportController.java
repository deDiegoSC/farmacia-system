package pe.farmacia.erp.modules.reports;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/reports", "/api/v1/reports"})
@PreAuthorize("hasAuthority('REPORTS_VIEW')")
public class ReportController {

    private final JdbcClient jdbc;
    private final InvariantCheckService invariantCheckService;

    public ReportController(JdbcClient jdbc, InvariantCheckService invariantCheckService) {
        this.jdbc = jdbc;
        this.invariantCheckService = invariantCheckService;
    }

    /**
     * 1. Reporte Producto / Stock / Fecha de Vencimiento (Semaforo de Vencimientos - evolucion de TempStockFecVenc)
     */
    @GetMapping("/expiration-semaphore")
    public List<Map<String, Object>> getExpirationSemaphore(
            @RequestParam(defaultValue = "1") Long warehouseId,
            @RequestParam(required = false) Long laboratoryId,
            @RequestParam(defaultValue = "false") boolean includeZeroStock
    ) {
        StringBuilder sql = new StringBuilder("""
            SELECT p.id AS product_id, p.sku, p.name AS product_name,
                   COALESCE(lab.short_name, lab.name, 'S/L') AS laboratory_name,
                   u.code AS base_unit,
                   l.id AS lot_id, l.lot_code, l.expiration_date, l.is_auto_generated,
                   ls.stock_initial, ls.stock_base, ls.entry_date,
                   COALESCE(sb.avg_cost, 0.0000) AS avg_cost,
                   ROUND(ls.stock_base * COALESCE(sb.avg_cost, 0.0000), 2) AS valued_stock,
                   (l.expiration_date - CURRENT_DATE) AS days_to_expire,
                   CASE
                       WHEN (l.expiration_date - CURRENT_DATE) < 0 THEN 'VENCIDO'
                       WHEN (l.expiration_date - CURRENT_DATE) <= 30 THEN 'ROJO_30'
                       WHEN (l.expiration_date - CURRENT_DATE) <= 90 THEN 'AMARILLO_90'
                       ELSE 'VERDE'
                   END AS semaphore
            FROM lot_stock ls
            JOIN lots l ON l.id = ls.lot_id
            JOIN products p ON p.id = l.product_id
            JOIN units_of_measure u ON u.id = p.base_unit_id
            LEFT JOIN laboratories lab ON lab.id = p.laboratory_id
            LEFT JOIN stock_balances sb ON sb.warehouse_id = ls.warehouse_id AND sb.product_id = p.id
            WHERE ls.warehouse_id = :whId
            """);

        if (!includeZeroStock) {
            sql.append(" AND ls.stock_base > 0 ");
        }
        if (laboratoryId != null) {
            sql.append(" AND p.laboratory_id = :labId ");
        }
        sql.append(" ORDER BY l.expiration_date ASC, p.name ASC");

        var spec = jdbc.sql(sql.toString())
                .param("whId", warehouseId);
        if (laboratoryId != null) {
            spec = spec.param("labId", laboratoryId);
        }
        return spec.query().listOfRows();
    }

    /**
     * Exportacion directa a Excel (.xlsx) del Semaforo de Vencimientos con Apache POI.
     */
    @GetMapping("/expiration-semaphore/excel")
    public ResponseEntity<byte[]> exportExpirationSemaphoreExcel(
            @RequestParam(defaultValue = "1") Long warehouseId,
            @RequestParam(required = false) Long laboratoryId,
            @RequestParam(defaultValue = "false") boolean includeZeroStock
    ) throws Exception {
        List<Map<String, Object>> rows = getExpirationSemaphore(warehouseId, laboratoryId, includeZeroStock);

        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Semaforo_Vencimientos_FEFO");

            CellStyle headerStyle = wb.createCellStyle();
            Font headerFont = wb.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);

            String[] headers = {"SKU", "Producto", "Laboratorio", "Lote", "Fecha Venc.", "Dias Restantes", "Semaforo", "Stock Inicial", "Stock Actual", "Costo Prom.", "Valorizado (S/)"};
            Row hRow = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                Cell cell = hRow.createCell(i);
                cell.setCellValue(headers[i]);
                cell.setCellStyle(headerStyle);
            }

            int rIdx = 1;
            for (Map<String, Object> r : rows) {
                Row row = sheet.createRow(rIdx++);
                row.createCell(0).setCellValue(String.valueOf(r.get("sku")));
                row.createCell(1).setCellValue(String.valueOf(r.get("product_name")));
                row.createCell(2).setCellValue(String.valueOf(r.get("laboratory_name")));
                row.createCell(3).setCellValue(String.valueOf(r.get("lot_code")));
                row.createCell(4).setCellValue(String.valueOf(r.get("expiration_date")));
                row.createCell(5).setCellValue(((Number) r.get("days_to_expire")).intValue());
                row.createCell(6).setCellValue(String.valueOf(r.get("semaphore")));
                row.createCell(7).setCellValue(((Number) r.get("stock_initial")).intValue());
                row.createCell(8).setCellValue(((Number) r.get("stock_base")).intValue());
                row.createCell(9).setCellValue(((Number) r.get("avg_cost")).doubleValue());
                row.createCell(10).setCellValue(((Number) r.get("valued_stock")).doubleValue());
            }

            for (int i = 0; i < headers.length; i++) {
                sheet.autoSizeColumn(i);
            }

            wb.write(out);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=Semaforo_Vencimientos_FEFO.xlsx")
                    .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .body(out.toByteArray());
        }
    }

    /**
     * 2. Kardex por Lote y Fecha de Vencimiento (evolucion de FrmKarfecvenci: Modos FEFO/FIFO)
     */
    @GetMapping("/kardex-lots")
    public List<Map<String, Object>> getKardexByLots(
            @RequestParam(defaultValue = "1") Long warehouseId,
            @RequestParam(required = false) Long productId,
            @RequestParam(defaultValue = "FEFO") String orderMode // FEFO o FIFO
    ) {
        String orderBy = "FIFO".equalsIgnoreCase(orderMode)
                ? "ls.entry_date ASC, l.expiration_date ASC, im.id ASC"
                : "l.expiration_date ASC, ls.entry_date ASC, im.id ASC";

        StringBuilder sql = new StringBuilder("""
            SELECT im.id, im.created_at, im.movement_type, im.direction,
                   CASE im.movement_type
                       WHEN 'OPENING' THEN 'Apertura(37)'
                       WHEN 'PURCHASE' THEN 'Compra(02)'
                       WHEN 'ADJUST_IN' THEN 'Reaj.Ing(08)'
                       WHEN 'ADJUST_OUT' THEN 'Reaj.Sal(09)'
                       WHEN 'SALE' THEN 'Venta(35)'
                       WHEN 'CREDIT_NOTE' THEN 'NotaCred(07)'
                       WHEN 'TRANSFER_IN' THEN 'Transf.Ing'
                       WHEN 'TRANSFER_OUT' THEN 'Transf.Sal'
                       ELSE im.movement_type
                   END AS kardex_label,
                   im.document_number,
                   p.id AS product_id, p.sku, p.name AS product_name,
                   l.id AS lot_id, l.lot_code, l.expiration_date,
                   ls.entry_date, ls.stock_initial AS lot_stock_initial, ls.stock_base AS lot_stock_current,
                   im.quantity_base, im.unit_cost,
                   im.lot_balance_after, im.product_balance_after,
                   COALESCE(u.username, 'sistema') AS created_by_user
            FROM inventory_movements im
            JOIN products p ON p.id = im.product_id
            JOIN lots l ON l.id = im.lot_id
            JOIN lot_stock ls ON ls.warehouse_id = im.warehouse_id AND ls.lot_id = im.lot_id
            LEFT JOIN users u ON u.id = im.created_by
            WHERE im.warehouse_id = :whId
            """);

        if (productId != null) {
            sql.append(" AND im.product_id = :prodId ");
        }
        sql.append(" ORDER BY p.name ASC, ").append(orderBy).append(" LIMIT 300");

        var spec = jdbc.sql(sql.toString())
                .param("whId", warehouseId);
        if (productId != null) {
            spec = spec.param("prodId", productId);
        }
        return spec.query().listOfRows();
    }

    /**
     * 3. Libro Oficial de Psicotropicos DIGEMID
     */
    @GetMapping("/psychotropics")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE')")
    public List<Map<String, Object>> getPsychotropicRegister() {
        return jdbc.sql("""
            SELECT pr.id, pr.created_at,
                   (s.series || '-' || LPAD(s.number::text, 8, '0')) AS sale_document,
                   p.sku, p.name AS product_name,
                   si.quantity_base, si.unit_label,
                   d.cmp_number, d.full_name AS doctor_name,
                   pr.prescription_code, pr.patient_name, pr.patient_doc_number
            FROM psychotropic_register pr
            JOIN sale_items si ON si.id = pr.sale_item_id
            JOIN sales s ON s.id = si.sale_id
            JOIN products p ON p.id = si.product_id
            JOIN doctors d ON d.id = pr.doctor_id
            ORDER BY pr.id DESC
            """).query().listOfRows();
    }

    /**
     * 4. Verificador de las 4 Invariantes Contables (Skill testing-strategy #3)
     */
    @GetMapping("/invariants-check")
    public Map<String, Object> verifyInvariants() {
        return invariantCheckService.verifyAllInvariants();
    }

    /**
     * 5. Bitacora de Auditoria con JSONB old_value / new_value y Supervisor Autorizador (Skill security-and-audit #4)
     */
    @GetMapping("/audit-log")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE')")
    public List<Map<String, Object>> getAuditLog() {
        return jdbc.sql("""
            SELECT a.id, a.action, a.entity_table, a.entity_id,
                   a.old_value::text AS old_value_json,
                   a.new_value::text AS new_value_json,
                   a.created_at,
                   u1.username AS operator_username,
                   u2.username AS supervisor_username,
                   u2.full_name AS supervisor_name
            FROM audit_log a
            LEFT JOIN users u1 ON u1.id = a.user_id
            LEFT JOIN users u2 ON u2.id = a.authorized_by
            ORDER BY a.id DESC
            LIMIT 100
            """).query().listOfRows();
    }

    /**
     * 6. Reporte de Rentabilidad, Ventas por Vendedor y Comisiones / Impulsacion
     */
    @GetMapping("/profitability")
    public Map<String, Object> getProfitabilityReport(
            @RequestParam(defaultValue = "1") Long warehouseId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        ZoneId lima = ZoneId.of("America/Lima");
        LocalDate endDate = to != null ? to : LocalDate.now(lima);
        LocalDate startDate = from != null ? from : endDate.withDayOfMonth(1);

        Map<String, Object> summary = jdbc.sql("""
            SELECT COUNT(DISTINCT s.id) AS sales_count,
                   COALESCE(SUM(si.line_total), 0.00) AS net_sales,
                   COALESCE(SUM(si.taxable_amount), 0.00) AS taxable_sales,
                   COALESCE(SUM(ROUND(si.quantity_base * si.unit_cost_snapshot, 2)), 0.00) AS cost_of_sales,
                   COALESCE(SUM(si.incentive_earned), 0.00) AS total_incentives
            FROM sales s
            JOIN sale_items si ON si.sale_id = s.id
            WHERE s.warehouse_id = :whId
              AND s.status = 'CONFIRMED'
              AND s.doc_type <> 'NOTA_CREDITO'
              AND (s.created_at AT TIME ZONE 'America/Lima')::date BETWEEN :fromDate AND :toDate
            """)
                .param("whId", warehouseId)
                .param("fromDate", startDate)
                .param("toDate", endDate)
                .query()
                .singleRow();

        BigDecimal netSales = ((BigDecimal) summary.get("net_sales")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal costOfSales = ((BigDecimal) summary.get("cost_of_sales")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal grossProfit = netSales.subtract(costOfSales).setScale(2, RoundingMode.HALF_UP);
        BigDecimal grossMarginPct = netSales.compareTo(BigDecimal.ZERO) > 0
                ? grossProfit.multiply(new BigDecimal("100")).divide(netSales, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        Map<String, Object> enrichedSummary = Map.of(
                "fromDate", startDate.toString(),
                "toDate", endDate.toString(),
                "salesCount", ((Number) summary.get("sales_count")).longValue(),
                "netSales", netSales,
                "taxableSales", summary.get("taxable_sales"),
                "costOfSales", costOfSales,
                "grossProfit", grossProfit,
                "grossMarginPct", grossMarginPct,
                "totalIncentives", summary.get("total_incentives")
        );

        List<Map<String, Object>> byProduct = jdbc.sql("""
            SELECT p.id AS product_id, p.sku, p.name AS product_name,
                   SUM(si.quantity_base) AS units_sold_base,
                   ROUND(SUM(si.line_total), 2) AS net_sales,
                   ROUND(SUM(si.quantity_base * si.unit_cost_snapshot), 2) AS cost_of_sales,
                   ROUND(SUM(si.line_total) - SUM(si.quantity_base * si.unit_cost_snapshot), 2) AS gross_profit,
                   CASE
                       WHEN SUM(si.line_total) > 0
                       THEN ROUND(((SUM(si.line_total) - SUM(si.quantity_base * si.unit_cost_snapshot)) * 100.0) / SUM(si.line_total), 2)
                       ELSE 0.00
                   END AS gross_margin_pct,
                   ROUND(SUM(si.incentive_earned), 2) AS incentives_earned
            FROM sales s
            JOIN sale_items si ON si.sale_id = s.id
            JOIN products p ON p.id = si.product_id
            WHERE s.warehouse_id = :whId
              AND s.status = 'CONFIRMED'
              AND s.doc_type <> 'NOTA_CREDITO'
              AND (s.created_at AT TIME ZONE 'America/Lima')::date BETWEEN :fromDate AND :toDate
            GROUP BY p.id, p.sku, p.name
            ORDER BY net_sales DESC
            LIMIT 50
            """)
                .param("whId", warehouseId)
                .param("fromDate", startDate)
                .param("toDate", endDate)
                .query()
                .listOfRows();

        List<Map<String, Object>> bySeller = jdbc.sql("""
            SELECT COALESCE(u.id, 0) AS seller_id,
                   COALESCE(u.username, 'sistema') AS seller_username,
                   COALESCE(u.full_name, 'Mostrador') AS seller_name,
                   COUNT(DISTINCT s.id) AS sales_count,
                   ROUND(SUM(si.line_total), 2) AS total_sold,
                   ROUND(SUM(si.line_total) - SUM(si.quantity_base * si.unit_cost_snapshot), 2) AS gross_profit,
                   ROUND(SUM(si.incentive_earned), 2) AS commissions_earned
            FROM sales s
            JOIN sale_items si ON si.sale_id = s.id
            LEFT JOIN users u ON u.id = COALESCE(s.seller_id, s.cashier_id)
            WHERE s.warehouse_id = :whId
              AND s.status = 'CONFIRMED'
              AND s.doc_type <> 'NOTA_CREDITO'
              AND (s.created_at AT TIME ZONE 'America/Lima')::date BETWEEN :fromDate AND :toDate
            GROUP BY u.id, u.username, u.full_name
            ORDER BY total_sold DESC
            """)
                .param("whId", warehouseId)
                .param("fromDate", startDate)
                .param("toDate", endDate)
                .query()
                .listOfRows();

        return Map.of(
                "summary", enrichedSummary,
                "byProduct", byProduct,
                "bySeller", bySeller
        );
    }
}
