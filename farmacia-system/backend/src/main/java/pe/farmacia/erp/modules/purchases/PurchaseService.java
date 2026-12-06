package pe.farmacia.erp.modules.purchases;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;
import pe.farmacia.erp.common.SupervisorAuditService;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.inventory.InventoryFefoService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

@Service
public class PurchaseService {

    private final JdbcClient jdbc;
    private final InventoryFefoService inventoryService;
    private final SupervisorAuditService auditService;

    public PurchaseService(
            JdbcClient jdbc,
            InventoryFefoService inventoryService,
            SupervisorAuditService auditService
    ) {
        this.jdbc = jdbc;
        this.inventoryService = inventoryService;
        this.auditService = auditService;
    }

    public List<Map<String, Object>> listPurchases() {
        return listPurchases(null, 0, 50);
    }

    public List<Map<String, Object>> listPurchases(Long branchId, int page, int size) {
        int safeSize = Math.min(200, Math.max(1, size));
        int safeOffset = Math.max(0, page) * safeSize;
        return jdbc.sql("""
            SELECT p.id, p.doc_type, p.series, p.number, p.issue_date, p.currency, p.exchange_rate,
                   p.subtotal, p.discount_total, p.igv_total, p.total, p.status, p.created_at,
                   s.business_name AS supplier_name, s.ruc AS supplier_ruc,
                   w.name AS warehouse_name,
                   COALESCE((
                       SELECT STRING_AGG(pr.sku || ' ×' || pi.total_quantity_base || 'u (' || l.lot_code || ')', ', ')
                       FROM purchase_items pi
                       JOIN products pr ON pr.id = pi.product_id
                       JOIN lots l ON l.id = pi.lot_id
                       WHERE pi.purchase_id = p.id
                   ), '') AS items_summary
            FROM purchases p
            JOIN suppliers s ON s.id = p.supplier_id
            JOIN warehouses w ON w.id = p.warehouse_id
            WHERE (:branchId IS NULL OR w.branch_id = :branchId)
            ORDER BY p.id DESC
            LIMIT :lim OFFSET :off
            """)
                .param("branchId", branchId)
                .param("lim", safeSize)
                .param("off", safeOffset)
                .query()
                .listOfRows();
    }

    @Transactional
    public Map<String, Object> registerPurchase(
            AuthenticatedUser authUser,
            PurchaseController.CreatePurchaseReq req
    ) {
        if (req.items() == null || req.items().isEmpty()) {
            throw new BusinessException("La compra debe incluir al menos un producto.");
        }
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        Long whId = req.warehouseId() != null ? req.warehouseId() : 1L;
        inventoryService.validateWarehouseInBranch(whId, branchId);
        Long userId = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        if (req.supplierId() == null) {
            throw new BusinessException("Debe seleccionar un proveedor.");
        }
        String docType = req.docType() != null ? req.docType().trim().toUpperCase() : "FACTURA";
        if (!List.of("FACTURA", "BOLETA", "GUIA").contains(docType)) {
            throw new BusinessException("Tipo de documento de compra inválido: " + docType);
        }
        if (req.series() == null || req.series().isBlank() || req.number() == null || req.number().isBlank()) {
            throw new BusinessException("Debe ingresar serie y número del comprobante de compra.");
        }

        String currency = req.currency() != null ? req.currency().trim().toUpperCase() : "PEN";
        if (!List.of("PEN", "USD").contains(currency)) {
            throw new BusinessException("Moneda de compra inválida: " + currency);
        }
        BigDecimal effectiveExchangeRate;
        if ("USD".equals(currency)) {
            if (req.exchangeRate() == null || req.exchangeRate().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException("Las compras en USD requieren un tipo de cambio mayor a 0.");
            }
            effectiveExchangeRate = req.exchangeRate().setScale(4, RoundingMode.HALF_UP);
        } else {
            effectiveExchangeRate = BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP);
        }

        List<Long> sortedProductIds = req.items().stream()
                .map(PurchaseController.PurchaseItemReq::productId)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
        for (Long pid : sortedProductIds) {
            if (pid == null) {
                throw new BusinessException("Cada ítem de compra debe indicar producto.");
            }
            inventoryService.lockOrCreateStockBalance(whId, pid);
        }

