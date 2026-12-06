package pe.farmacia.erp.modules.inventory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;
import pe.farmacia.erp.common.SupervisorAuditService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class InventoryFefoService {

    private final JdbcClient jdbc;
    private final SupervisorAuditService auditService;
    private static final DateTimeFormatter AUTO_LOT_FMT = DateTimeFormatter.ofPattern("ddMMyy");

    public InventoryFefoService(JdbcClient jdbc, SupervisorAuditService auditService) {
        this.jdbc = jdbc;
        this.auditService = auditService;
    }

    public record FefoLotAllocation(
            Long lotId,
            String lotCode,
            LocalDate expirationDate,
            Integer allocatedBase,
            Integer remainingLotStock,
            Long daysToExpire,
            String semaphore
    ) {}

    public record FefoPreviewResponse(
            Long warehouseId,
            Long productId,
            Integer requestedBase,
            Integer availableTotalBase,
            Boolean sufficient,
            String summaryText,
            List<FefoLotAllocation> allocations
    ) {}

    public void validateWarehouseInBranch(Long warehouseId, Long branchId) {
        if (warehouseId == null) {
            throw new BusinessException("Debe indicar el almacén.");
        }
        Long bId = branchId != null ? branchId : 1L;
        Long valid = jdbc.sql("SELECT id FROM warehouses WHERE id = :wId AND branch_id = :bId AND is_active = TRUE")
                .param("wId", warehouseId)
                .param("bId", bId)
                .query(Long.class)
                .optional()
                .orElse(null);
        if (valid == null) {
            throw new BusinessException("El almacén #" + warehouseId + " no existe, está inactivo o no pertenece a su sede.");
        }
    }

    public FefoPreviewResponse previewFefoAllocation(Long warehouseId, Long productId, Integer requestedBase) {
        int req = (requestedBase == null || requestedBase <= 0) ? 1 : requestedBase;
        String sql = """
            SELECT l.id AS lot_id, l.lot_code, l.expiration_date, ls.stock_base,
                   (l.expiration_date - CURRENT_DATE) AS days_to_expire
            FROM lot_stock ls
            JOIN lots l ON l.id = ls.lot_id
            WHERE ls.warehouse_id = :whId
              AND l.product_id = :prodId
              AND ls.stock_base > 0
              AND ls.status = 'ACTIVE'
              AND l.expiration_date >= CURRENT_DATE
            ORDER BY l.expiration_date ASC, ls.entry_date ASC, l.id ASC
            """;

        List<Map<String, Object>> rows = jdbc.sql(sql)
                .param("whId", warehouseId)
                .param("prodId", productId)
                .query()
                .listOfRows();

        int remainingToAllocate = req;
        int totalAvailable = 0;
        List<FefoLotAllocation> allocations = new ArrayList<>();
        List<String> summaryParts = new ArrayList<>();

        for (Map<String, Object> r : rows) {
            int stock = ((Number) r.get("stock_base")).intValue();
            totalAvailable += stock;
            if (remainingToAllocate > 0) {
                int take = Math.min(remainingToAllocate, stock);
                remainingToAllocate -= take;
                long days = ((Number) r.get("days_to_expire")).longValue();
                String sem = days < 0 ? "VENCIDO" : (days <= 30 ? "ROJO_30" : (days <= 90 ? "AMARILLO_90" : "VERDE"));
                String lotCode = (String) r.get("lot_code");
                LocalDate exp = ((java.sql.Date) r.get("expiration_date")).toLocalDate();

                allocations.add(new FefoLotAllocation(
                        ((Number) r.get("lot_id")).longValue(),
                        lotCode,
                        exp,
                        take,
                        stock - take,
                        days,
                        sem
                ));
                summaryParts.add(lotCode + " (" + take + " und | Venc: " + exp + ")");
            }
        }

        boolean sufficient = (remainingToAllocate == 0);
        String summary = summaryParts.isEmpty() ? "SIN LOTES DISPONIBLES" : String.join(" + ", summaryParts);
        return new FefoPreviewResponse(warehouseId, productId, req, totalAvailable, sufficient, summary, allocations);
    }

    /**
     * Genera codigo automatico SL-ddMMyy (con sufijo -2, -3 si ya existe para ese producto).
     */
    public String generateAutoLotCode(Long productId, LocalDate expirationDate) {
        LocalDate exp = (expirationDate != null) ? expirationDate : LocalDate.now().plusYears(1);
        String baseCode = "SL-" + exp.format(AUTO_LOT_FMT);
        String candidate = baseCode;
        int suffix = 2;

        while (true) {
            Integer count = jdbc.sql("SELECT COUNT(*) FROM lots WHERE product_id = :prodId AND UPPER(lot_code) = :code")
                    .param("prodId", productId)
                    .param("code", candidate.toUpperCase())
                    .query(Integer.class)
                    .single();
            if (count == 0) {
                return candidate;
            }
            candidate = baseCode + "-" + suffix;
            suffix++;
        }
    }

    /**
     * Bloquea el saldo del producto en el almacen (SELECT ... FOR UPDATE) para serializar el Kardex.
     */
    public Map<String, Object> lockOrCreateStockBalance(Long warehouseId, Long productId) {
        jdbc.sql("""
            INSERT INTO stock_balances (warehouse_id, product_id, stock_base, avg_cost, last_cost)
            VALUES (:whId, :prodId, 0, 0, 0)
            ON CONFLICT (warehouse_id, product_id) DO NOTHING
            """)
                .param("whId", warehouseId)
                .param("prodId", productId)
                .update();

        return jdbc.sql("""
            SELECT stock_base, avg_cost, last_cost
            FROM stock_balances
            WHERE warehouse_id = :whId AND product_id = :prodId
            FOR UPDATE
            """)
                .param("whId", warehouseId)
                .param("prodId", productId)
                .query()
                .singleRow();
    }

    /**
     * Descuenta stock atomicamente siguiendo orden FEFO estricto dentro de una transaccion activa.
     */
    @Transactional
    public List<FefoLotAllocation> consumeFefoStock(
            Long warehouseId,
            Long productId,
            Integer quantityBase,
            String movementType,
            String referenceTable,
            Long referenceId,
            String documentNumber,
            Long userId
    ) {
        Map<String, Object> bal = lockOrCreateStockBalance(warehouseId, productId);
        int currentProdStock = ((Number) bal.get("stock_base")).intValue();
        BigDecimal avgCost = (BigDecimal) bal.get("avg_cost");

        if (currentProdStock < quantityBase) {
            String prodName = jdbc.sql("SELECT name FROM products WHERE id = :id")
                    .param("id", productId).query(String.class).single();
            throw new BusinessException("Stock insuficiente para " + prodName + ". Disponible: " + currentProdStock + ", Solicitado: " + quantityBase);
        }

        List<Map<String, Object>> lots = jdbc.sql("""
            SELECT l.id AS lot_id, l.lot_code, l.expiration_date, ls.stock_base,
                   (l.expiration_date - CURRENT_DATE) AS days_to_expire
            FROM lot_stock ls
            JOIN lots l ON l.id = ls.lot_id
            WHERE ls.warehouse_id = :whId
              AND l.product_id = :prodId
              AND ls.stock_base > 0
              AND ls.status = 'ACTIVE'
              AND l.expiration_date >= CURRENT_DATE
            ORDER BY l.expiration_date ASC, ls.entry_date ASC, l.id ASC
            FOR UPDATE OF ls
            """)
                .param("whId", warehouseId)
                .param("prodId", productId)
                .query()
                .listOfRows();

        int sellableStock = lots.stream()
                .mapToInt(r -> ((Number) r.get("stock_base")).intValue())
                .sum();
        if (sellableStock < quantityBase) {
            String prodName = jdbc.sql("SELECT name FROM products WHERE id = :id")
                    .param("id", productId).query(String.class).single();
            throw new BusinessException("Stock vigente (no vencido) insuficiente para " + prodName
                    + ". Disponible vigente: " + sellableStock + ", Solicitado: " + quantityBase);
        }

        int remaining = quantityBase;
        int runningProductStock = currentProdStock;
        List<FefoLotAllocation> consumed = new ArrayList<>();

        for (Map<String, Object> r : lots) {
            if (remaining <= 0) break;
            Long lotId = ((Number) r.get("lot_id")).longValue();
            int lotStock = ((Number) r.get("stock_base")).intValue();
            int take = Math.min(remaining, lotStock);
            int newLotBalance = lotStock - take;
            runningProductStock -= take;
            remaining -= take;

            String newStatus = (newLotBalance == 0) ? "EXHAUSTED" : "ACTIVE";
            jdbc.sql("""
                UPDATE lot_stock
                SET stock_base = :newStock, status = :status
                WHERE warehouse_id = :whId AND lot_id = :lotId
                """)
                    .param("newStock", newLotBalance)
                    .param("status", newStatus)
                    .param("whId", warehouseId)
                    .param("lotId", lotId)
                    .update();

            jdbc.sql("""
                INSERT INTO inventory_movements (
                    warehouse_id, product_id, lot_id, movement_type, direction,
                    quantity_base, unit_cost, lot_balance_after, product_balance_after,
                    reference_table, reference_id, document_number, created_by
                ) VALUES (
                    :whId, :prodId, :lotId, :movType, -1,
                    :qty, :cost, :lotAfter, :prodAfter,
                    :refTable, :refId, :docNum, :userId
                )
                """)
                    .param("whId", warehouseId)
                    .param("prodId", productId)
                    .param("lotId", lotId)
                    .param("movType", movementType)
                    .param("qty", take)
                    .param("cost", avgCost)
                    .param("lotAfter", newLotBalance)
                    .param("prodAfter", runningProductStock)
                    .param("refTable", referenceTable)
                    .param("refId", referenceId)
                    .param("docNum", documentNumber)
                    .param("userId", userId)
                    .update();

            long days = ((Number) r.get("days_to_expire")).longValue();
            String sem = days < 0 ? "VENCIDO" : (days <= 30 ? "ROJO_30" : (days <= 90 ? "AMARILLO_90" : "VERDE"));
            consumed.add(new FefoLotAllocation(
                    lotId,
                    (String) r.get("lot_code"),
                    ((java.sql.Date) r.get("expiration_date")).toLocalDate(),
                    take,
                    newLotBalance,
                    days,
                    sem
            ));
        }

        if (remaining > 0) {
            throw new BusinessException("No hay suficientes lotes activos para cubrir " + quantityBase + " unidades.");
        }

        jdbc.sql("""
            UPDATE stock_balances
            SET stock_base = :newStock, updated_at = now()
            WHERE warehouse_id = :whId AND product_id = :prodId
            """)
                .param("newStock", runningProductStock)
                .param("whId", warehouseId)
                .param("prodId", productId)
                .update();

        return consumed;
    }

    /**
     * Crea o incrementa un lote e inserta el movimiento de ingreso en el Kardex.
     */
    @Transactional
    public Long addStockToLot(
            Long warehouseId,
            Long productId,
            String lotCodeInput,
            LocalDate expirationDate,
            Integer quantityBase,
            BigDecimal unitCostBase,
            BigDecimal newAvgCostOrNull,
            String movementType,
            String referenceTable,
            Long referenceId,
            String documentNumber,
            Long userId
    ) {
        Map<String, Object> bal = lockOrCreateStockBalance(warehouseId, productId);
        int currentProdStock = ((Number) bal.get("stock_base")).intValue();
        BigDecimal currentAvgCost = (BigDecimal) bal.get("avg_cost");

        boolean isAuto = (lotCodeInput == null || lotCodeInput.isBlank());
        String finalLotCode = isAuto ? generateAutoLotCode(productId, expirationDate) : lotCodeInput.trim().toUpperCase();
        LocalDate targetExp = (expirationDate != null) ? expirationDate : LocalDate.now().plusYears(1);

        jdbc.sql("""
            INSERT INTO lots (product_id, lot_code, expiration_date, is_auto_generated)
            VALUES (:prodId, :code, :exp, :isAuto)
            ON CONFLICT (product_id, lot_code) DO NOTHING
            """)
                .param("prodId", productId)
                .param("code", finalLotCode)
                .param("exp", targetExp)
                .param("isAuto", isAuto)
                .update();

        Map<String, Object> lotMeta = jdbc.sql("""
            SELECT id, expiration_date
            FROM lots
            WHERE product_id = :prodId AND UPPER(lot_code) = :code
            """)
                .param("prodId", productId)
                .param("code", finalLotCode)
                .query()
                .singleRow();
        Long lotId = ((Number) lotMeta.get("id")).longValue();
        LocalDate lotExpDate = ((java.sql.Date) lotMeta.get("expiration_date")).toLocalDate();

        jdbc.sql("""
            INSERT INTO lot_stock (warehouse_id, lot_id, stock_initial, stock_base, entry_date, unit_cost_entry, status)
            VALUES (:whId, :lotId, :qty, 0, CURRENT_DATE, :cost, CASE WHEN :expDate < CURRENT_DATE THEN 'EXPIRED' ELSE 'ACTIVE' END)
            ON CONFLICT (warehouse_id, lot_id) DO NOTHING
            """)
                .param("whId", warehouseId)
                .param("lotId", lotId)
                .param("qty", quantityBase)
                .param("cost", unitCostBase != null ? unitCostBase : currentAvgCost)
                .param("expDate", lotExpDate)
                .update();

        int currentLotStock = jdbc.sql("""
            SELECT stock_base FROM lot_stock WHERE warehouse_id = :whId AND lot_id = :lotId FOR UPDATE
            """)
                .param("whId", warehouseId)
                .param("lotId", lotId)
                .query(Integer.class)
                .single();

        int newLotStock = currentLotStock + quantityBase;
        int newProdStock = currentProdStock + quantityBase;

        jdbc.sql("""
            UPDATE lot_stock
            SET stock_base = :newStock,
                stock_initial = CASE WHEN stock_initial < :newStock THEN :newStock ELSE stock_initial END,
                status = CASE
                    WHEN status = 'QUARANTINE' THEN 'QUARANTINE'
                    WHEN :expDate < CURRENT_DATE THEN 'EXPIRED'
                    ELSE 'ACTIVE'
                END
            WHERE warehouse_id = :whId AND lot_id = :lotId
            """)
                .param("newStock", newLotStock)
                .param("expDate", lotExpDate)
                .param("whId", warehouseId)
                .param("lotId", lotId)
                .update();

        BigDecimal updatedAvgCost = (newAvgCostOrNull != null) ? newAvgCostOrNull : currentAvgCost;
        BigDecimal updatedLastCost = (unitCostBase != null && unitCostBase.compareTo(BigDecimal.ZERO) > 0) ? unitCostBase : (BigDecimal) bal.get("last_cost");

        jdbc.sql("""
            UPDATE stock_balances
            SET stock_base = :newStock, avg_cost = :avgCost, last_cost = :lastCost, updated_at = now()
            WHERE warehouse_id = :whId AND product_id = :prodId
            """)
                .param("newStock", newProdStock)
                .param("avgCost", updatedAvgCost)
                .param("lastCost", updatedLastCost)
                .param("whId", warehouseId)
                .param("prodId", productId)
                .update();

        jdbc.sql("""
            INSERT INTO inventory_movements (
                warehouse_id, product_id, lot_id, movement_type, direction,
                quantity_base, unit_cost, lot_balance_after, product_balance_after,
                reference_table, reference_id, document_number, created_by
            ) VALUES (
                :whId, :prodId, :lotId, :movType, 1,
                :qty, :cost, :lotAfter, :prodAfter,
                :refTable, :refId, :docNum, :userId
            )
            """)
                .param("whId", warehouseId)
                .param("prodId", productId)
                .param("lotId", lotId)
                .param("movType", movementType)
                .param("qty", quantityBase)
                .param("cost", unitCostBase != null ? unitCostBase : updatedAvgCost)
                .param("lotAfter", newLotStock)
                .param("prodAfter", newProdStock)
                .param("refTable", referenceTable)
                .param("refId", referenceId)
                .param("docNum", documentNumber)
                .param("userId", userId)
                .update();

        return lotId;
    }

    public record AdjustmentItemRequest(
            Long productId,
            Long lotId,
            String lotCode,
            LocalDate expirationDate,
            Integer quantityBase,
            BigDecimal unitCost
    ) {}

    public record CreateAdjustmentRequest(
            Long warehouseId,
            String adjustmentType, // IN_08, OUT_09, OPENING_37
            String documentNumber,
            String reason,
            Long userId,
            String supervisorPin,
            List<AdjustmentItemRequest> items
    ) {}

    /**
     * Registra Apertura (OPENING_37), Reajuste Ingreso (IN_08) o Reajuste Salida (OUT_09).
     * En OUT_09 valida estrictamente el stock del lote seleccionado, exige PIN de supervisor y graba en audit_log.
     */
    @Transactional
    public Long registerAdjustment(CreateAdjustmentRequest req) {
        if (req.items() == null || req.items().isEmpty()) {
            throw new BusinessException("El documento de ajuste debe contener al menos un item.");
        }
        for (AdjustmentItemRequest it : req.items()) {
            if (it.productId() == null || it.quantityBase() == null || it.quantityBase() <= 0) {
                throw new BusinessException("Cada ítem del ajuste debe indicar producto y cantidad mayor a 0.");
            }
        }
        Long userId = req.userId() != null ? req.userId() : 1L;
        Long approvedById = userId;
        if ("OUT_09".equals(req.adjustmentType())) {
            approvedById = auditService.verifySupervisorPin(req.supervisorPin(), null, userId);
        }

        String docNum = (req.documentNumber() == null || req.documentNumber().isBlank())
                ? "AJ-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase()
                : req.documentNumber().trim().toUpperCase();

        Long adjId = jdbc.sql("""
            INSERT INTO stock_adjustments (warehouse_id, adjustment_type, document_number, reason, created_by, approved_by)
            VALUES (:whId, :type, :docNum, :reason, :userId, :approvedBy)
            RETURNING id
            """)
                .param("whId", req.warehouseId())
                .param("type", req.adjustmentType())
                .param("docNum", docNum)
                .param("reason", req.reason() != null ? req.reason() : "Ajuste de inventario")
                .param("userId", userId)
                .param("approvedBy", approvedById)
                .query(Long.class)
                .single();

        // Orden deterministico anti-deadlock por productId ASC
        List<Long> sortedProductIds = req.items().stream()
                .map(AdjustmentItemRequest::productId)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
        for (Long pid : sortedProductIds) {
            lockOrCreateStockBalance(req.warehouseId(), pid);
        }

        for (AdjustmentItemRequest item : req.items()) {
            if ("OUT_09".equals(req.adjustmentType())) {
                if (item.lotId() == null) {
                    throw new BusinessException("Para Reajuste de Salida (09) debe seleccionar el Lote/Fecha de Vencimiento.");
                }
                Map<String, Object> bal = lockOrCreateStockBalance(req.warehouseId(), item.productId());
                int prodStock = ((Number) bal.get("stock_base")).intValue();
                BigDecimal avgCost = (BigDecimal) bal.get("avg_cost");

                Map<String, Object> lotRow = jdbc.sql("""
                    SELECT ls.stock_base, ls.status, l.product_id, l.expiration_date
                    FROM lot_stock ls
                    JOIN lots l ON l.id = ls.lot_id
                    WHERE ls.warehouse_id = :whId AND ls.lot_id = :lotId
                    FOR UPDATE OF ls
                    """)
                        .param("whId", req.warehouseId())
                        .param("lotId", item.lotId())
                        .query()
                        .listOfRows()
                        .stream()
                        .findFirst()
                        .orElseThrow(() -> new BusinessException("El lote seleccionado no existe en este almacen."));

                if (((Number) lotRow.get("product_id")).longValue() != item.productId()) {
                    throw new BusinessException("El lote #" + item.lotId() + " no pertenece al producto seleccionado.");
                }
                int lotStock = ((Number) lotRow.get("stock_base")).intValue();

                if (lotStock < item.quantityBase()) {
                    throw new BusinessException("Stock insuficiente en el lote seleccionado. Stock del lote: " + lotStock + ", Solicitado: " + item.quantityBase());
                }

                int newLotStock = lotStock - item.quantityBase();
                int newProdStock = prodStock - item.quantityBase();
                String currentStatus = String.valueOf(lotRow.get("status"));
                LocalDate expDate = ((java.sql.Date) lotRow.get("expiration_date")).toLocalDate();
                String nextStatus = newLotStock == 0
                        ? "EXHAUSTED"
                        : ("QUARANTINE".equals(currentStatus)
                                ? "QUARANTINE"
                                : (expDate.isBefore(LocalDate.now()) ? "EXPIRED" : "ACTIVE"));

                jdbc.sql("UPDATE lot_stock SET stock_base = :s, status = :st WHERE warehouse_id = :wh AND lot_id = :l")
                        .param("s", newLotStock)
                        .param("st", nextStatus)
                        .param("wh", req.warehouseId())
                        .param("l", item.lotId())
                        .update();

                jdbc.sql("UPDATE stock_balances SET stock_base = :s, updated_at = now() WHERE warehouse_id = :wh AND product_id = :p")
                        .param("s", newProdStock)
                        .param("wh", req.warehouseId())
                        .param("p", item.productId())
                        .update();

                jdbc.sql("""
                    INSERT INTO stock_adjustment_items (adjustment_id, product_id, lot_id, quantity_base, unit_cost)
                    VALUES (:adjId, :prodId, :lotId, :qty, :cost)
                    """)
                        .param("adjId", adjId)
                        .param("prodId", item.productId())
                        .param("lotId", item.lotId())
                        .param("qty", item.quantityBase())
                        .param("cost", avgCost)
                        .update();

                jdbc.sql("""
                    INSERT INTO inventory_movements (
                        warehouse_id, product_id, lot_id, movement_type, direction,
                        quantity_base, unit_cost, lot_balance_after, product_balance_after,
                        reference_table, reference_id, document_number, created_by
                    ) VALUES (
                        :whId, :prodId, :lotId, 'ADJUST_OUT', -1,
                        :qty, :cost, :lotAfter, :prodAfter,
                        'stock_adjustments', :adjId, :docNum, :userId
                    )
                    """)
                        .param("whId", req.warehouseId())
                        .param("prodId", item.productId())
                        .param("lotId", item.lotId())
                        .param("qty", item.quantityBase())
                        .param("cost", avgCost)
                        .param("lotAfter", newLotStock)
                        .param("prodAfter", newProdStock)
                        .param("adjId", adjId)
                        .param("docNum", docNum)
                        .param("userId", userId)
                        .update();

                auditService.recordAudit(
                        userId,
                        approvedById,
                        "STOCK_ADJUSTMENT_OUT",
                        "stock_adjustments",
                        adjId,
                        Map.of("productId", item.productId(), "lotId", item.lotId(), "lotStockBefore", lotStock, "productStockBefore", prodStock),
                        Map.of("productId", item.productId(), "lotId", item.lotId(), "quantityDeducted", item.quantityBase(), "lotStockAfter", newLotStock, "productStockAfter", newProdStock, "reason", req.reason() != null ? req.reason() : "")
                );
            } else {
                String movType = "OPENING_37".equals(req.adjustmentType()) ? "OPENING" : "ADJUST_IN";
                BigDecimal newAvgCost = null;
                if (item.unitCost() != null && item.unitCost().compareTo(BigDecimal.ZERO) > 0) {
                    Map<String, Object> bal = lockOrCreateStockBalance(req.warehouseId(), item.productId());
                    int prevStock = ((Number) bal.get("stock_base")).intValue();
                    BigDecimal prevAvg = (BigDecimal) bal.get("avg_cost");
                    BigDecimal totalEnteredCost = item.unitCost().multiply(BigDecimal.valueOf(item.quantityBase()));
                    newAvgCost = MoneyAndTaxCalculator.calculateWeightedAverageCost(
                            prevStock, prevAvg, item.quantityBase(), totalEnteredCost
                    );
                }

                Long lotId = addStockToLot(
                        req.warehouseId(),
                        item.productId(),
                        item.lotCode(),
                        item.expirationDate() != null ? item.expirationDate() : LocalDate.now().plusYears(1),
                        item.quantityBase(),
                        item.unitCost(),
                        newAvgCost,
                        movType,
                        "stock_adjustments",
                        adjId,
                        docNum,
                        userId
                );
                jdbc.sql("""
                    INSERT INTO stock_adjustment_items (adjustment_id, product_id, lot_id, quantity_base, unit_cost)
                    VALUES (:adjId, :prodId, :lotId, :qty, :cost)
                    """)
                        .param("adjId", adjId)
                        .param("prodId", item.productId())
                        .param("lotId", lotId)
                        .param("qty", item.quantityBase())
                        .param("cost", item.unitCost())
                        .update();

                auditService.recordAudit(
                        userId,
                        approvedById,
                        "OPENING_37".equals(req.adjustmentType()) ? "STOCK_OPENING" : "STOCK_ADJUSTMENT_IN",
                        "stock_adjustments",
                        adjId,
                        null,
                        Map.of("productId", item.productId(), "lotId", lotId, "quantityAdded", item.quantityBase(), "unitCost", item.unitCost() != null ? item.unitCost() : BigDecimal.ZERO)
                );
            }
        }

        return adjId;
    }

    public List<Map<String, Object>> getProductLotsInWarehouse(Long warehouseId, Long productId) {
        return jdbc.sql("""
            SELECT l.id AS lot_id, l.lot_code, l.expiration_date, l.is_auto_generated,
                   ls.stock_initial, ls.stock_base, ls.entry_date, ls.unit_cost_entry, ls.status,
                   (l.expiration_date - CURRENT_DATE) AS days_to_expire
            FROM lot_stock ls
            JOIN lots l ON l.id = ls.lot_id
            WHERE ls.warehouse_id = :whId AND l.product_id = :prodId
            ORDER BY l.expiration_date ASC, l.id ASC
            """)
                .param("whId", warehouseId)
                .param("prodId", productId)
                .query()
                .listOfRows();
    }
}
