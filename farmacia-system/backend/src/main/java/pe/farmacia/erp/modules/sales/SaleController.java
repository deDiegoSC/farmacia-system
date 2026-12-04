package pe.farmacia.erp.modules.sales;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;
import pe.farmacia.erp.common.SupervisorAuditService;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.billing.UblXmlGenerator;
import pe.farmacia.erp.modules.inventory.InventoryFefoService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/sales")
public class SaleController {

    private final JdbcClient jdbc;
    private final InventoryFefoService inventoryService;
    private final SupervisorAuditService auditService;
    private final UblXmlGenerator ublXmlGenerator;

    public SaleController(
            JdbcClient jdbc,
            InventoryFefoService inventoryService,
            SupervisorAuditService auditService,
            UblXmlGenerator ublXmlGenerator
    ) {
        this.jdbc = jdbc;
        this.inventoryService = inventoryService;
        this.auditService = auditService;
        this.ublXmlGenerator = ublXmlGenerator;
    }

    public record SaleItemReq(
            Long productId,
            Long presentationId,
            Integer quantityDisplay,
            BigDecimal discountAmount,
            Long doctorId,
            String prescriptionCode,
            String patientName,
            String patientDocNumber
    ) {}

    public record PaymentReq(
            String paymentMethod, // CASH, YAPE, PLIN, CARD_POS, TRANSFER, CREDIT
            BigDecimal amount,
            BigDecimal cashReceived,
            BigDecimal cashChange,
            String referenceCode
    ) {}

    public record CreateSaleReq(
            Long branchId,
            Long warehouseId,
            Long cashSessionId,
            Long orderId,
            String docType, // BOLETA, FACTURA, NOTA_VENTA
            Long customerId,
            Long sellerId,
            Long cashierId,
            String idempotencyKey,
            List<SaleItemReq> items,
            List<PaymentReq> payments
    ) {}