        record PreparedPurchaseLine(
                PurchaseController.PurchaseItemReq item,
                int factorBase,
                int bonus,
                int totalQtyBase,
                BigDecimal d1,
                BigDecimal d2,
                BigDecimal netLineDocCurrency,
                BigDecimal netLinePen
        ) {}

        List<PreparedPurchaseLine> preparedLines = new ArrayList<>();
        BigDecimal totalGross = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalDiscount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalNet = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal subtotalDoc = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal igvDoc = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        for (PurchaseController.PurchaseItemReq item : req.items()) {
            if (item.presentationId() == null) {
                throw new BusinessException("Cada ítem de compra debe indicar presentación.");
            }
            if (item.quantityPurchased() == null || item.quantityPurchased() < 0) {
                throw new BusinessException("La cantidad comprada no puede ser negativa.");
            }
            int bonus = item.quantityBonus() != null ? item.quantityBonus() : 0;
            if (bonus < 0) {
                throw new BusinessException("La cantidad bonificada no puede ser negativa.");
            }
            if (item.unitPrice() == null || item.unitPrice().compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException("El precio unitario de compra no puede ser negativo.");
            }
            BigDecimal d1 = item.discount1Pct() != null ? item.discount1Pct() : BigDecimal.ZERO;
            BigDecimal d2 = item.discount2Pct() != null ? item.discount2Pct() : BigDecimal.ZERO;
            if (d1.compareTo(BigDecimal.ZERO) < 0 || d1.compareTo(new BigDecimal("100")) > 0
                    || d2.compareTo(BigDecimal.ZERO) < 0 || d2.compareTo(new BigDecimal("100")) > 0) {
                throw new BusinessException("Los descuentos en cascada deben estar entre 0% y 100%.");
            }

            Map<String, Object> presMeta = jdbc.sql("""
                SELECT pp.factor_base, p.tax_type_code, tt.rate AS tax_rate
                FROM product_presentations pp
                JOIN products p ON p.id = pp.product_id
                JOIN tax_types tt ON tt.code = p.tax_type_code
                WHERE pp.id = :presId AND pp.product_id = :prodId
                """)
                    .param("presId", item.presentationId())
                    .param("prodId", item.productId())
                    .query()
                    .listOfRows()
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new BusinessException("Presentación #" + item.presentationId() + " no pertenece al producto #" + item.productId() + "."));

            int factorBase = ((Number) presMeta.get("factor_base")).intValue();
            int totalQtyBase = (item.quantityPurchased() + bonus) * factorBase;
            if (totalQtyBase <= 0) {
                throw new BusinessException("La cantidad total ingresada (compra + bonificacion) debe ser mayor a 0.");
            }

            BigDecimal gross = item.unitPrice().multiply(BigDecimal.valueOf(item.quantityPurchased()))
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal net = MoneyAndTaxCalculator.calculatePurchaseNetLine(
                    item.unitPrice(), item.quantityPurchased(), d1, d2
            );
            BigDecimal netPen = net.multiply(effectiveExchangeRate)
                    .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

            String taxTypeCode = String.valueOf(presMeta.get("tax_type_code"));
            BigDecimal taxRate = (BigDecimal) presMeta.get("tax_rate");
            BigDecimal lineSub;
            BigDecimal lineIgv;
            if ("GRAVADO".equals(taxTypeCode) && taxRate.compareTo(BigDecimal.ZERO) > 0 && !"GUIA".equals(docType)) {
                BigDecimal divisor = BigDecimal.ONE.add(taxRate.divide(new BigDecimal("100.0000"), 6, RoundingMode.HALF_UP));
                lineSub = net.divide(divisor, 2, RoundingMode.HALF_UP);
                lineIgv = net.subtract(lineSub).setScale(2, RoundingMode.HALF_UP);
            } else {
                lineSub = net;
                lineIgv = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            }

            totalGross = totalGross.add(gross);
            totalNet = totalNet.add(net);
            totalDiscount = totalDiscount.add(gross.subtract(net));
            subtotalDoc = subtotalDoc.add(lineSub);
            igvDoc = igvDoc.add(lineIgv);

