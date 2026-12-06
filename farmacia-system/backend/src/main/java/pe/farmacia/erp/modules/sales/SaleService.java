package pe.farmacia.erp.modules.sales;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class SaleService {

    private final JdbcClient jdbc;
    private final InventoryFefoService inventoryService;
    private final SupervisorAuditService auditService;
    private final UblXmlGenerator ublXmlGenerator;

    public SaleService(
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

    public List<Map<String, Object>> listRecentSales(AuthenticatedUser authUser) {
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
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
            WHERE s.branch_id = :branchId
            ORDER BY s.id DESC
            LIMIT 50
            """)
                .param("branchId", branchId)
                .query()
                .listOfRows();
    }

    @Transactional
    public Map<String, Object> processSale(
            AuthenticatedUser authUser,
            String idempotencyHeader,
            SaleController.CreateSaleReq req
    ) {
        if (req.items() == null || req.items().isEmpty()) {
            throw new BusinessException("La venta debe contener al menos un producto.");
        }
        String idemKey = (idempotencyHeader != null && !idempotencyHeader.isBlank())
                ? idempotencyHeader.trim()
                : (req.idempotencyKey() != null && !req.idempotencyKey().isBlank() ? req.idempotencyKey().trim() : null);

        // Regla #3 sales-transaction-flow: Idempotencia atomica con lock transaccional
        if (idemKey != null) {
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('sale_idem_' || :key))")
                    .param("key", idemKey)
                    .query(Object.class)
                    .single();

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

        String docType = req.docType() != null ? req.docType().trim().toUpperCase() : "BOLETA";
        if (!List.of("BOLETA", "FACTURA", "NOTA_VENTA").contains(docType)) {
            throw new BusinessException("Tipo de comprobante inválido para venta directa: " + docType);
        }

        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        Long whId = resolveWarehouseInBranch(req.warehouseId(), branchId);
        Long cashierId = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;

        final Long requestedSessionId = req.cashSessionId();
        Long cashSessionId = requestedSessionId;
        Long cashRegisterId;
        if (requestedSessionId == null) {
            Map<String, Object> openSession = jdbc.sql("""
                SELECT cs.id, cs.cash_register_id
                FROM cash_sessions cs
                JOIN cash_registers cr ON cr.id = cs.cash_register_id
                WHERE cr.branch_id = :branchId
                  AND cs.user_id = :cashierId
                  AND cs.status = 'OPEN'
                ORDER BY cs.id DESC
                LIMIT 1
                """)
                    .param("branchId", branchId)
                    .param("cashierId", cashierId)
                    .query()
                    .listOfRows()
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new BusinessException("No tiene un turno de caja abierto en esta sucursal. Abra su turno en 'Clientes & Turno' antes de cobrar."));
            cashSessionId = ((Number) openSession.get("id")).longValue();
            cashRegisterId = ((Number) openSession.get("cash_register_id")).longValue();
        } else {
            Map<String, Object> sessionRow = jdbc.sql("""
                SELECT cs.id, cs.cash_register_id, cs.user_id, cs.status, cr.branch_id
                FROM cash_sessions cs
                JOIN cash_registers cr ON cr.id = cs.cash_register_id
                WHERE cs.id = :id
                """)
                    .param("id", requestedSessionId)
                    .query()
                    .listOfRows()
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new BusinessException("Turno de caja no encontrado: #" + requestedSessionId));
            if (!"OPEN".equals(sessionRow.get("status"))) {
                throw new BusinessException("No se puede cobrar: el turno de caja #" + requestedSessionId + " está cerrado. Abra un nuevo turno en 'Clientes & Turno'.");
            }
            if (!branchId.equals(((Number) sessionRow.get("branch_id")).longValue())) {
                throw new BusinessException("El turno de caja #" + requestedSessionId + " no pertenece a la sucursal del usuario.");
            }
            if (!cashierId.equals(((Number) sessionRow.get("user_id")).longValue())) {
                throw new BusinessException("La sesión de caja #" + requestedSessionId + " pertenece a otro cajero.");
            }
            cashRegisterId = ((Number) sessionRow.get("cash_register_id")).longValue();
        }

        boolean hasCreditPayment = req.payments() != null && req.payments().stream()
                .anyMatch(p -> "CREDIT".equalsIgnoreCase(p.paymentMethod() != null ? p.paymentMethod().trim() : ""));
        Long customerId = req.customerId() != null ? req.customerId() : 1L;
        String customerSql = """
            SELECT id, TRIM(doc_type) AS doc_type, TRIM(doc_number) AS doc_number,
                   credit_limit, is_active
            FROM customers
            WHERE id = :id
            """ + (hasCreditPayment ? " FOR UPDATE " : "");
        Map<String, Object> customerRow = jdbc.sql(customerSql)
                .param("id", customerId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Cliente no encontrado: #" + customerId));
        if (!Boolean.TRUE.equals(customerRow.get("is_active"))) {
            throw new BusinessException("El cliente seleccionado se encuentra inactivo.");
        }
        String custDocType = String.valueOf(customerRow.get("doc_type"));
        String custDocNumber = String.valueOf(customerRow.get("doc_number"));
        BigDecimal custCreditLimit = (BigDecimal) customerRow.get("credit_limit");

        if ("FACTURA".equals(docType) && (!"6".equals(custDocType) || custDocNumber.length() != 11)) {
            throw new BusinessException("Para emitir FACTURA el cliente debe tener RUC válido de 11 dígitos.");
        }

        Long sellerId = cashierId;
        if (req.orderId() != null) {
            Map<String, Object> orderRow = jdbc.sql("""
                SELECT id, branch_id, seller_id, status
                FROM orders
                WHERE id = :oid
                FOR UPDATE
                """)
                    .param("oid", req.orderId())
                    .query()
                    .listOfRows()
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new BusinessException("Pedido de preventa no encontrado: #" + req.orderId()));
            if (!branchId.equals(((Number) orderRow.get("branch_id")).longValue())) {
                throw new BusinessException("El pedido #" + req.orderId() + " pertenece a otra sucursal.");
            }
            if (!"PENDING".equals(orderRow.get("status"))) {
                throw new BusinessException("El pedido #" + req.orderId() + " ya fue cobrado, cancelado o venció (estado: " + orderRow.get("status") + ").");
            }
            sellerId = ((Number) orderRow.get("seller_id")).longValue();
        }

        // Regla #1 inventory-fefo-concurrency: Bloquear stock_balances ordenado por product_id
        List<Long> sortedProductIds = req.items().stream()
                .map(SaleController.SaleItemReq::productId)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
        for (Long pid : sortedProductIds) {
            inventoryService.lockOrCreateStockBalance(whId, pid);
        }

        // Regla #2 sales-transaction-flow: Correlativo por caja sin saltos con UPDATE ... RETURNING
        Map<String, Object> seriesRow = jdbc.sql("""
            UPDATE document_series
            SET current_number = current_number + 1
            WHERE id = (
                SELECT id FROM document_series
                WHERE branch_id = :branchId AND doc_type = :docType AND is_active = TRUE
                ORDER BY CASE
                    WHEN cash_register_id = :regId THEN 0
                    WHEN cash_register_id IS NULL THEN 1
                    ELSE 2
                END, id ASC
                LIMIT 1
                FOR UPDATE
            )
            RETURNING series, current_number
            """)
                .param("branchId", branchId)
                .param("docType", docType)
                .param("regId", cashRegisterId)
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
        Long discountAuthorizedBy = null;
        List<Map<String, Object>> discountOverrides = new ArrayList<>();

        for (SaleController.SaleItemReq item : req.items()) {
            if (item.productId() == null || item.presentationId() == null || item.quantityDisplay() == null || item.quantityDisplay() <= 0) {
                throw new BusinessException("Cada ítem debe tener producto, presentación y cantidad mayor a 0.");
            }

            Map<String, Object> prodMeta = jdbc.sql("""
                SELECT p.name, p.allow_fraction, p.tax_type_code, tt.rate AS tax_rate,
                       p.incentive_per_pack, p.is_psychotropic, p.requires_prescription,
                       p.max_discount_pct, p.moves_stock, p.is_active AS prod_active,
                       pp.factor_base, pp.price_incl_igv, pp.is_active AS pres_active,
                       u.code AS unit_code,
                       COALESCE(sb.avg_cost, 0.0000) AS avg_cost,
                       COALESCE((
                           SELECT MAX(pp2.factor_base)
                           FROM product_presentations pp2
                           WHERE pp2.product_id = p.id AND pp2.is_active = TRUE
                       ), pp.factor_base) AS max_factor_base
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
                    .listOfRows()
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new BusinessException("Producto #" + item.productId() + " o presentación #" + item.presentationId() + " no encontrada."));

            if (!Boolean.TRUE.equals(prodMeta.get("prod_active")) || !Boolean.TRUE.equals(prodMeta.get("pres_active"))) {
                throw new BusinessException("El producto o presentación '" + prodMeta.get("name") + "' se encuentra inactivo.");
            }

            boolean allowFraction = Boolean.TRUE.equals(prodMeta.get("allow_fraction"));
            int factor = ((Number) prodMeta.get("factor_base")).intValue();
            int maxFactorBase = ((Number) prodMeta.get("max_factor_base")).intValue();
            if (!allowFraction && maxFactorBase > 1 && factor < maxFactorBase) {
                throw new BusinessException("El producto " + prodMeta.get("name") + " no permite venta fraccionada.");
            }

            boolean isPsychotropic = Boolean.TRUE.equals(prodMeta.get("is_psychotropic"));
            if (isPsychotropic) {
                if (item.doctorId() == null || item.prescriptionCode() == null || item.prescriptionCode().isBlank()) {
                    throw new BusinessException("El producto " + prodMeta.get("name") + " es Psicotropico: exige Medico (CMP) y Codigo de Receta.");
                }
                if (item.patientName() == null || item.patientName().isBlank()
                        || item.patientDocNumber() == null || item.patientDocNumber().trim().length() < 6) {
                    throw new BusinessException("El producto " + prodMeta.get("name") + " es Psicotropico: exige nombre completo y documento (DNI/CE) válido del paciente.");
                }
            }

            int qtyBase = item.quantityDisplay() * factor;
            BigDecimal unitPriceIncl = (BigDecimal) prodMeta.get("price_incl_igv");
            String taxTypeCode = (String) prodMeta.get("tax_type_code");
            BigDecimal taxRate = (BigDecimal) prodMeta.get("tax_rate");
            BigDecimal maxDiscountPct = (BigDecimal) prodMeta.get("max_discount_pct");

            MoneyAndTaxCalculator.LineTaxBreakdown lineCalc = MoneyAndTaxCalculator.calculateSaleLine(
                    unitPriceIncl,
                    item.quantityDisplay(),
                    item.discountAmount(),
                    taxTypeCode,
                    taxRate
            );
            lineBreakdowns.add(lineCalc);

            if (lineCalc.discountAmount().compareTo(BigDecimal.ZERO) > 0
                    && lineCalc.grossInclIgv().compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal discountPct = lineCalc.discountAmount()
                        .multiply(new BigDecimal("100"))
                        .divide(lineCalc.grossInclIgv(), 2, RoundingMode.HALF_UP);
                if (discountPct.compareTo(maxDiscountPct) > 0) {
                    if (discountAuthorizedBy == null) {
                        discountAuthorizedBy = auditService.verifySupervisorPin(req.supervisorPin(), req.supervisorUsername(), cashierId);
                    }
                    discountOverrides.add(Map.of(
                            "productId", item.productId(),
                            "discountPct", discountPct,
                            "maxDiscountPct", maxDiscountPct,
                            "discountAmount", lineCalc.discountAmount()
                    ));
                }
            }

            BigDecimal avgCost = (BigDecimal) prodMeta.get("avg_cost");
            BigDecimal incentive = ((BigDecimal) prodMeta.get("incentive_per_pack"))
                    .multiply(BigDecimal.valueOf(qtyBase))
                    .divide(BigDecimal.valueOf(Math.max(1, maxFactorBase)), MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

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

            if (Boolean.TRUE.equals(prodMeta.get("moves_stock"))) {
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
                        .param("patName", item.patientName().trim().toUpperCase())
                        .param("patDoc", item.patientDocNumber().trim())
                        .update();
            }
        }

        MoneyAndTaxCalculator.DocumentTotals docTotals = MoneyAndTaxCalculator.summarizeDocument(lineBreakdowns);
        BigDecimal grandTotal = docTotals.total();
        BigDecimal totalIgv = docTotals.igvAmount();

        if (grandTotal.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("El total del comprobante debe ser mayor a S/ 0.00.");
        }

        if (discountAuthorizedBy != null) {
            auditService.recordAudit(
                    cashierId,
                    discountAuthorizedBy,
                    "DISCOUNT_OVERRIDE",
                    "sales",
                    saleId,
                    null,
                    Map.of("documentNumber", fullDocNum, "overrides", discountOverrides)
            );
        }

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

        List<SaleController.PaymentReq> payments;
        if (req.payments() == null || req.payments().isEmpty()) {
            payments = List.of(new SaleController.PaymentReq("CASH", grandTotal, grandTotal, BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING), null));
        } else {
            BigDecimal paymentsSum = BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
            List<SaleController.PaymentReq> normalized = new ArrayList<>();
            for (SaleController.PaymentReq p : req.payments()) {
                if (p.amount() == null || p.amount().compareTo(BigDecimal.ZERO) <= 0) {
                    throw new BusinessException("Cada pago debe tener un monto positivo mayor a cero.");
                }
                String method = (p.paymentMethod() != null && !p.paymentMethod().isBlank())
                        ? p.paymentMethod().trim().toUpperCase()
                        : "CASH";
                if (!List.of("CASH", "YAPE", "PLIN", "CARD_POS", "TRANSFER", "CREDIT").contains(method)) {
                    throw new BusinessException("Método de pago inválido: " + method);
                }
                BigDecimal amt = p.amount().setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
                BigDecimal cashRec = p.cashReceived();
                BigDecimal cashChg;
                if ("CASH".equals(method)) {
                    if (cashRec != null) {
                        cashRec = cashRec.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
                        if (cashRec.compareTo(amt) < 0) {
                            throw new BusinessException("El efectivo recibido (" + cashRec + ") no puede ser menor al monto a cobrar (" + amt + ").");
                        }
                        cashChg = cashRec.subtract(amt).setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
                    } else {
                        cashRec = amt;
                        cashChg = BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
                    }
                } else {
                    cashRec = null;
                    cashChg = null;
                }
                paymentsSum = paymentsSum.add(amt);
                normalized.add(new SaleController.PaymentReq(method, amt, cashRec, cashChg, p.referenceCode()));
            }
            if (paymentsSum.compareTo(grandTotal) != 0) {
                throw new BusinessException("La suma de los pagos (" + paymentsSum + ") no coincide con el total del comprobante (" + grandTotal + ").");
            }
            payments = normalized;
        }

        BigDecimal totalCreditPayment = payments.stream()
                .filter(p -> "CREDIT".equals(p.paymentMethod()))
                .map(SaleController.PaymentReq::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

        if (totalCreditPayment.compareTo(BigDecimal.ZERO) > 0) {
            if (customerId == 1L || "0".equals(custDocType)) {
                throw new BusinessException("No se puede vender a CRÉDITO a CLIENTE VARIOS. Seleccione un cliente registrado con línea de crédito.");
            }
            BigDecimal openDebt = jdbc.sql("""
                SELECT COALESCE(SUM(balance), 0.00)
                FROM receivables
                WHERE customer_id = :cId AND status = 'OPEN'
                """)
                    .param("cId", customerId)
                    .query(BigDecimal.class)
                    .single();
            if (openDebt.add(totalCreditPayment).compareTo(custCreditLimit) > 0) {
                throw new BusinessException("El crédito solicitado (" + totalCreditPayment + ") excede la línea disponible del cliente (Límite: "
                        + custCreditLimit + ", Deuda actual: " + openDebt + ").");
            }
        }

        for (SaleController.PaymentReq pay : payments) {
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

        if ("FACTURA".equals(docType)) {
            String branchRuc = resolveValidBranchRuc(branchId);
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

    @Transactional
    public Map<String, Object> issueCreditNote(
            AuthenticatedUser authUser,
            Long saleId,
            Map<String, Object> body
    ) {
        String pin = (body != null && body.get("supervisorPin") != null) ? String.valueOf(body.get("supervisorPin")) : "";
        String supUsername = (body != null && body.get("supervisorUsername") != null) ? String.valueOf(body.get("supervisorUsername")) : null;
        String reason = (body != null && body.get("reason") != null) ? String.valueOf(body.get("reason")) : "Anulacion de la operacion";
        String rawReasonCode = (body != null && body.get("reasonCode") != null) ? String.valueOf(body.get("reasonCode")).trim() : "01";
        String reasonCode = rawReasonCode.matches("[0-9]{2}") ? rawReasonCode : "01";
        Long requesterId = (authUser != null && authUser.id() != null) ? authUser.id() : null;
        Long authorizedBy = auditService.verifySupervisorPin(pin, supUsername, requesterId);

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
        if (authUser != null && authUser.branchId() != null && !authUser.branchId().equals(branchId)) {
            throw new BusinessException("No puede anular comprobantes de otra sucursal.");
        }

        String origDocType = String.valueOf(orig.get("doc_type"));
        if ("NOTA_CREDITO".equals(origDocType)) {
            throw new BusinessException("No se puede emitir una Nota de Crédito sobre otra Nota de Crédito.");
        }

        List<Map<String, Object>> recs = jdbc.sql("""
            SELECT id, status
            FROM receivables
            WHERE sale_id = :saleId
            FOR UPDATE
            """)
                .param("saleId", saleId)
                .query()
                .listOfRows();
        for (Map<String, Object> rec : recs) {
            Long recId = ((Number) rec.get("id")).longValue();
            BigDecimal paidSum = jdbc.sql("SELECT COALESCE(SUM(amount), 0.00) FROM receivable_payments WHERE receivable_id = :rId")
                    .param("rId", recId)
                    .query(BigDecimal.class)
                    .single();
            if (paidSum.compareTo(BigDecimal.ZERO) > 0 || "PAID".equals(rec.get("status"))) {
                throw new BusinessException("No se puede anular una venta a crédito con abonos cobrados (S/ "
                        + paidSum.setScale(2, RoundingMode.HALF_UP) + "). Regularice los pagos antes de anular.");
            }
        }

        Long whId = ((Number) orig.get("warehouse_id")).longValue();
        Long origCashSessionId = ((Number) orig.get("cash_session_id")).longValue();
        Long customerId = ((Number) orig.get("customer_id")).longValue();
        String origFullDoc = String.valueOf(orig.get("series")).trim()
                + "-" + String.format("%08d", ((Number) orig.get("number")).intValue());
        Long cashierId = (authUser != null && authUser.id() != null)
                ? authUser.id()
                : ((Number) orig.get("cashier_id")).longValue();

        Long cashSessionId = jdbc.sql("""
            SELECT cs.id
            FROM cash_sessions cs
            JOIN cash_registers cr ON cr.id = cs.cash_register_id
            WHERE cr.branch_id = :branchId AND cs.user_id = :cashierId AND cs.status = 'OPEN'
            ORDER BY cs.id DESC
            LIMIT 1
            """)
                .param("branchId", branchId)
                .param("cashierId", cashierId)
                .query(Long.class)
                .optional()
                .orElse(origCashSessionId);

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

        // Orden deterministico anti-deadlock: bloquear stock_balances ANTES de document_series
        List<Long> sortedReturnProductIds = itemLots.stream()
                .map(il -> ((Number) il.get("product_id")).longValue())
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
        for (Long pid : sortedReturnProductIds) {
            inventoryService.lockOrCreateStockBalance(whId, pid);
        }

        // NOTA_VENTA es interna (no tributaria): no debe consumir serie fiscal NOTA_CREDITO ni encolarse en SUNAT
        if ("NOTA_VENTA".equals(origDocType)) {
            String internalVoidDoc = "ANUL-" + origFullDoc;
            for (Map<String, Object> il : itemLots) {
                inventoryService.addStockToLot(
                        ((Number) il.get("warehouse_id")).longValue(),
                        ((Number) il.get("product_id")).longValue(),
                        (String) il.get("lot_code"),
                        ((java.sql.Date) il.get("expiration_date")).toLocalDate(),
                        ((Number) il.get("quantity_base")).intValue(),
                        (BigDecimal) il.get("unit_cost_snapshot"),
                        null,
                        "VOID_REVERSAL",
                        "sales",
                        saleId,
                        internalVoidDoc,
                        cashierId
                );
            }

            jdbc.sql("""
                UPDATE sales
                SET status = 'VOIDED',
                    voided_cash_session_id = :csId
                WHERE id = :id
                """)
                    .param("csId", cashSessionId)
                    .param("id", saleId)
                    .update();

            jdbc.sql("UPDATE receivables SET balance = 0.00, status = 'VOIDED' WHERE sale_id = :saleId AND status = 'OPEN'")
                    .param("saleId", saleId)
                    .update();

            auditService.recordAudit(
                    cashierId,
                    authorizedBy,
                    "NOTA_VENTA_VOIDED",
                    "sales",
                    saleId,
                    Map.of("status", "CONFIRMED", "document", origFullDoc, "total", orig.get("total")),
                    Map.of("status", "VOIDED", "voidDocument", internalVoidDoc, "reason", reason, "lotsRestored", itemLots.size())
            );

            return Map.of(
                    "internalVoid", true,
                    "creditNoteDocument", internalVoidDoc,
                    "originalSaleId", saleId,
                    "lotsRestored", itemLots.size(),
                    "status", "VOIDED"
            );
        }

        String seriesPrefix = "FACTURA".equals(origDocType) ? "F%" : "B%";

        Map<String, Object> seriesRow = jdbc.sql("""
            UPDATE document_series
            SET current_number = current_number + 1
            WHERE id = (
                SELECT id FROM document_series
                WHERE branch_id = :branchId AND doc_type = 'NOTA_CREDITO' AND is_active = TRUE
                ORDER BY CASE WHEN series LIKE :pref THEN 0 ELSE 1 END, id ASC
                LIMIT 1
                FOR UPDATE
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

        jdbc.sql("""
            INSERT INTO sale_items (
                sale_id, product_id, presentation_id, unit_label,
                quantity_display, conversion_factor, quantity_base,
                unit_price_incl_igv, tax_type_code, tax_rate,
                taxable_amount, igv_amount, discount_amount, line_total,
                unit_cost_snapshot, incentive_earned
            )
            SELECT :ncSaleId, product_id, presentation_id, unit_label,
                   quantity_display, conversion_factor, quantity_base,
                   unit_price_incl_igv, tax_type_code, tax_rate,
                   taxable_amount, igv_amount, discount_amount, line_total,
                   unit_cost_snapshot, 0.00
            FROM sale_items
            WHERE sale_id = :origSaleId
            ORDER BY id ASC
            """)
                .param("ncSaleId", ncSaleId)
                .param("origSaleId", saleId)
                .update();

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

        jdbc.sql("UPDATE receivables SET balance = 0.00, status = 'VOIDED' WHERE sale_id = :saleId AND status = 'OPEN'")
                .param("saleId", saleId)
                .update();

        String branchRuc = resolveValidBranchRuc(branchId);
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

    public Map<String, Object> getThermalTicket(AuthenticatedUser authUser, Long saleId) {
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : null;
        Map<String, Object> sale = jdbc.sql("""
            SELECT s.id, s.branch_id, s.doc_type, TRIM(s.series) AS series, s.number,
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
              AND (:branchId IS NULL OR s.branch_id = :branchId)
            """)
                .param("saleId", saleId)
                .param("branchId", branchId)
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

        List<Map<String, Object>> paymentRows = jdbc.sql("""
            SELECT payment_method, amount, cash_received, cash_change, reference_code
            FROM sale_payments
            WHERE sale_id = :saleId
            ORDER BY id ASC
            """)
                .param("saleId", saleId)
                .query()
                .listOfRows();

        List<Map<String, Object>> payments = new ArrayList<>();
        for (Map<String, Object> pr : paymentRows) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("paymentMethod", pr.get("payment_method"));
            row.put("amount", pr.get("amount"));
            row.put("cashReceived", pr.get("cash_received"));
            row.put("cashChange", pr.get("cash_change"));
            row.put("referenceCode", pr.get("reference_code"));
            payments.add(row);
        }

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

    private Long resolveWarehouseInBranch(Long requestedWhId, Long branchId) {
        if (requestedWhId == null) {
            return jdbc.sql("""
                SELECT id FROM warehouses
                WHERE branch_id = :bId AND is_active = TRUE
                ORDER BY CASE WHEN is_default_pos THEN 0 ELSE 1 END, id ASC
                LIMIT 1
                """)
                    .param("bId", branchId)
                    .query(Long.class)
                    .optional()
                    .orElseThrow(() -> new BusinessException("No hay almacén activo configurado en la sede #" + branchId));
        }
        Long validId = jdbc.sql("""
            SELECT id FROM warehouses
            WHERE id = :wId AND branch_id = :bId AND is_active = TRUE
            """)
                .param("wId", requestedWhId)
                .param("bId", branchId)
                .query(Long.class)
                .optional()
                .orElse(null);
        if (validId == null) {
            throw new BusinessException("El almacén #" + requestedWhId + " no existe, está inactivo o no pertenece a su sede.");
        }
        return validId;
    }

    private String resolveValidBranchRuc(Long branchId) {
        String ruc = jdbc.sql("SELECT TRIM(ruc) FROM branches WHERE id = :id")
                .param("id", branchId)
                .query(String.class)
                .optional()
                .orElse("");
        if (!ruc.matches("[0-9]{11}") || "00000000000".equals(ruc)) {
            throw new BusinessException("La sede #" + branchId + " no tiene un RUC válido de 11 dígitos configurado para facturación electrónica.");
        }
        return ruc;
    }
}