    @GetMapping
    @PreAuthorize("hasAnyAuthority('POS_SELL','POS_ORDER','REPORTS_VIEW','SUNAT_MANAGE')")
    public List<Map<String, Object>> listRecentSales() {
        return jdbc.sql("""
            SELECT s.id, s.doc_type, s.series, s.number,
                   (s.series || '-' || LPAD(s.number::text, 8, '0')) AS full_document,
                   s.taxable_amount, s.exempt_amount, s.igv_amount, s.discount_total, s.total,
                   s.status, s.created_at,
                   c.full_name AS customer_name, c.doc_number AS customer_doc,
                   u.full_name AS cashier_name,
                   COALESCE((
                       SELECT STRING_AGG(sil_l.lot_code || ':' || sil.quantity_base, ' | ')
                       FROM sale_items si
                       JOIN sale_item_lots sil ON sil.sale_item_id = si.id
                       JOIN lots sil_l ON sil_l.id = sil.lot_id
                       WHERE si.sale_id = s.id
                   ), '') AS lots_consumed_summary
            FROM sales s
            JOIN customers c ON c.id = s.customer_id
            JOIN users u ON u.id = s.cashier_id
            ORDER BY s.id DESC
            LIMIT 50
            """).query().listOfRows();
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POS_SELL')")
    @Transactional
    public Map<String, Object> processSale(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyHeader,
            @RequestBody CreateSaleReq req
    ) {
        if (req.items() == null || req.items().isEmpty()) {
            throw new BusinessException("La venta debe contener al menos un producto.");
        }
        String idemKey = (idempotencyHeader != null && !idempotencyHeader.isBlank())
                ? idempotencyHeader.trim()
                : (req.idempotencyKey() != null && !req.idempotencyKey().isBlank() ? req.idempotencyKey().trim() : null);

        // Regla #3 sales-transaction-flow: Idempotencia (un reintento por corte de red no duplica la venta)
        if (idemKey != null) {
            Optional<Map<String, Object>> existingSale = jdbc.sql("""
                SELECT id, doc_type, (series || '-' || LPAD(number::text, 8, '0')) AS document_number,
                       total, igv_amount, status
                FROM sales
                WHERE idempotency_key = :key
                """)
                    .param("key", idemKey)
                    .query()
                    .listOfRows()
                    .stream()
                    .findFirst();

            if (existingSale.isPresent()) {
                Map<String, Object> ex = existingSale.get();
                return Map.of(
                        "id", ex.get("id"),
                        "documentNumber", ex.get("document_number"),
                        "docType", ex.get("doc_type"),
                        "total", ex.get("total"),
                        "igv", ex.get("igv_amount"),
                        "status", ex.get("status"),
                        "idempotentReplay", true
                );
            }
        }

        Long branchId = req.branchId() != null ? req.branchId() : 1L;
        Long whId = req.warehouseId() != null ? req.warehouseId() : 1L;
        Long cashSessionId = req.cashSessionId();
        if (cashSessionId == null) {
            cashSessionId = jdbc.sql("""
                SELECT cs.id
                FROM cash_sessions cs
                JOIN cash_registers cr ON cr.id = cs.cash_register_id
                WHERE cr.branch_id = :branchId AND cs.status = 'OPEN'
                ORDER BY cs.id DESC
                LIMIT 1
                """)
                    .param("branchId", branchId)
                    .query(Long.class)
                    .optional()
                    .orElseThrow(() -> new BusinessException("No hay un turno de caja abierto. Abra un turno en 'Clientes & Turno' antes de cobrar."));
        }
        Long customerId = req.customerId() != null ? req.customerId() : 1L;
        // Identidad real tomada del JWT autenticado, nunca confiada al cuerpo de la peticion
        Long cashierId = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        Long sellerId = cashierId;
        if (req.orderId() != null) {
            sellerId = jdbc.sql("SELECT seller_id FROM orders WHERE id = :oid")
                    .param("oid", req.orderId())
                    .query(Long.class)
                    .optional()
                    .orElse(cashierId);
        }
        String docType = req.docType() != null ? req.docType() : "BOLETA";

        // Regla #1 sales-transaction-flow: Validar turno de caja abierto
        Integer openSessionCount = jdbc.sql("SELECT COUNT(*) FROM cash_sessions WHERE id = :id AND status = 'OPEN'")
                .param("id", cashSessionId)
                .query(Integer.class)
                .single();
        if (openSessionCount == 0) {
            throw new BusinessException("No se puede cobrar: el turno de caja #" + cashSessionId + " está cerrado. Abra un nuevo turno en 'Clientes & Turno'.");
        }

        // Regla #1 inventory-fefo-concurrency: Bloquear stock_balances ordenado por product_id para evitar deadlocks
        List<Long> sortedProductIds = req.items().stream()
                .map(SaleItemReq::productId)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
        for (Long pid : sortedProductIds) {
            inventoryService.lockOrCreateStockBalance(whId, pid);
        }

        // Regla #2 sales-transaction-flow: Correlativo sin saltos con UPDATE ... RETURNING
        Map<String, Object> seriesRow = jdbc.sql("""
            UPDATE document_series
            SET current_number = current_number + 1
            WHERE branch_id = :branchId AND doc_type = :docType AND is_active = TRUE
            RETURNING series, current_number
            """)
                .param("branchId", branchId)
                .param("docType", docType)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("No hay serie configurada para " + docType));

        String series = ((String) seriesRow.get("series")).trim();
        Integer number = ((Number) seriesRow.get("current_number")).intValue();
        String fullDocNum = series + "-" + String.format("%08d", number);

        Long saleId = jdbc.sql("""
            INSERT INTO sales (
                branch_id, warehouse_id, cash_session_id, order_id,
                doc_type, series, number, customer_id, seller_id, cashier_id,
                taxable_amount, exempt_amount, unaffected_amount, igv_amount, discount_total, total, status, idempotency_key
            ) VALUES (
                :bId, :wId, :csId, :ordId,
                :docType, :series, :num, :custId, :selId, :cashId,
                0, 0, 0, 0, 0, 0, 'CONFIRMED', :idemKey
            ) RETURNING id
            """)
                .param("bId", branchId)
                .param("wId", whId)
                .param("csId", cashSessionId)
                .param("ordId", req.orderId())
                .param("docType", docType)
                .param("series", series)
                .param("num", number)
                .param("custId", customerId)
                .param("selId", sellerId)
                .param("cashId", cashierId)
                .param("idemKey", idemKey)
                .query(Long.class)
                .single();

        List<MoneyAndTaxCalculator.LineTaxBreakdown> lineBreakdowns = new ArrayList<>();

        for (SaleItemReq item : req.items()) {
            Map<String, Object> prodMeta = jdbc.sql("""
                SELECT p.name, p.allow_fraction, p.tax_type_code, tt.rate AS tax_rate,
                       p.incentive_per_pack, p.is_psychotropic,
                       pp.factor_base, pp.price_incl_igv, u.code AS unit_code,
                       COALESCE(sb.avg_cost, 0.0000) AS avg_cost
                FROM products p
                JOIN tax_types tt ON tt.code = p.tax_type_code
                JOIN product_presentations pp ON pp.id = :presId AND pp.product_id = p.id
                JOIN units_of_measure u ON u.id = pp.unit_id
                LEFT JOIN stock_balances sb ON sb.product_id = p.id AND sb.warehouse_id = :whId
                WHERE p.id = :prodId
                """)
                    .param("presId", item.presentationId())
                    .param("whId", whId)
                    .param("prodId", item.productId())
                    .query()
                    .singleRow();

            boolean isPsychotropic = (Boolean) prodMeta.get("is_psychotropic");
            if (isPsychotropic && (item.doctorId() == null || item.prescriptionCode() == null || item.prescriptionCode().isBlank())) {
                throw new BusinessException("El producto " + prodMeta.get("name") + " es Psicotropico: exige Medico (CMP) y Codigo de Receta.");
            }

            int factor = ((Number) prodMeta.get("factor_base")).intValue();
            int qtyBase = item.quantityDisplay() * factor;
            BigDecimal unitPriceIncl = (BigDecimal) prodMeta.get("price_incl_igv");
            String taxTypeCode = (String) prodMeta.get("tax_type_code");
            BigDecimal taxRate = (BigDecimal) prodMeta.get("tax_rate");

            MoneyAndTaxCalculator.LineTaxBreakdown lineCalc = MoneyAndTaxCalculator.calculateSaleLine(
                    unitPriceIncl,
                    item.quantityDisplay(),
                    item.discountAmount(),
                    taxTypeCode,
                    taxRate
            );
            lineBreakdowns.add(lineCalc);

            BigDecimal avgCost = (BigDecimal) prodMeta.get("avg_cost");
            BigDecimal incentive = ((BigDecimal) prodMeta.get("incentive_per_pack"))
                    .multiply(BigDecimal.valueOf(item.quantityDisplay()));

            Long saleItemId = jdbc.sql("""
                INSERT INTO sale_items (
                    sale_id, product_id, presentation_id, unit_label,
                    quantity_display, conversion_factor, quantity_base,
                    unit_price_incl_igv, tax_type_code, tax_rate,
                    taxable_amount, igv_amount, discount_amount, line_total,
                    unit_cost_snapshot, incentive_earned
                ) VALUES (
                    :saleId, :prodId, :presId, :uLabel,
                    :qDisp, :factor, :qBase,
                    :uPrice, :tCode, :tRate,
                    :taxable, :igv, :disc, :lineTot,
                    :costSnap, :incentive
                ) RETURNING id
                """)
                    .param("saleId", saleId)
                    .param("prodId", item.productId())
                    .param("presId", item.presentationId())
                    .param("uLabel", prodMeta.get("unit_code"))
                    .param("qDisp", item.quantityDisplay())
                    .param("factor", factor)
                    .param("qBase", qtyBase)
                    .param("uPrice", unitPriceIncl)
                    .param("tCode", taxTypeCode)
                    .param("tRate", taxRate)
                    .param("taxable", lineCalc.taxableAmount().add(lineCalc.exemptAmount()).add(lineCalc.unaffectedAmount()))
                    .param("igv", lineCalc.igvAmount())
                    .param("disc", lineCalc.discountAmount())
                    .param("lineTot", lineCalc.lineTotal())
                    .param("costSnap", avgCost)
                    .param("incentive", incentive)
                    .query(Long.class)
                    .single();

            // Descuento FEFO atomico y registro en sale_item_lots (reemplazo 3FN de LOTESDET)
            List<InventoryFefoService.FefoLotAllocation> consumedLots = inventoryService.consumeFefoStock(
                    whId,
                    item.productId(),
                    qtyBase,
                    "SALE",
                    "sales",
                    saleId,
                    fullDocNum,
                    cashierId
            );

            for (InventoryFefoService.FefoLotAllocation alloc : consumedLots) {
                jdbc.sql("""
                    INSERT INTO sale_item_lots (sale_item_id, lot_id, warehouse_id, quantity_base)
                    VALUES (:siId, :lotId, :whId, :qty)
                    """)
                        .param("siId", saleItemId)
                        .param("lotId", alloc.lotId())
                        .param("whId", whId)
                        .param("qty", alloc.allocatedBase())
                        .update();
            }

            if (isPsychotropic) {
                jdbc.sql("""
                    INSERT INTO psychotropic_register (
                        sale_item_id, doctor_id, prescription_code, prescription_date, patient_name, patient_doc_number
                    ) VALUES (
                        :siId, :docId, :pCode, CURRENT_DATE, :patName, :patDoc
                    )
                    """)
                        .param("siId", saleItemId)
                        .param("docId", item.doctorId())
                        .param("pCode", item.prescriptionCode().trim())
                        .param("patName", item.patientName() != null ? item.patientName() : "PACIENTE REGISTRADO")
                        .param("patDoc", item.patientDocNumber())
                        .update();
            }
        }

        MoneyAndTaxCalculator.DocumentTotals docTotals = MoneyAndTaxCalculator.summarizeDocument(lineBreakdowns);
        BigDecimal grandTotal = docTotals.total();
        BigDecimal totalIgv = docTotals.igvAmount();

        jdbc.sql("""
            UPDATE sales
            SET taxable_amount = :taxable,
                exempt_amount = :exempt,
                unaffected_amount = :unaffected,
                igv_amount = :igv,
                discount_total = :disc,
                total = :tot
            WHERE id = :id
            """)
                .param("taxable", docTotals.taxableAmount())
                .param("exempt", docTotals.exemptAmount())
                .param("unaffected", docTotals.unaffectedAmount())
                .param("igv", docTotals.igvAmount())
                .param("disc", docTotals.discountTotal())
                .param("tot", docTotals.total())
                .param("id", saleId)
                .update();

        List<PaymentReq> payments;
        if (req.payments() == null || req.payments().isEmpty()) {
            payments = List.of(new PaymentReq("CASH", grandTotal, grandTotal, BigDecimal.ZERO, null));
        } else {
            BigDecimal paymentsSum = BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
            for (PaymentReq p : req.payments()) {
                if (p.amount() == null || p.amount().compareTo(BigDecimal.ZERO) <= 0) {
                    throw new BusinessException("Cada pago debe tener un monto positivo mayor a cero.");
                }
                paymentsSum = paymentsSum.add(p.amount().setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING));
            }
            if (paymentsSum.compareTo(grandTotal) != 0) {
                throw new BusinessException("La suma de los pagos (" + paymentsSum + ") no coincide con el total del comprobante (" + grandTotal + ").");
            }
            payments = req.payments();
        }

