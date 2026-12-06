package pe.farmacia.erp.modules.reports;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;
import pe.farmacia.erp.common.SupervisorAuditService;
import pe.farmacia.erp.modules.inventory.InventoryFefoService;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class DigemidComplianceService {

    private static final ZoneId LIMA_ZONE = ZoneId.of("America/Lima");
    private static final List<String> ALLOWED_PHARMA_TYPES = List.of("SRAM", "TECNOVIGILANCIA");
    private static final List<String> ALLOWED_SEVERITIES = List.of("LEVE", "MODERADA", "GRAVE");
    private static final List<String> ALLOWED_PHARMA_STATUSES = List.of("BORRADOR", "NOTIFICADO", "SEGUIMIENTO");
    private static final List<String> ALLOWED_DISPOSAL_TYPES = List.of(
            "CONTROLADO_ENTREGA_DIRIS", "DESTRUCCION_VENCIDO", "DETERIORO_MERMA", "BAJA_PRODUCTO"
    );
    private static final List<String> ALLOWED_DISPOSAL_STATUSES = List.of("PENDIENTE", "ENTREGADO_DIRIS", "DESTRUIDO");
    private static final List<String> ALLOWED_CHANGE_TYPES = List.of(
            "CAMBIO_DIRECTOR_TECNICO", "RENUNCIA_DIRECTOR_TECNICO", "CAMBIO_HORARIO",
            "MODIFICACION_AREAS", "CIERRE_TEMPORAL", "CIERRE_DEFINITIVO", "OTRO"
    );
    private static final List<String> ALLOWED_CHANGE_STATUSES = List.of("PENDIENTE", "PRESENTADO", "APROBADO");

    private final JdbcClient jdbc;
    private final SupervisorAuditService auditService;
    private final InventoryFefoService inventoryFefoService;

    public DigemidComplianceService(
            JdbcClient jdbc,
            SupervisorAuditService auditService,
            InventoryFefoService inventoryFefoService
    ) {
        this.jdbc = jdbc;
        this.auditService = auditService;
        this.inventoryFefoService = inventoryFefoService;
    }

    // =========================================================================
    // 1. REPORTE MENSUAL DE PRECIOS OPPF (D.S. N.° 014-2011-SA)
    // =========================================================================

    public Map<String, Object> getOppfPriceReport(
            Long branchId,
            Long warehouseId,
            boolean onlyWithDigemidCode,
            boolean onlyWithStock
    ) {
        Long bId = branchId != null ? branchId : 1L;
        Long whId = warehouseId != null ? warehouseId : 1L;

        Map<String, Object> branch = jdbc.sql("""
            SELECT id, name, TRIM(ruc) AS ruc, TRIM(sunat_establishment_code) AS sunat_establishment_code
            FROM branches WHERE id = :bId
            """).param("bId", bId).query().singleRow();

        List<Map<String, Object>> rawProducts = jdbc.sql("""
            SELECT p.id AS product_id, p.sku, p.name AS product_name,
                   COALESCE(p.digemid_code, '') AS digemid_code,
                   COALESCE(p.sanitary_registration, '') AS sanitary_registration,
                   COALESCE(pf.name, '') AS pharmaceutical_form,
                   COALESCE(l.short_name, l.name, 'S/L') AS laboratory_name,
                   u.code AS base_unit_code,
                   COALESCE((
                       SELECT SUM(ls.stock_base)
                       FROM lot_stock ls
                       JOIN lots lt ON lt.id = ls.lot_id
                       WHERE ls.warehouse_id = :whId
                         AND lt.product_id = p.id
                         AND ls.stock_base > 0
                         AND ls.status = 'ACTIVE'
                         AND lt.expiration_date >= CURRENT_DATE
                   ), 0) AS stock_base
            FROM products p
            JOIN units_of_measure u ON u.id = p.base_unit_id
            LEFT JOIN pharmaceutical_forms pf ON pf.id = p.pharmaceutical_form_id
            LEFT JOIN laboratories l ON l.id = p.laboratory_id
            WHERE p.is_active = TRUE
            ORDER BY p.name ASC
            """).param("whId", whId).query().listOfRows();

        List<Map<String, Object>> presRows = jdbc.sql("""
            SELECT pp.product_id, u.code AS unit_code, u.name AS unit_name,
                   pp.factor_base, pp.price_incl_igv, pp.is_default_sale
            FROM product_presentations pp
            JOIN units_of_measure u ON u.id = pp.unit_id
            WHERE pp.is_active = TRUE
            ORDER BY pp.product_id ASC, pp.factor_base ASC
            """).query().listOfRows();

        Map<Long, List<Map<String, Object>>> presByProd = new LinkedHashMap<>();
        for (Map<String, Object> pr : presRows) {
            Long pId = ((Number) pr.get("product_id")).longValue();
            presByProd.computeIfAbsent(pId, k -> new ArrayList<>()).add(pr);
        }

        List<Map<String, Object>> items = new ArrayList<>();
        int withDigemidCount = 0;

        for (Map<String, Object> p : rawProducts) {
            Long pId = ((Number) p.get("product_id")).longValue();
            String digemidCode = String.valueOf(p.get("digemid_code")).trim();
            int stockBase = ((Number) p.get("stock_base")).intValue();

            if (!digemidCode.isEmpty()) {
                withDigemidCount++;
            }
            if (onlyWithDigemidCode && digemidCode.isEmpty()) continue;
            if (onlyWithStock && stockBase <= 0) continue;

            List<Map<String, Object>> prs = presByProd.getOrDefault(pId, List.of());
            Map<String, Object> packPres = null;
            Map<String, Object> unitPres = null;
            for (Map<String, Object> pr : prs) {
                int factor = ((Number) pr.get("factor_base")).intValue();
                if (factor == 1 && unitPres == null) {
                    unitPres = pr;
                }
                if (packPres == null || factor > ((Number) packPres.get("factor_base")).intValue()) {
                    packPres = pr;
                }
            }
            if (packPres == null && !prs.isEmpty()) {
                packPres = prs.get(0);
            }

            BigDecimal packPrice = packPres != null
                    ? ((BigDecimal) packPres.get("price_incl_igv")).setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING)
                    : BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
            int packFactor = packPres != null ? ((Number) packPres.get("factor_base")).intValue() : 1;
            String packLabel = packPres != null
                    ? packPres.get("unit_code") + " x" + packFactor
                    : String.valueOf(p.get("base_unit_code"));

            BigDecimal unitPrice;
            if (unitPres != null) {
                unitPrice = ((BigDecimal) unitPres.get("price_incl_igv"))
                        .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
            } else if (packFactor > 0) {
                unitPrice = packPrice.divide(BigDecimal.valueOf(packFactor), MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
            } else {
                unitPrice = packPrice;
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("productId", pId);
            row.put("sku", p.get("sku"));
            row.put("digemidCode", digemidCode);
            row.put("productName", p.get("product_name"));
            row.put("pharmaceuticalForm", p.get("pharmaceutical_form"));
            row.put("laboratoryName", p.get("laboratory_name"));
            row.put("sanitaryRegistration", p.get("sanitary_registration"));
            row.put("packPresentation", packLabel);
            row.put("packPrice", packPrice);
            row.put("unitPrice", unitPrice);
            row.put("stockBase", stockBase);
            items.add(row);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("branch", branch);
        result.put("generatedDate", LocalDate.now(LIMA_ZONE).toString());
        result.put("totalActiveProducts", rawProducts.size());
        result.put("withDigemidCodeCount", withDigemidCount);
        result.put("items", items);
        return result;
    }

    public byte[] exportOppfPriceExcel(
            Long branchId,
            Long warehouseId,
            boolean onlyWithDigemidCode,
            boolean onlyWithStock
    ) throws Exception {
        Map<String, Object> report = getOppfPriceReport(branchId, warehouseId, onlyWithDigemidCode, onlyWithStock);
        @SuppressWarnings("unchecked")
        Map<String, Object> branch = (Map<String, Object>) report.get("branch");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) report.get("items");

        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Precios_OPPF_DIGEMID");
            CellStyle hdrStyle = boldStyle(wb);
            String[] headers = {
                    "RUC Establecimiento", "Cod. Establecimiento", "Codigo DIGEMID", "SKU",
                    "Producto", "Forma Farmaceutica", "Laboratorio", "Registro Sanitario",
                    "Presentacion Empaque", "Precio Empaque (S/)", "Precio Unitario (S/)", "Stock Base"
            };
            writeHeaderRow(sheet, headers, hdrStyle);

            String ruc = String.valueOf(branch.get("ruc"));
            String estCode = String.valueOf(branch.get("sunat_establishment_code"));

            int rIdx = 1;
            for (Map<String, Object> it : items) {
                Row row = sheet.createRow(rIdx++);
                row.createCell(0).setCellValue(ruc);
                row.createCell(1).setCellValue(estCode);
                row.createCell(2).setCellValue(String.valueOf(it.get("digemidCode")));
                row.createCell(3).setCellValue(String.valueOf(it.get("sku")));
                row.createCell(4).setCellValue(String.valueOf(it.get("productName")));
                row.createCell(5).setCellValue(String.valueOf(it.get("pharmaceuticalForm")));
                row.createCell(6).setCellValue(String.valueOf(it.get("laboratoryName")));
                row.createCell(7).setCellValue(String.valueOf(it.get("sanitaryRegistration")));
                row.createCell(8).setCellValue(String.valueOf(it.get("packPresentation")));
                row.createCell(9).setCellValue(((BigDecimal) it.get("packPrice")).doubleValue());
                row.createCell(10).setCellValue(((BigDecimal) it.get("unitPrice")).doubleValue());
                row.createCell(11).setCellValue(((Number) it.get("stockBase")).intValue());
            }
            autoSizeColumns(sheet, headers.length);
            wb.write(out);
            return out.toByteArray();
        }
    }

    // =========================================================================
    // 2. BALANCE TRIMESTRAL DE PSICOTROPICOS Y ESTUPEFACIENTES (D.S. 023-2001-SA)
    // =========================================================================

    public Map<String, Object> getPsychotropicQuarterlyBalance(Long warehouseId, Integer yearInput, Integer quarterInput) {
        Long whId = warehouseId != null ? warehouseId : 1L;
        LocalDate nowLima = LocalDate.now(LIMA_ZONE);
        int year = yearInput != null ? yearInput : nowLima.getYear();
        int quarter = quarterInput != null ? quarterInput : ((nowLima.getMonthValue() - 1) / 3) + 1;
        if (quarter < 1 || quarter > 4) {
            throw new BusinessException("El trimestre debe estar entre 1 y 4.");
        }

        int startMonth = (quarter - 1) * 3 + 1;
        LocalDate startDate = LocalDate.of(year, startMonth, 1);
        LocalDate endDate = startDate.plusMonths(3).minusDays(1);

        List<Map<String, Object>> balanceRows = jdbc.sql("""
            SELECT p.id AS product_id, p.sku, p.name AS product_name,
                   COALESCE(p.digemid_code, '') AS digemid_code,
                   COALESCE(p.sanitary_registration, '') AS sanitary_registration,
                   u.code AS base_unit,
                   COALESCE((
                       SELECT SUM(im.direction * im.quantity_base)
                       FROM inventory_movements im
                       WHERE im.warehouse_id = :whId
                         AND im.product_id = p.id
                         AND (im.created_at AT TIME ZONE 'America/Lima')::date < :startDate
                   ), 0) AS initial_balance,
                   COALESCE((
                       SELECT SUM(im.quantity_base)
                       FROM inventory_movements im
                       WHERE im.warehouse_id = :whId
                         AND im.product_id = p.id
                         AND im.direction = 1
                         AND (im.created_at AT TIME ZONE 'America/Lima')::date BETWEEN :startDate AND :endDate
                   ), 0) AS entries_qty,
                   COALESCE((
                       SELECT SUM(im.quantity_base)
                       FROM inventory_movements im
                       WHERE im.warehouse_id = :whId
                         AND im.product_id = p.id
                         AND im.direction = -1
                         AND im.movement_type IN ('SALE', 'TRANSFER_OUT')
                         AND (im.created_at AT TIME ZONE 'America/Lima')::date BETWEEN :startDate AND :endDate
                   ), 0) AS sales_out_qty,
                   COALESCE((
                       SELECT SUM(im.quantity_base)
                       FROM inventory_movements im
                       WHERE im.warehouse_id = :whId
                         AND im.product_id = p.id
                         AND im.direction = -1
                         AND im.movement_type IN ('ADJUST_OUT', 'SUPPLIER_RETURN', 'VOID_REVERSAL')
                         AND (im.created_at AT TIME ZONE 'America/Lima')::date BETWEEN :startDate AND :endDate
                   ), 0) AS writeoffs_out_qty
            FROM products p
            JOIN units_of_measure u ON u.id = p.base_unit_id
            WHERE p.is_psychotropic = TRUE
            ORDER BY p.name ASC
            """)
                .param("whId", whId)
                .param("startDate", startDate)
                .param("endDate", endDate)
                .query()
                .listOfRows();

        List<Map<String, Object>> enrichedRows = new ArrayList<>();
        for (Map<String, Object> r : balanceRows) {
            int init = ((Number) r.get("initial_balance")).intValue();
            int entries = ((Number) r.get("entries_qty")).intValue();
            int salesOut = ((Number) r.get("sales_out_qty")).intValue();
            int writeoffs = ((Number) r.get("writeoffs_out_qty")).intValue();
            int finalBal = init + entries - salesOut - writeoffs;

            Map<String, Object> row = new LinkedHashMap<>(r);
            row.put("final_balance", finalBal);
            enrichedRows.add(row);
        }

        List<Map<String, Object>> prescriptions = jdbc.sql("""
            SELECT pr.id, (s.created_at AT TIME ZONE 'America/Lima')::date AS issue_date,
                   (TRIM(s.series) || '-' || LPAD(s.number::text, 8, '0')) AS sale_document,
                   p.sku, p.name AS product_name,
                   si.quantity_base, si.unit_label,
                   d.cmp_number, d.full_name AS doctor_name,
                   pr.prescription_code, pr.patient_name, COALESCE(pr.patient_doc_number, '') AS patient_doc_number
            FROM psychotropic_register pr
            JOIN sale_items si ON si.id = pr.sale_item_id
            JOIN sales s ON s.id = si.sale_id
            JOIN products p ON p.id = si.product_id
            JOIN doctors d ON d.id = pr.doctor_id
            WHERE s.warehouse_id = :whId
              AND s.status <> 'VOIDED'
              AND (s.created_at AT TIME ZONE 'America/Lima')::date BETWEEN :startDate AND :endDate
            ORDER BY s.created_at ASC, pr.id ASC
            """)
                .param("whId", whId)
                .param("startDate", startDate)
                .param("endDate", endDate)
                .query()
                .listOfRows();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("year", year);
        result.put("quarter", quarter);
        result.put("startDate", startDate.toString());
        result.put("endDate", endDate.toString());
        result.put("balanceRows", enrichedRows);
        result.put("prescriptions", prescriptions);
        return result;
    }

    public byte[] exportPsychotropicQuarterlyBalanceExcel(Long warehouseId, Integer year, Integer quarter) throws Exception {
        Map<String, Object> report = getPsychotropicQuarterlyBalance(warehouseId, year, quarter);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) report.get("balanceRows");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> prescriptions = (List<Map<String, Object>>) report.get("prescriptions");

        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle hdrStyle = boldStyle(wb);

            Sheet s1 = wb.createSheet("Balance_Trimestral_D3_D4");
            String[] h1 = {
                    "Codigo DIGEMID", "SKU", "Producto Controlado", "Reg. Sanitario", "Unidad",
                    "Saldo Inicial", "Ingresos", "Salidas Ventas/Trasl.", "Bajas/Ajustes", "Saldo Final"
            };
            writeHeaderRow(s1, h1, hdrStyle);
            int idx = 1;
            for (Map<String, Object> r : rows) {
                Row row = s1.createRow(idx++);
                row.createCell(0).setCellValue(String.valueOf(r.get("digemid_code")));
                row.createCell(1).setCellValue(String.valueOf(r.get("sku")));
                row.createCell(2).setCellValue(String.valueOf(r.get("product_name")));
                row.createCell(3).setCellValue(String.valueOf(r.get("sanitary_registration")));
                row.createCell(4).setCellValue(String.valueOf(r.get("base_unit")));
                row.createCell(5).setCellValue(((Number) r.get("initial_balance")).intValue());
                row.createCell(6).setCellValue(((Number) r.get("entries_qty")).intValue());
                row.createCell(7).setCellValue(((Number) r.get("sales_out_qty")).intValue());
                row.createCell(8).setCellValue(((Number) r.get("writeoffs_out_qty")).intValue());
                row.createCell(9).setCellValue(((Number) r.get("final_balance")).intValue());
            }
            autoSizeColumns(s1, h1.length);

            Sheet s2 = wb.createSheet("Anexo_Recetas_Psicotropicos");
            String[] h2 = {
                    "Fecha", "Comprobante", "SKU", "Producto", "Cant. Base",
                    "Unidad", "CMP", "Medico", "Nro Receta", "Paciente", "Doc. Paciente"
            };
            writeHeaderRow(s2, h2, hdrStyle);
            idx = 1;
            for (Map<String, Object> p : prescriptions) {
                Row row = s2.createRow(idx++);
                row.createCell(0).setCellValue(String.valueOf(p.get("issue_date")));
                row.createCell(1).setCellValue(String.valueOf(p.get("sale_document")));
                row.createCell(2).setCellValue(String.valueOf(p.get("sku")));
                row.createCell(3).setCellValue(String.valueOf(p.get("product_name")));
                row.createCell(4).setCellValue(((Number) p.get("quantity_base")).intValue());
                row.createCell(5).setCellValue(String.valueOf(p.get("unit_label")));
                row.createCell(6).setCellValue(String.valueOf(p.get("cmp_number")));
                row.createCell(7).setCellValue(String.valueOf(p.get("doctor_name")));
                row.createCell(8).setCellValue(String.valueOf(p.get("prescription_code")));
                row.createCell(9).setCellValue(String.valueOf(p.get("patient_name")));
                row.createCell(10).setCellValue(String.valueOf(p.get("patient_doc_number")));
            }
            autoSizeColumns(s2, h2.length);

            wb.write(out);
            return out.toByteArray();
        }
    }

    // =========================================================================
    // 3. FARMACOVIGILANCIA Y TECNOVIGILANCIA (eReporting DIGEMID / CENAFyT)
    // =========================================================================

    public List<Map<String, Object>> listPharmacovigilance(Long branchId) {
        Long bId = branchId != null ? branchId : 1L;
        return jdbc.sql("""
            SELECT pv.id, pv.branch_id, pv.report_type, pv.event_date,
                   pv.patient_initials, pv.patient_age, pv.patient_sex,
                   pv.product_id, pv.product_name_snapshot, pv.lot_code, pv.sanitary_registration,
                   pv.severity, pv.adverse_event_description, pv.action_taken,
                   pv.ereporting_code, pv.status, pv.reported_at, pv.created_at,
                   COALESCE(u.username, 'sistema') AS created_by_username
            FROM pharmacovigilance_reports pv
            LEFT JOIN users u ON u.id = pv.created_by
            WHERE pv.branch_id = :bId
            ORDER BY pv.event_date DESC, pv.id DESC
            """).param("bId", bId).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> createPharmacovigilance(
            Long branchId,
            String reportType,
            LocalDate eventDate,
            String patientInitials,
            Integer patientAge,
            String patientSex,
            Long productId,
            String productNameSnapshot,
            String lotCode,
            String sanitaryRegistration,
            String severity,
            String adverseEventDescription,
            String actionTaken,
            String ereportingCode,
            String status,
            Long userId
    ) {
        Long bId = branchId != null ? branchId : 1L;
        Long effectiveUser = userId != null ? userId : 1L;
        String cleanType = normalizeEnum(reportType, ALLOWED_PHARMA_TYPES, "Tipo de vigilancia inválido (use SRAM o TECNOVIGILANCIA).");
        String cleanSeverity = normalizeEnum(severity != null ? severity : "LEVE", ALLOWED_SEVERITIES, "Gravedad inválida (LEVE, MODERADA o GRAVE).");
        String cleanStatus = normalizeEnum(status != null ? status : "BORRADOR", ALLOWED_PHARMA_STATUSES, "Estado inválido (BORRADOR, NOTIFICADO o SEGUIMIENTO).");

        if (eventDate == null) {
            throw new BusinessException("La fecha del evento adverso es obligatoria.");
        }
        String cleanInitials = patientInitials != null ? patientInitials.trim().toUpperCase() : "";
        if (cleanInitials.isBlank() || cleanInitials.length() > 20) {
            throw new BusinessException("Las iniciales del paciente son obligatorias (máximo 20 caracteres, sin nombre completo).");
        }
        if (adverseEventDescription == null || adverseEventDescription.isBlank()) {
            throw new BusinessException("La descripción de la sospecha de reacción o incidente adverso es obligatoria.");
        }
        String cleanSex = blankToNull(patientSex);
        if (cleanSex != null) {
            cleanSex = cleanSex.toUpperCase();
            if (!List.of("M", "F", "NO_ESP").contains(cleanSex)) {
                throw new BusinessException("Sexo inválido (M, F o NO_ESP).");
            }
        }
        if (patientAge != null && (patientAge < 0 || patientAge > 120)) {
            throw new BusinessException("La edad del paciente debe estar entre 0 y 120 años.");
        }

        String resolvedName = blankToNull(productNameSnapshot);
        String resolvedSanitary = blankToNull(sanitaryRegistration);
        if (productId != null) {
            Map<String, Object> prod = jdbc.sql("""
                SELECT name, sanitary_registration FROM products WHERE id = :pId
                """).param("pId", productId).query().listOfRows().stream().findFirst()
                    .orElseThrow(() -> new BusinessException("Producto no encontrado: #" + productId));
            if (resolvedName == null) {
                resolvedName = String.valueOf(prod.get("name"));
            }
            if (resolvedSanitary == null && prod.get("sanitary_registration") != null) {
                resolvedSanitary = String.valueOf(prod.get("sanitary_registration"));
            }
        }
        if (resolvedName == null) {
            throw new BusinessException("Debe seleccionar o ingresar el nombre del medicamento o dispositivo.");
        }

        boolean isNotified = "NOTIFICADO".equals(cleanStatus);
        Long id = jdbc.sql("""
            INSERT INTO pharmacovigilance_reports (
                branch_id, report_type, event_date, patient_initials, patient_age, patient_sex,
                product_id, product_name_snapshot, lot_code, sanitary_registration,
                severity, adverse_event_description, action_taken, ereporting_code, status,
                reported_at, created_by
            ) VALUES (
                :bId, :rType, :evDate, :initials, :age, :sex,
                :pId, :pName, :lotCode, :sanitary,
                :severity, :desc, :actionTaken, :eRep, :status,
                CASE WHEN :isNotified THEN now() ELSE NULL END, :userId
            ) RETURNING id
            """)
                .param("bId", bId)
                .param("rType", cleanType)
                .param("evDate", eventDate)
                .param("initials", cleanInitials)
                .param("age", patientAge)
                .param("sex", cleanSex)
                .param("pId", productId)
                .param("pName", resolvedName.toUpperCase())
                .param("lotCode", blankToNull(lotCode))
                .param("sanitary", resolvedSanitary)
                .param("severity", cleanSeverity)
                .param("desc", adverseEventDescription.trim())
                .param("actionTaken", blankToNull(actionTaken))
                .param("eRep", blankToNull(ereportingCode))
                .param("status", cleanStatus)
                .param("isNotified", isNotified)
                .param("userId", effectiveUser)
                .query(Long.class)
                .single();

        auditService.recordAudit(effectiveUser, effectiveUser, "PHARMACOVIGILANCE_CREATED",
                "pharmacovigilance_reports", id, null,
                Map.of("reportType", cleanType, "severity", cleanSeverity, "status", cleanStatus));

        return Map.of("id", id, "status", "CREATED");
    }

    @Transactional
    public Map<String, Object> updatePharmacovigilance(
            Long id,
            String severity,
            String adverseEventDescription,
            String actionTaken,
            String ereportingCode,
            String status,
            Long userId
    ) {
        Map<String, Object> cur = jdbc.sql("""
            SELECT id, severity, status, reported_at
            FROM pharmacovigilance_reports WHERE id = :id FOR UPDATE
            """).param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessException("Reporte de farmacovigilancia no encontrado: #" + id));

        String nextSeverity = severity != null
                ? normalizeEnum(severity, ALLOWED_SEVERITIES, "Gravedad inválida.")
                : String.valueOf(cur.get("severity"));
        String nextStatus = status != null
                ? normalizeEnum(status, ALLOWED_PHARMA_STATUSES, "Estado inválido.")
                : String.valueOf(cur.get("status"));

        jdbc.sql("""
            UPDATE pharmacovigilance_reports
            SET severity = :severity,
                adverse_event_description = COALESCE(:desc, adverse_event_description),
                action_taken = COALESCE(:actionTaken, action_taken),
                ereporting_code = COALESCE(:eRep, ereporting_code),
                status = :status,
                reported_at = CASE WHEN :status = 'NOTIFICADO' AND reported_at IS NULL THEN now() ELSE reported_at END
            WHERE id = :id
            """)
                .param("severity", nextSeverity)
                .param("desc", blankToNull(adverseEventDescription))
                .param("actionTaken", blankToNull(actionTaken))
                .param("eRep", blankToNull(ereportingCode))
                .param("status", nextStatus)
                .param("id", id)
                .update();

        Long effectiveUser = userId != null ? userId : 1L;
        auditService.recordAudit(effectiveUser, effectiveUser, "PHARMACOVIGILANCE_UPDATED",
                "pharmacovigilance_reports", id,
                Map.of("status", cur.get("status"), "severity", cur.get("severity")),
                Map.of("status", nextStatus, "severity", nextSeverity));

        return Map.of("id", id, "status", "UPDATED");
    }

    public byte[] exportPharmacovigilanceExcel(Long branchId) throws Exception {
        List<Map<String, Object>> rows = listPharmacovigilance(branchId);
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Farmacovigilancia_CENAFyT");
            CellStyle hdrStyle = boldStyle(wb);
            String[] headers = {
                    "ID", "Tipo", "Fecha Evento", "Iniciales Pac.", "Edad", "Sexo",
                    "Producto / Dispositivo", "Lote", "Reg. Sanitario", "Gravedad",
                    "Descripcion Evento", "Accion Tomada", "Cod. eReporting", "Estado"
            };
            writeHeaderRow(sheet, headers, hdrStyle);
            int idx = 1;
            for (Map<String, Object> r : rows) {
                Row row = sheet.createRow(idx++);
                row.createCell(0).setCellValue(((Number) r.get("id")).longValue());
                row.createCell(1).setCellValue(str(r.get("report_type")));
                row.createCell(2).setCellValue(str(r.get("event_date")));
                row.createCell(3).setCellValue(str(r.get("patient_initials")));
                row.createCell(4).setCellValue(r.get("patient_age") != null ? String.valueOf(r.get("patient_age")) : "");
                row.createCell(5).setCellValue(str(r.get("patient_sex")));
                row.createCell(6).setCellValue(str(r.get("product_name_snapshot")));
                row.createCell(7).setCellValue(str(r.get("lot_code")));
                row.createCell(8).setCellValue(str(r.get("sanitary_registration")));
                row.createCell(9).setCellValue(str(r.get("severity")));
                row.createCell(10).setCellValue(str(r.get("adverse_event_description")));
                row.createCell(11).setCellValue(str(r.get("action_taken")));
                row.createCell(12).setCellValue(str(r.get("ereporting_code")));
                row.createCell(13).setCellValue(str(r.get("status")));
            }
            autoSizeColumns(sheet, headers.length);
            wb.write(out);
            return out.toByteArray();
        }
    }

    // =========================================================================
    // 4. SALDOS DESCARTABLES Y BAJAS (DIRIS / DIRESA / GERESA)
    // =========================================================================

    public Map<String, Object> getDisposalsOverview(Long branchId, Long warehouseId) {
        Long bId = branchId != null ? branchId : 1L;
        Long whId = warehouseId != null ? warehouseId : 1L;

        List<Map<String, Object>> candidates = jdbc.sql("""
            SELECT ls.warehouse_id, ls.lot_id, l.product_id, p.sku, p.name AS product_name,
                   p.is_psychotropic AS is_controlled,
                   l.lot_code, l.expiration_date, ls.stock_base, ls.status,
                   (l.expiration_date - CURRENT_DATE) AS days_to_expire
            FROM lot_stock ls
            JOIN lots l ON l.id = ls.lot_id
            JOIN products p ON p.id = l.product_id
            WHERE ls.warehouse_id = :whId
              AND ls.stock_base > 0
              AND (l.expiration_date < CURRENT_DATE OR ls.status IN ('EXPIRED', 'QUARANTINE'))
            ORDER BY l.expiration_date ASC, p.name ASC
            """).param("whId", whId).query().listOfRows();

        List<Map<String, Object>> records = jdbc.sql("""
            SELECT dr.id, dr.branch_id, dr.warehouse_id, dr.disposal_type,
                   dr.product_id, p.sku, p.name AS product_name,
                   dr.lot_id, dr.lot_code_snapshot, dr.expiration_date_snapshot,
                   dr.quantity_base, dr.is_controlled, dr.reason, dr.act_number,
                   dr.entity_name, dr.status, dr.disposal_date, dr.created_at,
                   COALESCE(u1.username, 'sistema') AS created_by_username,
                   COALESCE(u2.username, '') AS authorized_by_username
            FROM disposal_records dr
            JOIN products p ON p.id = dr.product_id
            LEFT JOIN users u1 ON u1.id = dr.created_by
            LEFT JOIN users u2 ON u2.id = dr.authorized_by
            WHERE dr.branch_id = :bId
            ORDER BY dr.disposal_date DESC, dr.id DESC
            """).param("bId", bId).query().listOfRows();

        return Map.of("candidates", candidates, "records", records);
    }

    @Transactional
    public Map<String, Object> createDisposal(
            Long branchId,
            Long warehouseId,
            String disposalType,
            Long productId,
            Long lotId,
            Integer quantityBase,
            String reason,
            String actNumber,
            String entityName,
            String status,
            LocalDate disposalDate,
            boolean deductStock,
            String supervisorPin,
            Long userId
    ) {
        Long bId = branchId != null ? branchId : 1L;
        Long whId = warehouseId != null ? warehouseId : 1L;
        Long effectiveUser = userId != null ? userId : 1L;
        String cleanType = normalizeEnum(disposalType, ALLOWED_DISPOSAL_TYPES, "Tipo de baja o saldo descartable inválido.");
        String cleanStatus = normalizeEnum(status != null ? status : "PENDIENTE", ALLOWED_DISPOSAL_STATUSES, "Estado inválido (PENDIENTE, ENTREGADO_DIRIS o DESTRUIDO).");

        if (productId == null) {
            throw new BusinessException("Debe seleccionar un producto.");
        }
        if (quantityBase == null || quantityBase <= 0) {
            throw new BusinessException("La cantidad de unidades base a dar de baja debe ser mayor a 0.");
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("El motivo de la baja o saldo descartable es obligatorio.");
        }

        Map<String, Object> prod = jdbc.sql("""
            SELECT id, is_psychotropic FROM products WHERE id = :pId
            """).param("pId", productId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessException("Producto no encontrado: #" + productId));
        boolean isControlled = Boolean.TRUE.equals(prod.get("is_psychotropic"));

        String lotCodeSnap = null;
        java.sql.Date expSnap = null;
        if (lotId != null) {
            Map<String, Object> lotRow = jdbc.sql("""
                SELECT id, product_id, lot_code, expiration_date FROM lots WHERE id = :lotId
                """).param("lotId", lotId).query().listOfRows().stream().findFirst()
                    .orElseThrow(() -> new BusinessException("Lote no encontrado: #" + lotId));
            if (((Number) lotRow.get("product_id")).longValue() != productId) {
                throw new BusinessException("El lote seleccionado no corresponde al producto.");
            }
            lotCodeSnap = String.valueOf(lotRow.get("lot_code"));
            expSnap = (java.sql.Date) lotRow.get("expiration_date");
        }

        Long authorizedById = null;
        if (deductStock) {
            if (lotId == null) {
                throw new BusinessException("Para descontar stock de inventario debe seleccionar un lote específico.");
            }
            if (supervisorPin == null || supervisorPin.isBlank()) {
                throw new BusinessException("Ingrese el PIN de supervisor para autorizar la salida de inventario por baja.");
            }
            authorizedById = auditService.verifySupervisorPin(supervisorPin);
            inventoryFefoService.registerAdjustment(new InventoryFefoService.CreateAdjustmentRequest(
                    whId,
                    "OUT_09",
                    blankToNull(actNumber),
                    "BAJA DIGEMID (" + cleanType + "): " + reason.trim(),
                    effectiveUser,
                    supervisorPin,
                    List.of(new InventoryFefoService.AdjustmentItemRequest(
                            productId, lotId, null, null, quantityBase, null
                    ))
            ));
        }

        LocalDate effDate = disposalDate != null ? disposalDate : LocalDate.now(LIMA_ZONE);
        Long id = jdbc.sql("""
            INSERT INTO disposal_records (
                branch_id, warehouse_id, disposal_type, product_id, lot_id,
                lot_code_snapshot, expiration_date_snapshot, quantity_base, is_controlled,
                reason, act_number, entity_name, status, disposal_date, authorized_by, created_by
            ) VALUES (
                :bId, :whId, :dType, :pId, :lotId,
                :lotCode, :expDate, :qty, :controlled,
                :reason, :actNum, :entity, :status, :dispDate, :authBy, :userId
            ) RETURNING id
            """)
                .param("bId", bId)
                .param("whId", whId)
                .param("dType", cleanType)
                .param("pId", productId)
                .param("lotId", lotId)
                .param("lotCode", lotCodeSnap)
                .param("expDate", expSnap != null ? expSnap.toLocalDate() : null)
                .param("qty", quantityBase)
                .param("controlled", isControlled)
                .param("reason", reason.trim())
                .param("actNum", blankToNull(actNumber))
                .param("entity", blankToNull(entityName))
                .param("status", cleanStatus)
                .param("dispDate", effDate)
                .param("authBy", authorizedById)
                .param("userId", effectiveUser)
                .query(Long.class)
                .single();

        auditService.recordAudit(effectiveUser, authorizedById != null ? authorizedById : effectiveUser,
                "DISPOSAL_CREATED", "disposal_records", id, null,
                Map.of("disposalType", cleanType, "productId", productId, "quantityBase", quantityBase, "deductStock", deductStock));

        return Map.of("id", id, "status", "CREATED");
    }

    @Transactional
    public Map<String, Object> updateDisposal(
            Long id,
            String actNumber,
            String entityName,
            String status,
            LocalDate disposalDate,
            Long userId
    ) {
        Map<String, Object> cur = jdbc.sql("SELECT id, status FROM disposal_records WHERE id = :id FOR UPDATE")
                .param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessException("Acta de baja no encontrada: #" + id));

        String nextStatus = status != null
                ? normalizeEnum(status, ALLOWED_DISPOSAL_STATUSES, "Estado de baja inválido.")
                : String.valueOf(cur.get("status"));

        jdbc.sql("""
            UPDATE disposal_records
            SET act_number = COALESCE(:actNum, act_number),
                entity_name = COALESCE(:entity, entity_name),
                status = :status,
                disposal_date = COALESCE(:dispDate, disposal_date)
            WHERE id = :id
            """)
                .param("actNum", blankToNull(actNumber))
                .param("entity", blankToNull(entityName))
                .param("status", nextStatus)
                .param("dispDate", disposalDate)
                .param("id", id)
                .update();

        Long effectiveUser = userId != null ? userId : 1L;
        auditService.recordAudit(effectiveUser, effectiveUser, "DISPOSAL_UPDATED",
                "disposal_records", id, Map.of("status", cur.get("status")), Map.of("status", nextStatus));
        return Map.of("id", id, "status", "UPDATED");
    }

    @SuppressWarnings("unchecked")
    public byte[] exportDisposalsExcel(Long branchId, Long warehouseId) throws Exception {
        Map<String, Object> overview = getDisposalsOverview(branchId, warehouseId);
        List<Map<String, Object>> records = (List<Map<String, Object>>) overview.get("records");
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) overview.get("candidates");

        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle hdrStyle = boldStyle(wb);

            Sheet s1 = wb.createSheet("Actas_Baja_Saldos");
            String[] h1 = {
                    "ID", "Fecha", "Tipo Baja", "SKU", "Producto", "Controlado",
                    "Lote", "Vencimiento", "Cant. Base", "Motivo", "Nro Acta", "Entidad", "Estado"
            };
            writeHeaderRow(s1, h1, hdrStyle);
            int idx = 1;
            for (Map<String, Object> r : records) {
                Row row = s1.createRow(idx++);
                row.createCell(0).setCellValue(((Number) r.get("id")).longValue());
                row.createCell(1).setCellValue(str(r.get("disposal_date")));
                row.createCell(2).setCellValue(str(r.get("disposal_type")));
                row.createCell(3).setCellValue(str(r.get("sku")));
                row.createCell(4).setCellValue(str(r.get("product_name")));
                row.createCell(5).setCellValue(Boolean.TRUE.equals(r.get("is_controlled")) ? "SI" : "NO");
                row.createCell(6).setCellValue(str(r.get("lot_code_snapshot")));
                row.createCell(7).setCellValue(str(r.get("expiration_date_snapshot")));
                row.createCell(8).setCellValue(((Number) r.get("quantity_base")).intValue());
                row.createCell(9).setCellValue(str(r.get("reason")));
                row.createCell(10).setCellValue(str(r.get("act_number")));
                row.createCell(11).setCellValue(str(r.get("entity_name")));
                row.createCell(12).setCellValue(str(r.get("status")));
            }
            autoSizeColumns(s1, h1.length);

            Sheet s2 = wb.createSheet("Lotes_Vencidos_Cuarentena");
            String[] h2 = {"SKU", "Producto", "Controlado", "Lote", "Vencimiento", "Stock Base", "Estado Lote"};
            writeHeaderRow(s2, h2, hdrStyle);
            idx = 1;
            for (Map<String, Object> c : candidates) {
                Row row = s2.createRow(idx++);
                row.createCell(0).setCellValue(str(c.get("sku")));
                row.createCell(1).setCellValue(str(c.get("product_name")));
                row.createCell(2).setCellValue(Boolean.TRUE.equals(c.get("is_controlled")) ? "SI" : "NO");
                row.createCell(3).setCellValue(str(c.get("lot_code")));
                row.createCell(4).setCellValue(str(c.get("expiration_date")));
                row.createCell(5).setCellValue(((Number) c.get("stock_base")).intValue());
                row.createCell(6).setCellValue(str(c.get("status")));
            }
            autoSizeColumns(s2, h2.length);

            wb.write(out);
            return out.toByteArray();
        }
    }

    // =========================================================================
    // 5. CAMBIOS ADMINISTRATIVOS (DIRIS / DIRESA / GERESA)
    // =========================================================================

    public List<Map<String, Object>> listAdminChanges(Long branchId) {
        Long bId = branchId != null ? branchId : 1L;
        return jdbc.sql("""
            SELECT ac.id, ac.branch_id, ac.change_type, ac.effective_date,
                   ac.entity_name, ac.expedient_number, ac.qf_name, ac.qf_cqfp,
                   ac.summary, ac.status, ac.created_at,
                   COALESCE(u.username, 'sistema') AS created_by_username
            FROM admin_regulatory_changes ac
            LEFT JOIN users u ON u.id = ac.created_by
            WHERE ac.branch_id = :bId
            ORDER BY ac.effective_date DESC, ac.id DESC
            """).param("bId", bId).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> createAdminChange(
            Long branchId,
            String changeType,
            LocalDate effectiveDate,
            String entityName,
            String expedientNumber,
            String qfName,
            String qfCqfp,
            String summary,
            String status,
            Long userId
    ) {
        Long bId = branchId != null ? branchId : 1L;
        Long effectiveUser = userId != null ? userId : 1L;
        String cleanType = normalizeEnum(changeType, ALLOWED_CHANGE_TYPES, "Tipo de cambio administrativo inválido.");
        String cleanStatus = normalizeEnum(status != null ? status : "PENDIENTE", ALLOWED_CHANGE_STATUSES, "Estado inválido (PENDIENTE, PRESENTADO o APROBADO).");
        if (effectiveDate == null) {
            throw new BusinessException("La fecha efectiva del cambio administrativo es obligatoria.");
        }
        if (entityName == null || entityName.isBlank()) {
            throw new BusinessException("Debe indicar la entidad (DIRIS, DIRESA o GERESA).");
        }
        if (summary == null || summary.isBlank()) {
            throw new BusinessException("El detalle o sustento de la comunicación es obligatorio.");
        }

        Long id = jdbc.sql("""
            INSERT INTO admin_regulatory_changes (
                branch_id, change_type, effective_date, entity_name, expedient_number,
                qf_name, qf_cqfp, summary, status, created_by
            ) VALUES (
                :bId, :cType, :effDate, :entity, :expNum,
                :qfName, :qfCqfp, :summary, :status, :userId
            ) RETURNING id
            """)
                .param("bId", bId)
                .param("cType", cleanType)
                .param("effDate", effectiveDate)
                .param("entity", entityName.trim())
                .param("expNum", blankToNull(expedientNumber))
                .param("qfName", blankToNull(qfName))
                .param("qfCqfp", blankToNull(qfCqfp))
                .param("summary", summary.trim())
                .param("status", cleanStatus)
                .param("userId", effectiveUser)
                .query(Long.class)
                .single();

        auditService.recordAudit(effectiveUser, effectiveUser, "ADMIN_REG_CHANGE_CREATED",
                "admin_regulatory_changes", id, null,
                Map.of("changeType", cleanType, "entityName", entityName.trim(), "status", cleanStatus));

        return Map.of("id", id, "status", "CREATED");
    }

    @Transactional
    public Map<String, Object> updateAdminChange(
            Long id,
            String expedientNumber,
            String status,
            String summary,
            Long userId
    ) {
        Map<String, Object> cur = jdbc.sql("SELECT id, status FROM admin_regulatory_changes WHERE id = :id FOR UPDATE")
                .param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessException("Registro de cambio administrativo no encontrado: #" + id));

        String nextStatus = status != null
                ? normalizeEnum(status, ALLOWED_CHANGE_STATUSES, "Estado inválido.")
                : String.valueOf(cur.get("status"));

        jdbc.sql("""
            UPDATE admin_regulatory_changes
            SET expedient_number = COALESCE(:expNum, expedient_number),
                status = :status,
                summary = COALESCE(:summary, summary)
            WHERE id = :id
            """)
                .param("expNum", blankToNull(expedientNumber))
                .param("status", nextStatus)
                .param("summary", blankToNull(summary))
                .param("id", id)
                .update();

        Long effectiveUser = userId != null ? userId : 1L;
        auditService.recordAudit(effectiveUser, effectiveUser, "ADMIN_REG_CHANGE_UPDATED",
                "admin_regulatory_changes", id, Map.of("status", cur.get("status")), Map.of("status", nextStatus));
        return Map.of("id", id, "status", "UPDATED");
    }

    public byte[] exportAdminChangesExcel(Long branchId) throws Exception {
        List<Map<String, Object>> rows = listAdminChanges(branchId);
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Cambios_Administrativos_DIRIS");
            CellStyle hdrStyle = boldStyle(wb);
            String[] headers = {
                    "ID", "Tipo Cambio", "Fecha Efectiva", "Entidad (DIRIS/DIRESA)",
                    "Nro Expediente", "Quimico Farmaceutico", "CQFP", "Detalle", "Estado"
            };
            writeHeaderRow(sheet, headers, hdrStyle);
            int idx = 1;
            for (Map<String, Object> r : rows) {
                Row row = sheet.createRow(idx++);
                row.createCell(0).setCellValue(((Number) r.get("id")).longValue());
                row.createCell(1).setCellValue(str(r.get("change_type")));
                row.createCell(2).setCellValue(str(r.get("effective_date")));
                row.createCell(3).setCellValue(str(r.get("entity_name")));
                row.createCell(4).setCellValue(str(r.get("expedient_number")));
                row.createCell(5).setCellValue(str(r.get("qf_name")));
                row.createCell(6).setCellValue(str(r.get("qf_cqfp")));
                row.createCell(7).setCellValue(str(r.get("summary")));
                row.createCell(8).setCellValue(str(r.get("status")));
            }
            autoSizeColumns(sheet, headers.length);
            wb.write(out);
            return out.toByteArray();
        }
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    private static String normalizeEnum(String raw, List<String> allowed, String errorMsg) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(errorMsg);
        }
        String clean = raw.trim().toUpperCase();
        if (!allowed.contains(clean)) {
            throw new BusinessException(errorMsg);
        }
        return clean;
    }

    private static String blankToNull(String val) {
        return (val == null || val.isBlank()) ? null : val.trim();
    }

    private static String str(Object val) {
        return val == null ? "" : String.valueOf(val);
    }

    private static CellStyle boldStyle(Workbook wb) {
        CellStyle style = wb.createCellStyle();
        Font font = wb.createFont();
        font.setBold(true);
        style.setFont(font);
        return style;
    }

    private static void writeHeaderRow(Sheet sheet, String[] headers, CellStyle style) {
        Row row = sheet.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            Cell cell = row.createCell(i);
            cell.setCellValue(headers[i]);
            cell.setCellStyle(style);
        }
    }

    private static void autoSizeColumns(Sheet sheet, int count) {
        for (int i = 0; i < count; i++) {
            sheet.autoSizeColumn(i);
        }
    }
}