            preparedLines.add(new PreparedPurchaseLine(item, factorBase, bonus, totalQtyBase, d1, d2, net, netPen));
        }

        String docNum = req.series().trim().toUpperCase() + "-" + req.number().trim();
        LocalDate effectiveIssueDate = req.issueDate() != null ? req.issueDate() : LocalDate.now();
        Integer paymentTermsDays = jdbc.sql("SELECT payment_terms_days FROM suppliers WHERE id = :id")
                .param("id", req.supplierId())
                .query(Integer.class)
                .optional()
                .orElseThrow(() -> new BusinessException("Proveedor no encontrado: #" + req.supplierId()));

        Long purchaseId = jdbc.sql("""
            INSERT INTO purchases (
                warehouse_id, supplier_id, doc_type, series, number, issue_date, arrival_date,
                currency, exchange_rate, subtotal, discount_total, igv_total, total, status, created_by
            ) VALUES (
                :whId, :supId, :docType, :series, :num, :issueDate, CURRENT_DATE,
                :curr, :exRate, :sub, :disc, :igv, :tot, 'CONFIRMED', :userId
            ) RETURNING id
            """)
                .param("whId", whId)
                .param("supId", req.supplierId())
                .param("docType", docType)
                .param("series", req.series().trim().toUpperCase())
                .param("num", req.number().trim())
                .param("issueDate", effectiveIssueDate)
                .param("curr", currency)
                .param("exRate", effectiveExchangeRate)
                .param("sub", subtotalDoc)
                .param("disc", totalDiscount)
                .param("igv", igvDoc)
                .param("tot", totalNet)
                .param("userId", userId)
                .query(Long.class)
                .single();

        BigDecimal totalNetPen = totalNet.multiply(effectiveExchangeRate)
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        int terms = paymentTermsDays != null ? paymentTermsDays : 0;
        if (terms > 0 || Boolean.TRUE.equals(req.isCredit())) {
            int dueDays = terms > 0 ? terms : 30;
            jdbc.sql("""
                INSERT INTO payables (supplier_id, purchase_id, original_amount, balance, due_date, status)
                VALUES (:supId, :purId, :amt, :amt, :dueDate, 'OPEN')
                """)
                    .param("supId", req.supplierId())
                    .param("purId", purchaseId)
                    .param("amt", totalNetPen)
                    .param("dueDate", effectiveIssueDate.plusDays(dueDays))
                    .update();
        }

        for (PreparedPurchaseLine line : preparedLines) {
            PurchaseController.PurchaseItemReq item = line.item();
            Map<String, Object> bal = inventoryService.lockOrCreateStockBalance(whId, item.productId());
            int prevStock = ((Number) bal.get("stock_base")).intValue();
            BigDecimal prevAvgCost = (BigDecimal) bal.get("avg_cost");

            BigDecimal newAvgCost = MoneyAndTaxCalculator.calculateWeightedAverageCost(
                    prevStock, prevAvgCost, line.totalQtyBase(), line.netLinePen()
            );
            BigDecimal unitCostBase = line.netLinePen()
                    .divide(BigDecimal.valueOf(line.totalQtyBase()), 4, RoundingMode.HALF_UP);

            Long lotId = inventoryService.addStockToLot(
                    whId,
                    item.productId(),
                    item.lotCode(),
                    item.expirationDate(),
                    line.totalQtyBase(),
                    unitCostBase,
                    newAvgCost,
                    "PURCHASE",
                    "purchases",
                    purchaseId,
                    docNum,
                    userId
            );

            jdbc.sql("""
                INSERT INTO purchase_items (
                    purchase_id, product_id, lot_id, presentation_id,
                    quantity_purchased, quantity_bonus, total_quantity_base,
                    unit_price, discount_1_pct, discount_2_pct, net_line_total,
                    previous_avg_cost, new_avg_cost
                ) VALUES (
                    :pId, :prodId, :lotId, :presId,
                    :qPur, :qBon, :totBase,
                    :uPrice, :d1, :d2, :netLine,
                    :prevCost, :newCost
                )
                """)
                    .param("pId", purchaseId)
                    .param("prodId", item.productId())
                    .param("lotId", lotId)
                    .param("presId", item.presentationId())
                    .param("qPur", item.quantityPurchased())
                    .param("qBon", line.bonus())
                    .param("totBase", line.totalQtyBase())
                    .param("uPrice", item.unitPrice())
                    .param("d1", line.d1())
                    .param("d2", line.d2())
                    .param("netLine", line.netLineDocCurrency())
                    .param("prevCost", prevAvgCost)
                    .param("newCost", newAvgCost)
                    .update();
        }

        auditService.recordAudit(
                userId,
                userId,
                "PURCHASE_REGISTERED",
                "purchases",
                purchaseId,
                null,
                Map.of("documentNumber", docNum, "currency", currency, "exchangeRate", effectiveExchangeRate, "total", totalNet, "igv", igvDoc)
        );

        return Map.of("id", purchaseId, "documentNumber", docNum, "total", totalNet, "igv", igvDoc, "status", "CONFIRMED");
    }

    @Transactional
    public Map<String, Object> voidPurchase(Long purchaseId, Long userId, String supervisorPin) {
        return voidPurchase(purchaseId, userId, null, supervisorPin, null);
    }

    @Transactional
    public Map<String, Object> voidPurchase(
            Long purchaseId,
            Long userId,
            Long actorBranchId,
            String supervisorPin,
            String supervisorUsername
    ) {
        Long authorizedBy = auditService.verifySupervisorPin(supervisorPin, supervisorUsername, userId);
        Long actorId = userId != null ? userId : authorizedBy;

        Map<String, Object> purchase = jdbc.sql("""
            SELECT p.*, w.branch_id
            FROM purchases p
            JOIN warehouses w ON w.id = p.warehouse_id
            WHERE p.id = :id
            FOR UPDATE OF p
            """)
                .param("id", purchaseId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Compra no encontrada: #" + purchaseId));

        if (!"CONFIRMED".equals(purchase.get("status"))) {
            throw new BusinessException("Solo se pueden anular compras en estado CONFIRMED (actual: " + purchase.get("status") + ").");
        }
        Long purchaseBranchId = ((Number) purchase.get("branch_id")).longValue();
        if (actorBranchId != null && !actorBranchId.equals(purchaseBranchId)) {
            throw new BusinessException("No puede anular compras pertenecientes a otra sede.");
        }

        List<Map<String, Object>> payableRows = jdbc.sql("""
            SELECT id, status
            FROM payables
            WHERE purchase_id = :pid
            FOR UPDATE
            """)
                .param("pid", purchaseId)
                .query()
                .listOfRows();
        for (Map<String, Object> payRow : payableRows) {
            Long payId = ((Number) payRow.get("id")).longValue();
            BigDecimal paidSum = jdbc.sql("SELECT COALESCE(SUM(amount), 0.00) FROM payable_payments WHERE payable_id = :id")
                    .param("id", payId)
                    .query(BigDecimal.class)
                    .single();
            if (paidSum.compareTo(BigDecimal.ZERO) > 0 || "PAID".equals(payRow.get("status"))) {
                throw new BusinessException("No se puede anular una compra cuya cuenta por pagar ya tiene abonos registrados (S/ "
                        + paidSum.setScale(2, RoundingMode.HALF_UP) + ").");
            }
        }

        Long whId = ((Number) purchase.get("warehouse_id")).longValue();
        String docNum = String.valueOf(purchase.get("series")).trim() + "-" + String.valueOf(purchase.get("number")).trim();

        List<Map<String, Object>> items = jdbc.sql("""
            SELECT pi.id, pi.product_id, pi.lot_id, pi.total_quantity_base, l.lot_code, l.expiration_date
            FROM purchase_items pi
            JOIN lots l ON l.id = pi.lot_id
            WHERE pi.purchase_id = :pId
            ORDER BY pi.product_id ASC, pi.id ASC
            """)
                .param("pId", purchaseId)
                .query()
                .listOfRows();

        List<Long> sortedProductIds = items.stream()
                .map(it -> ((Number) it.get("product_id")).longValue())
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
        for (Long pid : sortedProductIds) {
            inventoryService.lockOrCreateStockBalance(whId, pid);
        }

        for (Map<String, Object> it : items) {
            Long prodId = ((Number) it.get("product_id")).longValue();
            Long lotId = ((Number) it.get("lot_id")).longValue();
            int qtyToRevert = ((Number) it.get("total_quantity_base")).intValue();
            String lotCode = String.valueOf(it.get("lot_code"));
            LocalDate expDate = ((java.sql.Date) it.get("expiration_date")).toLocalDate();

            Map<String, Object> lotRow = jdbc.sql("""
                SELECT stock_base, status
                FROM lot_stock
                WHERE warehouse_id = :whId AND lot_id = :lotId
                FOR UPDATE
                """)
                    .param("whId", whId)
                    .param("lotId", lotId)
                    .query()
                    .listOfRows()
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new BusinessException("No existe existencia del lote " + lotCode + " en almacén."));

            int curLotStock = ((Number) lotRow.get("stock_base")).intValue();
            if (curLotStock < qtyToRevert) {
                throw new BusinessException("No se puede anular la compra: el lote " + lotCode
                        + " ya tiene unidades vendidas o consumidas (disponible: " + curLotStock + ", compra: " + qtyToRevert + ").");
            }

            Map<String, Object> bal = inventoryService.lockOrCreateStockBalance(whId, prodId);
            int curProdStock = ((Number) bal.get("stock_base")).intValue();
            int newLotStock = curLotStock - qtyToRevert;
            int newProdStock = curProdStock - qtyToRevert;
            String curStatus = String.valueOf(lotRow.get("status"));
            String nextLotStatus = newLotStock == 0
                    ? "EXHAUSTED"
                    : ("QUARANTINE".equals(curStatus)
                            ? "QUARANTINE"
                            : (expDate.isBefore(LocalDate.now()) ? "EXPIRED" : "ACTIVE"));

            jdbc.sql("UPDATE lot_stock SET stock_base = :s, status = :st WHERE warehouse_id = :wh AND lot_id = :l")
                    .param("s", newLotStock)
                    .param("st", nextLotStatus)
                    .param("wh", whId)
                    .param("l", lotId)
                    .update();

            jdbc.sql("UPDATE stock_balances SET stock_base = :s, updated_at = now() WHERE warehouse_id = :wh AND product_id = :p")
                    .param("s", newProdStock)
                    .param("wh", whId)
                    .param("p", prodId)
                    .update();

            Map<String, Object> origMov = jdbc.sql("""
                SELECT id, unit_cost
                FROM inventory_movements
                WHERE warehouse_id = :whId
                  AND product_id = :prodId
                  AND lot_id = :lotId
                  AND movement_type = 'PURCHASE'
                  AND reference_table = 'purchases'
                  AND reference_id = :pId
                ORDER BY id DESC
                LIMIT 1
                """)
                    .param("whId", whId)
                    .param("prodId", prodId)
                    .param("lotId", lotId)
                    .param("pId", purchaseId)
                    .query()
                    .listOfRows()
                    .stream()
                    .findFirst()
                    .orElse(Map.of());

            Long origMovId = origMov.get("id") != null ? ((Number) origMov.get("id")).longValue() : null;
            BigDecimal origUnitCost = origMov.get("unit_cost") != null
                    ? (BigDecimal) origMov.get("unit_cost")
                    : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

            jdbc.sql("""
                INSERT INTO inventory_movements (
                    warehouse_id, product_id, lot_id, movement_type, direction,
                    quantity_base, unit_cost, lot_balance_after, product_balance_after,
                    reference_table, reference_id, document_number, reverses_movement_id, created_by
                ) VALUES (
                    :whId, :prodId, :lotId, 'VOID_REVERSAL', -1,
                    :qty, :cost, :lotAfter, :prodAfter,
                    'purchases', :refId, :docNum, :revId, :userId
                )
                """)
                    .param("whId", whId)
                    .param("prodId", prodId)
                    .param("lotId", lotId)
                    .param("qty", qtyToRevert)
                    .param("cost", origUnitCost)
                    .param("lotAfter", newLotStock)
                    .param("prodAfter", newProdStock)
                    .param("refId", purchaseId)
                    .param("docNum", "REV-" + docNum)
                    .param("revId", origMovId)
                    .param("userId", actorId)
                    .update();
        }

        // Recalcular COSP desde el kardex para cada producto afectado
        for (Long pid : sortedProductIds) {
            BigDecimal recalculatedAvgCost = recalculateAvgCostFromKardex(whId, pid);
            jdbc.sql("""
                UPDATE stock_balances
                SET avg_cost = :avgCost, updated_at = now()
                WHERE warehouse_id = :whId AND product_id = :prodId
                """)
                    .param("avgCost", recalculatedAvgCost)
                    .param("whId", whId)
                    .param("prodId", pid)
                    .update();
        }

        jdbc.sql("UPDATE purchases SET status = 'VOIDED' WHERE id = :id")
                .param("id", purchaseId)
                .update();

        jdbc.sql("UPDATE payables SET balance = 0.00, status = 'VOIDED' WHERE purchase_id = :id AND status = 'OPEN'")
                .param("id", purchaseId)
                .update();

        auditService.recordAudit(
                actorId,
                authorizedBy,
                "PURCHASE_VOIDED",
                "purchases",
                purchaseId,
                Map.of("status", "CONFIRMED", "documentNumber", docNum),
                Map.of("status", "VOIDED", "itemsReverted", items.size())
        );

        return Map.of("id", purchaseId, "documentNumber", docNum, "status", "VOIDED", "itemsReverted", items.size());
    }

    private BigDecimal recalculateAvgCostFromKardex(Long warehouseId, Long productId) {
        List<Map<String, Object>> movements = jdbc.sql("""
            SELECT movement_type, direction, quantity_base, COALESCE(unit_cost, 0.0000) AS unit_cost
            FROM inventory_movements
            WHERE warehouse_id = :whId AND product_id = :prodId
            ORDER BY id ASC
            """)
                .param("whId", warehouseId)
                .param("prodId", productId)
                .query()
                .listOfRows();

        int runningQty = 0;
        BigDecimal runningAvg = BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.COST_SCALE, RoundingMode.HALF_UP);

        for (Map<String, Object> m : movements) {
            String movType = String.valueOf(m.get("movement_type"));
            int dir = ((Number) m.get("direction")).intValue();
            int qty = ((Number) m.get("quantity_base")).intValue();
            BigDecimal unitCost = (BigDecimal) m.get("unit_cost");

            if (dir > 0) {
                BigDecimal lineCost = unitCost.multiply(BigDecimal.valueOf(qty));
                runningAvg = MoneyAndTaxCalculator.calculateWeightedAverageCost(runningQty, runningAvg, qty, lineCost);
                runningQty += qty;
            } else {
                if ("VOID_REVERSAL".equals(movType)) {
                    BigDecimal currentValued = runningAvg.multiply(BigDecimal.valueOf(Math.max(0, runningQty)));
                    BigDecimal reversedValued = unitCost.multiply(BigDecimal.valueOf(qty));
                    runningQty = Math.max(0, runningQty - qty);
                    if (runningQty > 0) {
                        BigDecimal netValued = currentValued.subtract(reversedValued);
                        if (netValued.compareTo(BigDecimal.ZERO) < 0) {
                            netValued = BigDecimal.ZERO;
                        }
                        runningAvg = netValued.divide(BigDecimal.valueOf(runningQty), MoneyAndTaxCalculator.COST_SCALE, RoundingMode.HALF_UP);
                    } else {
                        runningAvg = BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.COST_SCALE, RoundingMode.HALF_UP);
                    }
                } else {
                    runningQty = Math.max(0, runningQty - qty);
                    if (runningQty == 0) {
                        runningAvg = BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.COST_SCALE, RoundingMode.HALF_UP);
                    }
                }
            }
        }

        return runningAvg;
    }

    public List<Map<String, Object>> listPayables(String status) {
        return listPayables(null, status, 0, 100);
    }

    public List<Map<String, Object>> listPayables(Long branchId, String status, int page, int size) {
        String stFilter = (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status)) ? "" : status.trim().toUpperCase();
        int safeSize = Math.min(200, Math.max(1, size));
        int safeOffset = Math.max(0, page) * safeSize;
        return jdbc.sql("""
            SELECT pay.id, pay.supplier_id, s.ruc AS supplier_ruc, s.business_name AS supplier_name,
                   pay.purchase_id, (p.series || '-' || p.number) AS document_number,
                   p.issue_date, pay.original_amount, pay.balance, pay.due_date, pay.status,
                   COALESCE((SELECT COUNT(*) FROM payable_payments pp WHERE pp.payable_id = pay.id), 0) AS payment_count
            FROM payables pay
            JOIN suppliers s ON s.id = pay.supplier_id
            JOIN purchases p ON p.id = pay.purchase_id
            JOIN warehouses w ON w.id = p.warehouse_id
            WHERE (:st = '' OR pay.status = :st)
              AND (:branchId IS NULL OR w.branch_id = :branchId)
            ORDER BY CASE WHEN pay.status = 'OPEN' THEN 0 ELSE 1 END, pay.due_date ASC NULLS LAST, pay.id DESC
            LIMIT :lim OFFSET :off
            """)
                .param("st", stFilter)
                .param("branchId", branchId)
                .param("lim", safeSize)
                .param("off", safeOffset)
                .query()
                .listOfRows();
    }

    @Transactional
    public Map<String, Object> registerPayablePayment(
            Long payableId,
            BigDecimal amountInput,
            String paymentMethod,
            String referenceCode,
            Long userId
    ) {
        return registerPayablePayment(payableId, amountInput, paymentMethod, referenceCode, userId, null);
    }

    @Transactional
    public Map<String, Object> registerPayablePayment(
            Long payableId,
            BigDecimal amountInput,
            String paymentMethod,
            String referenceCode,
            Long userId,
            Long actorBranchId
    ) {
        if (amountInput == null || amountInput.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("El monto del pago debe ser mayor a 0.");
        }
        BigDecimal amount = amountInput.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        String method = (paymentMethod != null && !paymentMethod.isBlank()) ? paymentMethod.trim().toUpperCase() : "TRANSFER";
        Long actorId = userId != null ? userId : 1L;

        Map<String, Object> payable = jdbc.sql("""
            SELECT pay.id, pay.supplier_id, pay.purchase_id, pay.balance, pay.status, w.branch_id
            FROM payables pay
            JOIN purchases p ON p.id = pay.purchase_id
            JOIN warehouses w ON w.id = p.warehouse_id
            WHERE pay.id = :id
            FOR UPDATE OF pay
            """)
                .param("id", payableId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Cuenta por pagar no encontrada: #" + payableId));

        Long payBranchId = ((Number) payable.get("branch_id")).longValue();
        if (actorBranchId != null && !actorBranchId.equals(payBranchId)) {
            throw new BusinessException("No puede pagar una cuenta por pagar perteneciente a otra sede.");
        }

        if (!"OPEN".equals(payable.get("status"))) {
            throw new BusinessException("La cuenta por pagar #" + payableId + " no está abierta (estado: " + payable.get("status") + ").");
        }
        BigDecimal currentBalance = ((BigDecimal) payable.get("balance"))
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        if (amount.compareTo(currentBalance) > 0) {
            throw new BusinessException("El monto (" + amount + ") excede el saldo pendiente (" + currentBalance + ").");
        }

        jdbc.sql("""
            INSERT INTO payable_payments (payable_id, amount, payment_method, reference_code, paid_by)
            VALUES (:payId, :amt, :method, :ref, :userId)
            """)
                .param("payId", payableId)
                .param("amt", amount)
                .param("method", method)
                .param("ref", referenceCode)
                .param("userId", actorId)
                .update();

        BigDecimal newBalance = currentBalance.subtract(amount).setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        String nextStatus = newBalance.compareTo(BigDecimal.ZERO) == 0 ? "PAID" : "OPEN";

        jdbc.sql("UPDATE payables SET balance = :bal, status = :st WHERE id = :id")
                .param("bal", newBalance)
                .param("st", nextStatus)
                .param("id", payableId)
                .update();

        auditService.recordAudit(
                actorId,
                actorId,
                "PAYABLE_PAYMENT",
                "payables",
                payableId,
                Map.of("balance", currentBalance, "status", "OPEN"),
                Map.of("amountPaid", amount, "balance", newBalance, "status", nextStatus, "method", method)
        );

        return Map.of(
                "payableId", payableId,
                "amountPaid", amount,
                "newBalance", newBalance,
                "status", nextStatus
        );
    }
}