        for (PaymentReq pay : payments) {
            jdbc.sql("""
                INSERT INTO sale_payments (sale_id, payment_method, amount, cash_received, cash_change, reference_code)
                VALUES (:sId, :method, :amt, :rec, :chg, :ref)
                """)
                    .param("sId", saleId)
                    .param("method", pay.paymentMethod())
                    .param("amt", pay.amount())
                    .param("rec", pay.cashReceived())
                    .param("chg", pay.cashChange())
                    .param("ref", pay.referenceCode())
                    .update();

            if ("CREDIT".equals(pay.paymentMethod())) {
                jdbc.sql("""
                    INSERT INTO receivables (customer_id, sale_id, original_amount, balance, due_date, status)
                    VALUES (:cId, :sId, :amt, :amt, CURRENT_DATE + INTERVAL '30 days', 'OPEN')
                    """)
                        .param("cId", customerId)
                        .param("sId", saleId)
                        .param("amt", pay.amount())
                        .update();
            }
        }

        if (req.orderId() != null) {
            jdbc.sql("UPDATE orders SET status = 'BILLED' WHERE id = :id")
                    .param("id", req.orderId())
                    .update();
        }

        // Regla SUNAT:
        // - NOTA_VENTA nunca entra a sunat_submissions
        // - FACTURA se encola como envio individual DOCUMENT
        // - BOLETA se consolida en lote via Resumen Diario (/api/sunat/daily-summary) para evitar duplicados
        if ("FACTURA".equals(docType)) {
            String branchRuc = jdbc.sql("SELECT TRIM(ruc) FROM branches WHERE id = :id")
                    .param("id", branchId)
                    .query(String.class)
                    .optional()
                    .orElse("20600000001");
            String sunatCode = ublXmlGenerator.sunatDocTypeCode(docType);
            Long subId = jdbc.sql("""
                INSERT INTO sunat_submissions (branch_id, kind, reference_date, xml_filename, status)
                VALUES (:bId, 'DOCUMENT', CURRENT_DATE, :xml, 'PENDING')
                RETURNING id
                """)
                    .param("bId", branchId)
                    .param("xml", branchRuc + "-" + sunatCode + "-" + fullDocNum + ".xml")
                    .query(Long.class)
                    .single();

            jdbc.sql("""
                INSERT INTO sunat_submission_items (submission_id, sale_id, action)
                VALUES (:subId, :saleId, 'ADD')
                """)
                    .param("subId", subId)
                    .param("saleId", saleId)
                    .update();
        }

