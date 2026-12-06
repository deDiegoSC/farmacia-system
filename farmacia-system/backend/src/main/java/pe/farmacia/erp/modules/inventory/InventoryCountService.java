package pe.farmacia.erp.modules.inventory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.SupervisorAuditService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Persiste Tomas de Inventario Fisico (Conteo Ciego) y genera ajustes automaticos IN_08 / OUT_09
 * dentro de una sola transaccion ACID autorizada con PIN de supervisor.
 */
@Service
public class InventoryCountService {

    private final JdbcClient jdbc;
    private final InventoryFefoService inventoryService;
    private final SupervisorAuditService auditService;

    public InventoryCountService(
            JdbcClient jdbc,
            InventoryFefoService inventoryService,
            SupervisorAuditService auditService
    ) {
        this.jdbc = jdbc;
        this.inventoryService = inventoryService;
        this.auditService = auditService;
    }

    public record CountItemReq(
            Long productId,
            Long lotId,
            Integer countedStockBase
    ) {}

    public record ApplyInventoryCountRequest(
            Long warehouseId,
            Long laboratoryId,
            Boolean blindCount,
            String reason,
            Long userId,
            String supervisorPin,
            List<CountItemReq> items
    ) {}

    public List<Map<String, Object>> listCounts(Long warehouseId) {
        StringBuilder sql = new StringBuilder("""
            SELECT ic.id, ic.warehouse_id, w.name AS warehouse_name,
                   ic.laboratory_id, COALESCE(l.name, 'Todos') AS laboratory_name,
                   ic.blind_count, ic.status, ic.created_at,
                   u.full_name AS created_by_name,
                   (SELECT COUNT(*) FROM inventory_count_items ici WHERE ici.count_id = ic.id) AS total_items,
                   COALESCE((SELECT SUM(ici.difference_base) FROM inventory_count_items ici WHERE ici.count_id = ic.id AND ici.difference_base > 0), 0) AS total_surplus,
                   COALESCE((SELECT SUM(ici.difference_base) FROM inventory_count_items ici WHERE ici.count_id = ic.id AND ici.difference_base < 0), 0) AS total_shortage
            FROM inventory_counts ic
            JOIN warehouses w ON w.id = ic.warehouse_id
            JOIN users u ON u.id = ic.created_by
            LEFT JOIN laboratories l ON l.id = ic.laboratory_id
            """);
        if (warehouseId != null) {
            sql.append(" WHERE ic.warehouse_id = :whId ");
        }
        sql.append(" ORDER BY ic.id DESC LIMIT 30");

        var spec = jdbc.sql(sql.toString());
        if (warehouseId != null) {
            spec = spec.param("whId", warehouseId);
        }
        return spec.query().listOfRows();
    }