        return Map.of(
                "id", saleId,
                "documentNumber", fullDocNum,
                "docType", docType,
                "total", grandTotal,
                "igv", totalIgv,
                "status", "CONFIRMED"
        );
    }

    /**
     * Emite Nota de Credito / Anulacion devolviendo cada lote exacto desde sale_item_lots.
     * Exige PIN de supervisor y registra en audit_log (Regla #7 sales-transaction-flow).
     */
    @PostMapping("/{saleId}/credit-note")
    @PreAuthorize("hasAuthority('POS_VOID_SALE')")
    @Transactional
    public Map<String, Object> issueCreditNote(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long saleId,
            @RequestBody(required = false) Map<String, Object> body
    ) {
        String pin = (body != null && body.get("supervisorPin") != null) ? String.valueOf(body.get("supervisorPin")) : "";
        String reason = (body != null && body.get("reason") != null) ? String.valueOf(body.get("reason")) : "Anulacion de la operacion";
        String rawReasonCode = (body != null && body.get("reasonCode") != null) ? String.valueOf(body.get("reasonCode")).trim() : "01";
        String reasonCode = rawReasonCode.matches("[0-9]{2}") ? rawReasonCode : "01";
        Long authorizedBy = auditService.verifySupervisorPin(pin);

        Map<String, Object> orig = jdbc.sql("SELECT * FROM sales WHERE id = :id FOR UPDATE")
                .param("id", saleId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Venta no encontrada: " + saleId));

        if (!"CONFIRMED".equals(orig.get("status"))) {
            throw new BusinessException("La venta ya fue anulada o tiene Nota de Credito emitida.");
        }

        Long branchId = ((Number) orig.get("branch_id")).longValue();
        Long whId = ((Number) orig.get("warehouse_id")).longValue();
        Long cashSessionId = ((Number) orig.get("cash_session_id")).longValue();
        Long customerId = ((Number) orig.get("customer_id")).longValue();
        Long cashierId = (authUser != null && authUser.id() != null)
                ? authUser.id()
                : ((Number) orig.get("cashier_id")).longValue();
        String origDocType = String.valueOf(orig.get("doc_type"));
        String seriesPrefix = "FACTURA".equals(origDocType) ? "F%" : "B%";

        Map<String, Object> seriesRow = jdbc.sql("""
            UPDATE document_series
            SET current_number = current_number + 1
            WHERE id = (
                SELECT id FROM document_series
                WHERE branch_id = :branchId AND doc_type = 'NOTA_CREDITO' AND is_active = TRUE
                ORDER BY CASE WHEN series LIKE :pref THEN 0 ELSE 1 END, id ASC
                LIMIT 1
            )
            RETURNING series, current_number
            """)
                .param("branchId", branchId)
                .param("pref", seriesPrefix)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("No hay serie configurada para NOTA_CREDITO"));

        String ncSeries = ((String) seriesRow.get("series")).trim();
        Integer ncNumber = ((Number) seriesRow.get("current_number")).intValue();
        String ncFullDoc = ncSeries + "-" + String.format("%08d", ncNumber);

        Long ncSaleId = jdbc.sql("""
            INSERT INTO sales (
                branch_id, warehouse_id, cash_session_id,
                doc_type, series, number, customer_id, cashier_id,
                reference_sale_id, credit_note_reason,
                taxable_amount, exempt_amount, unaffected_amount, igv_amount, discount_total, total, status
            ) VALUES (
                :bId, :wId, :csId,
                'NOTA_CREDITO', :series, :num, :custId, :cashId,
                :refId, :reasonCode,
                :tax, :ex, :unaf, :igv, :disc, :tot, 'CONFIRMED'
            ) RETURNING id
            """)
                .param("bId", branchId)
                .param("wId", whId)
                .param("csId", cashSessionId)
                .param("series", ncSeries)
                .param("num", ncNumber)
                .param("custId", customerId)
                .param("cashId", cashierId)
                .param("refId", saleId)
                .param("reasonCode", reasonCode)
                .param("tax", orig.get("taxable_amount"))
                .param("ex", orig.get("exempt_amount"))
                .param("unaf", orig.get("unaffected_amount"))
                .param("igv", orig.get("igv_amount"))
                .param("disc", orig.get("discount_total"))
                .param("tot", orig.get("total"))
                .query(Long.class)
                .single();

        // Devolver exactamente a los lotes registrados en sale_item_lots
        List<Map<String, Object>> itemLots = jdbc.sql("""
            SELECT si.product_id, si.unit_cost_snapshot,
                   sil.lot_id, sil.warehouse_id, sil.quantity_base,
                   l.lot_code, l.expiration_date
            FROM sale_items si
            JOIN sale_item_lots sil ON sil.sale_item_id = si.id
            JOIN lots l ON l.id = sil.lot_id
            WHERE si.sale_id = :saleId
            ORDER BY si.product_id ASC, sil.lot_id ASC
            """)
                .param("saleId", saleId)
                .query()
                .listOfRows();

        for (Map<String, Object> il : itemLots) {
            inventoryService.addStockToLot(
                    ((Number) il.get("warehouse_id")).longValue(),
                    ((Number) il.get("product_id")).longValue(),
                    (String) il.get("lot_code"),
                    ((java.sql.Date) il.get("expiration_date")).toLocalDate(),
                    ((Number) il.get("quantity_base")).intValue(),
                    (BigDecimal) il.get("unit_cost_snapshot"),
                    null,
                    "CREDIT_NOTE",
                    "sales",
                    ncSaleId,
                    ncFullDoc,
                    cashierId
            );
        }

        jdbc.sql("UPDATE sales SET status = 'CREDITED' WHERE id = :id")
                .param("id", saleId)
                .update();

        // Regla SUNAT: Si el comprobante original no es NOTA_VENTA, encolar la Nota de Credito (07) en sunat_submissions
        if (!"NOTA_VENTA".equals(origDocType)) {
            String branchRuc = jdbc.sql("SELECT TRIM(ruc) FROM branches WHERE id = :id")
                    .param("id", branchId)
                    .query(String.class)
                    .optional()
                    .orElse("20600000001");
            Long ncSubId = jdbc.sql("""
                INSERT INTO sunat_submissions (branch_id, kind, reference_date, xml_filename, status)
                VALUES (:bId, 'DOCUMENT', CURRENT_DATE, :xml, 'PENDING')
                RETURNING id
                """)
                    .param("bId", branchId)
                    .param("xml", branchRuc + "-07-" + ncFullDoc + ".xml")
                    .query(Long.class)
                    .single();

            jdbc.sql("""
                INSERT INTO sunat_submission_items (submission_id, sale_id, action)
                VALUES (:subId, :saleId, 'ADD')
                """)
                    .param("subId", ncSubId)
                    .param("saleId", ncSaleId)
                    .update();
        }

        auditService.recordAudit(
                cashierId,
                authorizedBy,
                "CREDIT_NOTE_VOID",
                "sales",
                saleId,
                Map.of("status", "CONFIRMED", "total", orig.get("total")),
                Map.of("status", "CREDITED", "creditNoteId", ncSaleId, "creditNoteDocument", ncFullDoc, "reason", reason, "lotsRestored", itemLots.size())
        );

        return Map.of(
                "creditNoteId", ncSaleId,
                "creditNoteDocument", ncFullDoc,
                "originalSaleId", saleId,
                "lotsRestored", itemLots.size(),
                "status", "CREDITED"
        );
    }

    /**
     * Payload completo para impresión de Ticket Térmico 80 mm (incluye lotes FEFO, pagos y QR SUNAT).
     */
    @GetMapping("/{saleId}/ticket")
    @PreAuthorize("hasAnyAuthority('POS_SELL','POS_ORDER','REPORTS_VIEW','SUNAT_MANAGE')")
    public Map<String, Object> getThermalTicket(@PathVariable Long saleId) {
        Map<String, Object> sale = jdbc.sql("""
            SELECT s.id, s.doc_type, TRIM(s.series) AS series, s.number,
                   (TRIM(s.series) || '-' || LPAD(s.number::text, 8, '0')) AS full_document,
                   s.status, s.created_at,
                   (s.created_at AT TIME ZONE 'America/Lima')::date AS issue_date,
                   s.taxable_amount, s.exempt_amount, s.unaffected_amount, s.igv_amount, s.discount_total, s.total,
                   b.name AS branch_name, TRIM(b.ruc) AS branch_ruc, b.address AS branch_address, b.phone AS branch_phone,
                   w.code AS warehouse_code, w.name AS warehouse_name,
                   TRIM(c.doc_type) AS customer_doc_type, c.doc_number AS customer_doc_number,
                   c.full_name AS customer_name, c.address AS customer_address,
                   uc.full_name AS cashier_name,
                   COALESCE(us.full_name, uc.full_name) AS seller_name
            FROM sales s
            JOIN branches b ON b.id = s.branch_id
            JOIN warehouses w ON w.id = s.warehouse_id
            JOIN customers c ON c.id = s.customer_id
            JOIN users uc ON uc.id = s.cashier_id
            LEFT JOIN users us ON us.id = s.seller_id
            WHERE s.id = :saleId
            """)
                .param("saleId", saleId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Comprobante no encontrado: #" + saleId));

        List<Map<String, Object>> itemRows = jdbc.sql("""
            SELECT si.id, si.product_id, p.sku, p.name AS product_name,
                   si.unit_label, si.quantity_display, si.quantity_base,
                   si.unit_price_incl_igv, si.discount_amount, si.line_total
            FROM sale_items si
            JOIN products p ON p.id = si.product_id
            WHERE si.sale_id = :saleId
            ORDER BY si.id ASC
            """)
                .param("saleId", saleId)
                .query()
                .listOfRows();

        List<Map<String, Object>> lotRows = jdbc.sql("""
            SELECT sil.sale_item_id, l.lot_code, l.expiration_date, sil.quantity_base
            FROM sale_items si
            JOIN sale_item_lots sil ON sil.sale_item_id = si.id
            JOIN lots l ON l.id = sil.lot_id
            WHERE si.sale_id = :saleId
            ORDER BY si.id ASC, l.expiration_date ASC
            """)
                .param("saleId", saleId)
                .query()
                .listOfRows();

        Map<Long, List<Map<String, Object>>> lotsByItem = new LinkedHashMap<>();
        for (Map<String, Object> lr : lotRows) {
            Long itemId = ((Number) lr.get("sale_item_id")).longValue();
            lotsByItem.computeIfAbsent(itemId, k -> new ArrayList<>()).add(Map.of(
                    "lotCode", lr.get("lot_code"),
                    "expirationDate", lr.get("expiration_date").toString(),
                    "quantityBase", lr.get("quantity_base")
            ));
        }

        List<Map<String, Object>> itemsOut = new ArrayList<>();
        for (Map<String, Object> ir : itemRows) {
            Long itemId = ((Number) ir.get("id")).longValue();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", itemId);
            row.put("sku", ir.get("sku"));
            row.put("productName", ir.get("product_name"));
            row.put("unitLabel", ir.get("unit_label"));
            row.put("quantityDisplay", ir.get("quantity_display"));
            row.put("quantityBase", ir.get("quantity_base"));
            row.put("unitPriceInclIgv", ir.get("unit_price_incl_igv"));
            row.put("discountAmount", ir.get("discount_amount"));
            row.put("lineTotal", ir.get("line_total"));
            row.put("lots", lotsByItem.getOrDefault(itemId, List.of()));
            itemsOut.add(row);
        }

        List<Map<String, Object>> payments = jdbc.sql("""
            SELECT payment_method AS paymentMethod, amount, cash_received AS cashReceived,
                   cash_change AS cashChange, reference_code AS referenceCode
            FROM sale_payments
            WHERE sale_id = :saleId
            ORDER BY id ASC
            """)
                .param("saleId", saleId)
                .query()
                .listOfRows();

        Optional<Map<String, Object>> sunatRow = jdbc.sql("""
            SELECT ss.status, ss.xml_filename, ss.xml_hash, ss.ticket, ss.cdr_code, ss.cdr_description
            FROM sunat_submission_items ssi
            JOIN sunat_submissions ss ON ss.id = ssi.submission_id
            WHERE ssi.sale_id = :saleId
            ORDER BY ss.id DESC
            LIMIT 1
            """)
                .param("saleId", saleId)
                .query()
                .listOfRows()
                .stream()
                .findFirst();

        String docType = String.valueOf(sale.get("doc_type"));
        boolean sunatApplicable = !"NOTA_VENTA".equals(docType);
        Map<String, Object> sunatInfo = new LinkedHashMap<>();
        sunatInfo.put("applicable", sunatApplicable);
        if (sunatApplicable) {
            String st = sunatRow.map(r -> String.valueOf(r.get("status"))).orElse("PENDING");
            String xmlHash = sunatRow.map(r -> r.get("xml_hash") != null ? String.valueOf(r.get("xml_hash")) : null).orElse(null);
            LocalDate issueDate = ((java.sql.Date) sale.get("issue_date")).toLocalDate();
            String qrPayload = ublXmlGenerator.buildQrPayload(
                    String.valueOf(sale.get("branch_ruc")),
                    docType,
                    String.valueOf(sale.get("series")),
                    ((Number) sale.get("number")).intValue(),
                    (BigDecimal) sale.get("igv_amount"),
                    (BigDecimal) sale.get("total"),
                    issueDate,
                    String.valueOf(sale.get("customer_doc_type")),
                    String.valueOf(sale.get("customer_doc_number")),
                    xmlHash
            );
            sunatInfo.put("status", st);
            sunatInfo.put("xmlFilename", sunatRow.map(r -> r.get("xml_filename")).orElse(null));
            sunatInfo.put("xmlHash", xmlHash);
            sunatInfo.put("ticket", sunatRow.map(r -> r.get("ticket")).orElse(null));
            sunatInfo.put("cdrCode", sunatRow.map(r -> r.get("cdr_code")).orElse(null));
            sunatInfo.put("cdrDescription", sunatRow.map(r -> r.get("cdr_description")).orElse(null));
            sunatInfo.put("qrPayload", qrPayload);
        }

        Map<String, Object> ticket = new LinkedHashMap<>();
        ticket.put("saleId", saleId);
        ticket.put("docType", docType);
        ticket.put("series", sale.get("series"));
        ticket.put("number", sale.get("number"));
        ticket.put("fullDocument", sale.get("full_document"));
        ticket.put("status", sale.get("status"));
        ticket.put("createdAt", sale.get("created_at").toString());
        ticket.put("cashierName", sale.get("cashier_name"));
        ticket.put("sellerName", sale.get("seller_name"));
        ticket.put("branch", Map.of(
                "ruc", sale.get("branch_ruc"),
                "name", sale.get("branch_name"),
                "address", sale.get("branch_address") != null ? sale.get("branch_address") : "",
                "phone", sale.get("branch_phone") != null ? sale.get("branch_phone") : ""
        ));
        ticket.put("warehouse", Map.of(
                "code", sale.get("warehouse_code"),
                "name", sale.get("warehouse_name")
        ));
        ticket.put("customer", Map.of(
                "docType", sale.get("customer_doc_type"),
                "docNumber", sale.get("customer_doc_number"),
                "fullName", sale.get("customer_name"),
                "address", sale.get("customer_address") != null ? sale.get("customer_address") : ""
        ));
        ticket.put("items", itemsOut);
        ticket.put("totals", Map.of(
                "taxableAmount", sale.get("taxable_amount"),
                "exemptAmount", sale.get("exempt_amount"),
                "unaffectedAmount", sale.get("unaffected_amount"),
                "igvAmount", sale.get("igv_amount"),
                "discountTotal", sale.get("discount_total"),
                "total", sale.get("total")
        ));
        ticket.put("payments", payments);
        ticket.put("sunat", sunatInfo);
        return ticket;
    }
}