    @Transactional
    public Map<String, Object> applyBlindCount(ApplyInventoryCountRequest req) {
        if (req.warehouseId() == null) {
            throw new BusinessException("Debe indicar el almacén de la toma de inventario.");
        }
        if (req.items() == null || req.items().isEmpty()) {
            throw new BusinessException("Debe ingresar al menos un conteo físico para aplicar la toma de inventario.");
        }
        Set<String> seenPairs = new HashSet<>();
        for (CountItemReq it : req.items()) {
            if (it.productId() == null || it.lotId() == null || it.countedStockBase() == null || it.countedStockBase() < 0) {
                throw new BusinessException("Cada ítem contado debe tener producto, lote y cantidad mayor o igual a 0.");
            }
            if (!seenPairs.add(it.productId() + ":" + it.lotId())) {
                throw new BusinessException("El lote #" + it.lotId() + " está duplicado en la toma de inventario.");
            }
        }

        Long authorizedBy = auditService.verifySupervisorPin(req.supervisorPin(), null, req.userId());
        Long userId = req.userId() != null ? req.userId() : authorizedBy;
        boolean blind = req.blindCount() == null || req.blindCount();
        String reason = (req.reason() != null && !req.reason().isBlank())
                ? req.reason().trim()
                : "Aplicación de Toma de Inventario Físico";

        Long countId = jdbc.sql("""
            INSERT INTO inventory_counts (warehouse_id, laboratory_id, blind_count, status, created_by)
            VALUES (:whId, :labId, :blind, 'APPLIED', :userId)
            RETURNING id
            """)
                .param("whId", req.warehouseId())
                .param("labId", req.laboratoryId())
                .param("blind", blind)
                .param("userId", userId)
                .query(Long.class)
                .single();

        // Orden deterministico de bloqueo por productId ASC
        List<Long> sortedProductIds = req.items().stream()
                .map(CountItemReq::productId)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
        for (Long pid : sortedProductIds) {
            inventoryService.lockOrCreateStockBalance(req.warehouseId(), pid);
        }

        List<CountItemReq> orderedItems = req.items().stream()
                .sorted(Comparator.comparing(CountItemReq::productId).thenComparing(CountItemReq::lotId))
                .toList();

        Long inAdjustmentId = null;
        Long outAdjustmentId = null;
        int surplusItems = 0;
        int shortageItems = 0;
        List<String> summaryLines = new ArrayList<>();

        for (CountItemReq item : orderedItems) {
            Map<String, Object> lotRow = jdbc.sql("""
                SELECT ls.stock_base, ls.status, l.product_id, l.lot_code, l.expiration_date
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
                    .orElseThrow(() -> new BusinessException("El lote #" + item.lotId() + " no existe en este almacén."));

            if (((Number) lotRow.get("product_id")).longValue() != item.productId()) {
                throw new BusinessException("El lote #" + item.lotId() + " no pertenece al producto #" + item.productId() + ".");
            }

            int systemStock = ((Number) lotRow.get("stock_base")).intValue();
            int countedStock = item.countedStockBase();
            int diff = countedStock - systemStock;
            String lotCode = (String) lotRow.get("lot_code");
            String lotStatus = String.valueOf(lotRow.get("status"));
            LocalDate expDate = ((java.sql.Date) lotRow.get("expiration_date")).toLocalDate();

            // difference_base es GENERATED ALWAYS STORED: NO incluirla en el INSERT
            jdbc.sql("""
                INSERT INTO inventory_count_items (
                    count_id, product_id, lot_id, counted_by, system_stock_base, counted_stock_base
                ) VALUES (
                    :countId, :prodId, :lotId, :userId, :sysStock, :cntStock
                )
                """)
                    .param("countId", countId)
                    .param("prodId", item.productId())
                    .param("lotId", item.lotId())
                    .param("userId", userId)
                    .param("sysStock", systemStock)
                    .param("cntStock", countedStock)
                    .update();

            if (diff == 0) {
                continue;
            }

            Map<String, Object> bal = inventoryService.lockOrCreateStockBalance(req.warehouseId(), item.productId());
            int curProdStock = ((Number) bal.get("stock_base")).intValue();
            BigDecimal avgCost = (BigDecimal) bal.get("avg_cost");

            if (diff > 0) {
                surplusItems++;
                String inDocNum = "INV-IN-" + countId;
                if (inAdjustmentId == null) {
                    inAdjustmentId = jdbc.sql("""
                        INSERT INTO stock_adjustments (warehouse_id, adjustment_type, document_number, reason, created_by, approved_by)
                        VALUES (:whId, 'IN_08', :docNum, :reason, :userId, :authBy)
                        RETURNING id
                        """)
                            .param("whId", req.warehouseId())
                            .param("docNum", inDocNum)
                            .param("reason", reason + " (Sobrante Conteo #" + countId + ")")
                            .param("userId", userId)
                            .param("authBy", authorizedBy)
                            .query(Long.class)
                            .single();
                }

                int newLotStock = systemStock + diff;
                int newProdStock = curProdStock + diff;

                String nextStatus = "QUARANTINE".equals(lotStatus)
                        ? "QUARANTINE"
                        : (expDate.isBefore(LocalDate.now()) ? "EXPIRED" : "ACTIVE");

                jdbc.sql("""
                    UPDATE lot_stock
                    SET stock_base = :newStock,
                        stock_initial = CASE WHEN stock_initial < :newStock THEN :newStock ELSE stock_initial END,
                        status = :st
                    WHERE warehouse_id = :whId AND lot_id = :lotId
                    """)
                        .param("newStock", newLotStock)
                        .param("st", nextStatus)
                        .param("whId", req.warehouseId())
                        .param("lotId", item.lotId())
                        .update();

                jdbc.sql("UPDATE stock_balances SET stock_base = :newStock, updated_at = now() WHERE warehouse_id = :whId AND product_id = :prodId")
                        .param("newStock", newProdStock)
                        .param("whId", req.warehouseId())
                        .param("prodId", item.productId())
                        .update();

                jdbc.sql("""
                    INSERT INTO stock_adjustment_items (adjustment_id, product_id, lot_id, quantity_base, unit_cost)
                    VALUES (:adjId, :prodId, :lotId, :qty, :cost)
                    """)
                        .param("adjId", inAdjustmentId)
                        .param("prodId", item.productId())
                        .param("lotId", item.lotId())
                        .param("qty", diff)
                        .param("cost", avgCost)
                        .update();

                jdbc.sql("""
                    INSERT INTO inventory_movements (
                        warehouse_id, product_id, lot_id, movement_type, direction,
                        quantity_base, unit_cost, lot_balance_after, product_balance_after,
                        reference_table, reference_id, document_number, created_by
                    ) VALUES (
                        :whId, :prodId, :lotId, 'ADJUST_IN', 1,
                        :qty, :cost, :lotAfter, :prodAfter,
                        'stock_adjustments', :adjId, :docNum, :userId
                    )
                    """)
                        .param("whId", req.warehouseId())
                        .param("prodId", item.productId())
                        .param("lotId", item.lotId())
                        .param("qty", diff)
                        .param("cost", avgCost)
                        .param("lotAfter", newLotStock)
                        .param("prodAfter", newProdStock)
                        .param("adjId", inAdjustmentId)
                        .param("docNum", inDocNum)
                        .param("userId", userId)
                        .update();

                summaryLines.add(lotCode + ": +" + diff);
            } else {
                shortageItems++;
                int absDiff = Math.abs(diff);
                String outDocNum = "INV-OUT-" + countId;
                if (outAdjustmentId == null) {
                    outAdjustmentId = jdbc.sql("""
                        INSERT INTO stock_adjustments (warehouse_id, adjustment_type, document_number, reason, created_by, approved_by)
                        VALUES (:whId, 'OUT_09', :docNum, :reason, :userId, :authBy)
                        RETURNING id
                        """)
                            .param("whId", req.warehouseId())
                            .param("docNum", outDocNum)
                            .param("reason", reason + " (Faltante Conteo #" + countId + ")")
                            .param("userId", userId)
                            .param("authBy", authorizedBy)
                            .query(Long.class)
                            .single();
                }

                int newLotStock = systemStock - absDiff;
                int newProdStock = curProdStock - absDiff;

                String nextOutStatus = newLotStock == 0
                        ? "EXHAUSTED"
                        : ("QUARANTINE".equals(lotStatus)
                                ? "QUARANTINE"
                                : (expDate.isBefore(LocalDate.now()) ? "EXPIRED" : "ACTIVE"));

                jdbc.sql("UPDATE lot_stock SET stock_base = :newStock, status = :st WHERE warehouse_id = :whId AND lot_id = :lotId")
                        .param("newStock", newLotStock)
                        .param("st", nextOutStatus)
                        .param("whId", req.warehouseId())
                        .param("lotId", item.lotId())
                        .update();

                jdbc.sql("UPDATE stock_balances SET stock_base = :newStock, updated_at = now() WHERE warehouse_id = :whId AND product_id = :prodId")
                        .param("newStock", newProdStock)
                        .param("whId", req.warehouseId())
                        .param("prodId", item.productId())
                        .update();

                jdbc.sql("""
                    INSERT INTO stock_adjustment_items (adjustment_id, product_id, lot_id, quantity_base, unit_cost)
                    VALUES (:adjId, :prodId, :lotId, :qty, :cost)
                    """)
                        .param("adjId", outAdjustmentId)
                        .param("prodId", item.productId())
                        .param("lotId", item.lotId())
                        .param("qty", absDiff)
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
                        .param("qty", absDiff)
                        .param("cost", avgCost)
                        .param("lotAfter", newLotStock)
                        .param("prodAfter", newProdStock)
                        .param("adjId", outAdjustmentId)
                        .param("docNum", outDocNum)
                        .param("userId", userId)
                        .update();

                summaryLines.add(lotCode + ": -" + absDiff);
            }
        }

        auditService.recordAudit(
                userId,
                authorizedBy,
                "INVENTORY_COUNT_APPLIED",
                "inventory_counts",
                countId,
                Map.of("warehouseId", req.warehouseId(), "itemsCounted", orderedItems.size()),
                Map.of(
                        "surplusItems", surplusItems,
                        "shortageItems", shortageItems,
                        "differences", String.join(", ", summaryLines)
                )
        );

        return Map.of(
                "countId", countId,
                "status", "APPLIED",
                "itemsCounted", orderedItems.size(),
                "surplusItems", surplusItems,
                "shortageItems", shortageItems,
                "inAdjustmentId", inAdjustmentId != null ? inAdjustmentId : 0,
                "outAdjustmentId", outAdjustmentId != null ? outAdjustmentId : 0
        );
    }
}
