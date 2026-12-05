package pe.farmacia.erp.modules.inventory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;
import pe.farmacia.erp.common.SupervisorAuditService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Gestiona transferencias entre almacenes conservando el mismo lot_id global.
 * Cumple inventory-fefo-concurrency: bloqueo deterministico y kardex append-only.
 */
@Service
public class WarehouseTransferService {

    private final JdbcClient jdbc;
    private final InventoryFefoService inventoryService;
    private final SupervisorAuditService auditService;

    public WarehouseTransferService(
            JdbcClient jdbc,
            InventoryFefoService inventoryService,
            SupervisorAuditService auditService
    ) {
        this.jdbc = jdbc;
        this.inventoryService = inventoryService;
        this.auditService = auditService;
    }

    public record TransferItemReq(
            Long productId,
            Long lotId,
            Integer quantityBase
    ) {}

    public record CreateTransferRequest(
            Long sourceWarehouseId,
            Long targetWarehouseId,
            String remissionGuideNumber,
            Boolean autoReceive,
            Long userId,
            List<TransferItemReq> items
    ) {}

    public List<Map<String, Object>> listTransfers() {
        return jdbc.sql("""
            SELECT wt.id, wt.source_warehouse_id, sw.code AS source_code, sw.name AS source_name,
                   wt.target_warehouse_id, tw.code AS target_code, tw.name AS target_name,
                   wt.requires_remission_guide, wt.remission_guide_number,
                   wt.status, wt.created_at, wt.received_at,
                   u.full_name AS created_by_name,
                   COALESCE((
                       SELECT STRING_AGG(p.sku || ' (' || l.lot_code || ': ' || wti.quantity_base || 'u)', ' | ')
                       FROM warehouse_transfer_items wti
                       JOIN products p ON p.id = wti.product_id
                       JOIN lots l ON l.id = wti.lot_id
                       WHERE wti.transfer_id = wt.id
                   ), '') AS items_summary
            FROM warehouse_transfers wt
            JOIN warehouses sw ON sw.id = wt.source_warehouse_id
            JOIN warehouses tw ON tw.id = wt.target_warehouse_id
            JOIN users u ON u.id = wt.created_by
            ORDER BY wt.id DESC
            LIMIT 50
            """).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> createTransfer(CreateTransferRequest req) {
        if (req.sourceWarehouseId() == null || req.targetWarehouseId() == null) {
            throw new BusinessException("Debe seleccionar almacén de origen y destino.");
        }
        if (Objects.equals(req.sourceWarehouseId(), req.targetWarehouseId())) {
            throw new BusinessException("El almacén de origen y destino deben ser distintos.");
        }
        if (req.items() == null || req.items().isEmpty()) {
            throw new BusinessException("La transferencia debe incluir al menos un lote.");
        }
        for (TransferItemReq item : req.items()) {
            if (item.productId() == null || item.lotId() == null || item.quantityBase() == null || item.quantityBase() <= 0) {
                throw new BusinessException("Cada ítem de transferencia debe tener producto, lote y cantidad mayor a 0.");
            }
        }

        Long userId = req.userId() != null ? req.userId() : 1L;
        Long srcBranch = jdbc.sql("SELECT branch_id FROM warehouses WHERE id = :id")
                .param("id", req.sourceWarehouseId()).query(Long.class).single();
        Long tgtBranch = jdbc.sql("SELECT branch_id FROM warehouses WHERE id = :id")
                .param("id", req.targetWarehouseId()).query(Long.class).single();
        boolean requiresGre = !Objects.equals(srcBranch, tgtBranch);

        String guideNum = (req.remissionGuideNumber() != null && !req.remissionGuideNumber().isBlank())
                ? req.remissionGuideNumber().trim().toUpperCase()
                : null;
        if (requiresGre && guideNum == null) {
            throw new BusinessException("Las transferencias entre distintas sedes requieren Número de Guía de Remisión (GRE).");
        }

        Long transferId = jdbc.sql("""
            INSERT INTO warehouse_transfers (
                source_warehouse_id, target_warehouse_id, requires_remission_guide,
                remission_guide_number, status, created_by
            ) VALUES (
                :src, :tgt, :reqGre, :gre, 'SENT', :userId
            ) RETURNING id
            """)
                .param("src", req.sourceWarehouseId())
                .param("tgt", req.targetWarehouseId())
                .param("reqGre", requiresGre)
                .param("gre", guideNum)
                .param("userId", userId)
                .query(Long.class)
                .single();

        String docNum = "TRF-" + String.format("%06d", transferId);

        // Orden deterministico anti-deadlock por (warehouseId, productId)
        List<Long> sortedProductIds = req.items().stream()
                .map(TransferItemReq::productId)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();

        boolean autoReceive = Boolean.TRUE.equals(req.autoReceive());
        if (autoReceive) {
            List<Long> warehousesOrdered = List.of(req.sourceWarehouseId(), req.targetWarehouseId())
                    .stream().sorted().toList();
            for (Long whId : warehousesOrdered) {
                for (Long pid : sortedProductIds) {
                    inventoryService.lockOrCreateStockBalance(whId, pid);
                }
            }
        } else {
            for (Long pid : sortedProductIds) {
                inventoryService.lockOrCreateStockBalance(req.sourceWarehouseId(), pid);
            }
        }

        List<TransferItemReq> orderedItems = req.items().stream()
                .sorted(Comparator.comparing(TransferItemReq::productId).thenComparing(TransferItemReq::lotId))
                .toList();

        for (TransferItemReq item : orderedItems) {
            Map<String, Object> lotRow = jdbc.sql("""
                SELECT ls.stock_base, ls.status, l.lot_code, l.product_id, l.expiration_date
                FROM lot_stock ls
                JOIN lots l ON l.id = ls.lot_id
                WHERE ls.warehouse_id = :whId AND ls.lot_id = :lotId
                FOR UPDATE OF ls
                """)
                    .param("whId", req.sourceWarehouseId())
                    .param("lotId", item.lotId())
                    .query()
                    .listOfRows()
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new BusinessException("El lote seleccionado no existe en el almacén origen."));

            if (((Number) lotRow.get("product_id")).longValue() != item.productId()) {
                throw new BusinessException("El lote #" + item.lotId() + " no pertenece al producto seleccionado.");
            }

            String lotStatus = String.valueOf(lotRow.get("status"));
            LocalDate expDate = ((java.sql.Date) lotRow.get("expiration_date")).toLocalDate();
            if ("QUARANTINE".equals(lotStatus) || "EXPIRED".equals(lotStatus) || expDate.isBefore(LocalDate.now())) {
                throw new BusinessException("No se puede transferir el lote " + lotRow.get("lot_code") + " porque está vencido o en cuarentena.");
            }

            int srcLotStock = ((Number) lotRow.get("stock_base")).intValue();
            String lotCode = (String) lotRow.get("lot_code");
            if (srcLotStock < item.quantityBase()) {
                throw new BusinessException("Stock insuficiente en lote " + lotCode + " del almacén origen: quedan " + srcLotStock + " unidades.");
            }

            Map<String, Object> srcBal = inventoryService.lockOrCreateStockBalance(req.sourceWarehouseId(), item.productId());
            int srcProdStock = ((Number) srcBal.get("stock_base")).intValue();
            BigDecimal srcAvgCost = (BigDecimal) srcBal.get("avg_cost");

            int newSrcLotStock = srcLotStock - item.quantityBase();
            int newSrcProdStock = srcProdStock - item.quantityBase();

            jdbc.sql("UPDATE lot_stock SET stock_base = :s, status = :st WHERE warehouse_id = :wh AND lot_id = :l")
                    .param("s", newSrcLotStock)
                    .param("st", newSrcLotStock == 0 ? "EXHAUSTED" : "ACTIVE")
                    .param("wh", req.sourceWarehouseId())
                    .param("l", item.lotId())
                    .update();

            jdbc.sql("UPDATE stock_balances SET stock_base = :s, updated_at = now() WHERE warehouse_id = :wh AND product_id = :p")
                    .param("s", newSrcProdStock)
                    .param("wh", req.sourceWarehouseId())
                    .param("p", item.productId())
                    .update();

            jdbc.sql("""
                INSERT INTO warehouse_transfer_items (transfer_id, product_id, lot_id, quantity_base)
                VALUES (:tId, :pId, :lId, :qty)
                """)
                    .param("tId", transferId)
                    .param("pId", item.productId())
                    .param("lId", item.lotId())
                    .param("qty", item.quantityBase())
                    .update();

            jdbc.sql("""
                INSERT INTO inventory_movements (
                    warehouse_id, product_id, lot_id, movement_type, direction,
                    quantity_base, unit_cost, lot_balance_after, product_balance_after,
                    reference_table, reference_id, document_number, created_by
                ) VALUES (
                    :whId, :prodId, :lotId, 'TRANSFER_OUT', -1,
                    :qty, :cost, :lotAfter, :prodAfter,
                    'warehouse_transfers', :refId, :docNum, :userId
                )
                """)
                    .param("whId", req.sourceWarehouseId())
                    .param("prodId", item.productId())
                    .param("lotId", item.lotId())
                    .param("qty", item.quantityBase())
                    .param("cost", srcAvgCost)
                    .param("lotAfter", newSrcLotStock)
                    .param("prodAfter", newSrcProdStock)
                    .param("refId", transferId)
                    .param("docNum", docNum)
                    .param("userId", userId)
                    .update();
        }

        auditService.recordAudit(
                userId,
                userId,
                "WAREHOUSE_TRANSFER_CREATED",
                "warehouse_transfers",
                transferId,
                Map.of("sourceWarehouseId", req.sourceWarehouseId(), "targetWarehouseId", req.targetWarehouseId()),
                Map.of("documentNumber", docNum, "status", "SENT", "itemCount", orderedItems.size(), "autoReceive", autoReceive)
        );

        if (autoReceive) {
            return receiveTransferInternal(transferId, userId);
        }

        return Map.of(
                "id", transferId,
                "documentNumber", docNum,
                "status", "SENT",
                "requiresRemissionGuide", requiresGre
        );
    }

    @Transactional
    public Map<String, Object> receiveTransfer(Long transferId, Long userId) {
        return receiveTransferInternal(transferId, userId != null ? userId : 1L);
    }

    private Map<String, Object> receiveTransferInternal(Long transferId, Long userId) {
        Map<String, Object> header = jdbc.sql("SELECT * FROM warehouse_transfers WHERE id = :id FOR UPDATE")
                .param("id", transferId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Transferencia no encontrada: " + transferId));

        String status = (String) header.get("status");
        if (!"SENT".equals(status)) {
            throw new BusinessException("La transferencia #" + transferId + " no puede recibirse porque su estado actual es " + status + ".");
        }

        Long targetWhId = ((Number) header.get("target_warehouse_id")).longValue();
        String docNum = "TRF-" + String.format("%06d", transferId);

        List<Map<String, Object>> items = jdbc.sql("""
            SELECT wti.product_id, wti.lot_id, wti.quantity_base, l.expiration_date,
                   COALESCE((
                       SELECT im.unit_cost FROM inventory_movements im
                       WHERE im.reference_table = 'warehouse_transfers'
                         AND im.reference_id = wti.transfer_id
                         AND im.product_id = wti.product_id
                         AND im.lot_id = wti.lot_id
                         AND im.movement_type = 'TRANSFER_OUT'
                       LIMIT 1
                   ), 0.0000) AS unit_cost
            FROM warehouse_transfer_items wti
            JOIN lots l ON l.id = wti.lot_id
            WHERE wti.transfer_id = :tId
            ORDER BY wti.product_id ASC, wti.lot_id ASC
            """)
                .param("tId", transferId)
                .query()
                .listOfRows();

        for (Map<String, Object> it : items) {
            Long prodId = ((Number) it.get("product_id")).longValue();
            Long lotId = ((Number) it.get("lot_id")).longValue();
            int qtyBase = ((Number) it.get("quantity_base")).intValue();
            BigDecimal unitCost = (BigDecimal) it.get("unit_cost");
            LocalDate expDate = ((java.sql.Date) it.get("expiration_date")).toLocalDate();

            Map<String, Object> tgtBal = inventoryService.lockOrCreateStockBalance(targetWhId, prodId);
            int tgtPrevStock = ((Number) tgtBal.get("stock_base")).intValue();
            BigDecimal tgtPrevAvg = (BigDecimal) tgtBal.get("avg_cost");

            BigDecimal transferTotalCost = unitCost.multiply(BigDecimal.valueOf(qtyBase));
            BigDecimal newTgtAvgCost = MoneyAndTaxCalculator.calculateWeightedAverageCost(
                    tgtPrevStock, tgtPrevAvg, qtyBase, transferTotalCost
            );

            // Asegurar fila en lot_stock en destino ANTES de insertar en inventory_movements (FK compuesta)
            jdbc.sql("""
                INSERT INTO lot_stock (warehouse_id, lot_id, stock_initial, stock_base, entry_date, unit_cost_entry, status)
                VALUES (:whId, :lotId, :qty, 0, CURRENT_DATE, :cost, CASE WHEN :expDate < CURRENT_DATE THEN 'EXPIRED' ELSE 'ACTIVE' END)
                ON CONFLICT (warehouse_id, lot_id) DO NOTHING
                """)
                    .param("whId", targetWhId)
                    .param("lotId", lotId)
                    .param("qty", qtyBase)
                    .param("cost", unitCost)
                    .param("expDate", expDate)
                    .update();

            int curTgtLotStock = jdbc.sql("""
                SELECT stock_base FROM lot_stock WHERE warehouse_id = :whId AND lot_id = :lotId FOR UPDATE
                """)
                    .param("whId", targetWhId)
                    .param("lotId", lotId)
                    .query(Integer.class)
                    .single();

            int newTgtLotStock = curTgtLotStock + qtyBase;
            int newTgtProdStock = tgtPrevStock + qtyBase;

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
                    .param("newStock", newTgtLotStock)
                    .param("expDate", expDate)
                    .param("whId", targetWhId)
                    .param("lotId", lotId)
                    .update();

            jdbc.sql("""
                UPDATE stock_balances
                SET stock_base = :newStock, avg_cost = :avgCost, updated_at = now()
                WHERE warehouse_id = :whId AND product_id = :prodId
                """)
                    .param("newStock", newTgtProdStock)
                    .param("avgCost", newTgtAvgCost)
                    .param("whId", targetWhId)
                    .param("prodId", prodId)
                    .update();

            jdbc.sql("""
                INSERT INTO inventory_movements (
                    warehouse_id, product_id, lot_id, movement_type, direction,
                    quantity_base, unit_cost, lot_balance_after, product_balance_after,
                    reference_table, reference_id, document_number, created_by
                ) VALUES (
                    :whId, :prodId, :lotId, 'TRANSFER_IN', 1,
                    :qty, :cost, :lotAfter, :prodAfter,
                    'warehouse_transfers', :refId, :docNum, :userId
                )
                """)
                    .param("whId", targetWhId)
                    .param("prodId", prodId)
                    .param("lotId", lotId)
                    .param("qty", qtyBase)
                    .param("cost", unitCost)
                    .param("lotAfter", newTgtLotStock)
                    .param("prodAfter", newTgtProdStock)
                    .param("refId", transferId)
                    .param("docNum", docNum)
                    .param("userId", userId)
                    .update();
        }

        jdbc.sql("UPDATE warehouse_transfers SET status = 'RECEIVED', received_at = now() WHERE id = :id")
                .param("id", transferId)
                .update();

        auditService.recordAudit(
                userId,
                userId,
                "WAREHOUSE_TRANSFER_RECEIVED",
                "warehouse_transfers",
                transferId,
                Map.of("status", "SENT"),
                Map.of("status", "RECEIVED", "targetWarehouseId", targetWhId, "itemsCount", items.size())
        );

        return Map.of(
                "id", transferId,
                "documentNumber", docNum,
                "status", "RECEIVED",
                "itemsReceived", items.size()
        );
    }

    @Transactional
    public Map<String, Object> cancelTransfer(Long transferId, Long userId, String supervisorPin) {
        Long authorizedBy = auditService.verifySupervisorPin(supervisorPin);
        Long actorId = userId != null ? userId : authorizedBy;

        Map<String, Object> header = jdbc.sql("SELECT * FROM warehouse_transfers WHERE id = :id FOR UPDATE")
                .param("id", transferId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Transferencia no encontrada: " + transferId));

        String status = (String) header.get("status");
        if (!"SENT".equals(status)) {
            throw new BusinessException("Solo se pueden cancelar transferencias en estado SENT (actual: " + status + ").");
        }

        Long srcWhId = ((Number) header.get("source_warehouse_id")).longValue();
        String docNum = "TRF-REV-" + String.format("%06d", transferId);

        List<Map<String, Object>> items = jdbc.sql("""
            SELECT wti.product_id, wti.lot_id, wti.quantity_base, l.expiration_date,
                   (
                       SELECT im.id FROM inventory_movements im
                       WHERE im.reference_table = 'warehouse_transfers'
                         AND im.reference_id = wti.transfer_id
                         AND im.product_id = wti.product_id
                         AND im.lot_id = wti.lot_id
                         AND im.movement_type = 'TRANSFER_OUT'
                       LIMIT 1
                   ) AS orig_mov_id,
                   COALESCE((
                       SELECT im.unit_cost FROM inventory_movements im
                       WHERE im.reference_table = 'warehouse_transfers'
                         AND im.reference_id = wti.transfer_id
                         AND im.product_id = wti.product_id
                         AND im.lot_id = wti.lot_id
                         AND im.movement_type = 'TRANSFER_OUT'
                       LIMIT 1
                   ), 0.0000) AS unit_cost
            FROM warehouse_transfer_items wti
            JOIN lots l ON l.id = wti.lot_id
            WHERE wti.transfer_id = :tId
            ORDER BY wti.product_id ASC, wti.lot_id ASC
            """)
                .param("tId", transferId)
                .query()
                .listOfRows();

        for (Map<String, Object> it : items) {
            Long prodId = ((Number) it.get("product_id")).longValue();
            Long lotId = ((Number) it.get("lot_id")).longValue();
            int qtyBase = ((Number) it.get("quantity_base")).intValue();
            Long origMovId = it.get("orig_mov_id") != null ? ((Number) it.get("orig_mov_id")).longValue() : null;
            BigDecimal unitCost = (BigDecimal) it.get("unit_cost");
            LocalDate expDate = ((java.sql.Date) it.get("expiration_date")).toLocalDate();

            Map<String, Object> srcBal = inventoryService.lockOrCreateStockBalance(srcWhId, prodId);
            int curProdStock = ((Number) srcBal.get("stock_base")).intValue();

            int curLotStock = jdbc.sql("""
                SELECT stock_base FROM lot_stock WHERE warehouse_id = :whId AND lot_id = :lotId FOR UPDATE
                """)
                    .param("whId", srcWhId)
                    .param("lotId", lotId)
                    .query(Integer.class)
                    .single();

            int newLotStock = curLotStock + qtyBase;
            int newProdStock = curProdStock + qtyBase;

            jdbc.sql("""
                UPDATE lot_stock
                SET stock_base = :s,
                    status = CASE
                        WHEN status = 'QUARANTINE' THEN 'QUARANTINE'
                        WHEN :expDate < CURRENT_DATE THEN 'EXPIRED'
                        ELSE 'ACTIVE'
                    END
                WHERE warehouse_id = :wh AND lot_id = :l
                """)
                    .param("s", newLotStock)
                    .param("expDate", expDate)
                    .param("wh", srcWhId)
                    .param("l", lotId)
                    .update();

            jdbc.sql("UPDATE stock_balances SET stock_base = :s, updated_at = now() WHERE warehouse_id = :wh AND product_id = :p")
                    .param("s", newProdStock)
                    .param("wh", srcWhId)
                    .param("p", prodId)
                    .update();

            jdbc.sql("""
                INSERT INTO inventory_movements (
                    warehouse_id, product_id, lot_id, movement_type, direction,
                    quantity_base, unit_cost, lot_balance_after, product_balance_after,
                    reference_table, reference_id, document_number, reverses_movement_id, created_by
                ) VALUES (
                    :whId, :prodId, :lotId, 'VOID_REVERSAL', 1,
                    :qty, :cost, :lotAfter, :prodAfter,
                    'warehouse_transfers', :refId, :docNum, :revId, :userId
                )
                """)
                    .param("whId", srcWhId)
                    .param("prodId", prodId)
                    .param("lotId", lotId)
                    .param("qty", qtyBase)
                    .param("cost", unitCost)
                    .param("lotAfter", newLotStock)
                    .param("prodAfter", newProdStock)
                    .param("refId", transferId)
                    .param("docNum", docNum)
                    .param("revId", origMovId)
                    .param("userId", actorId)
                    .update();
        }

        jdbc.sql("UPDATE warehouse_transfers SET status = 'CANCELLED' WHERE id = :id")
                .param("id", transferId)
                .update();

        auditService.recordAudit(
                actorId,
                authorizedBy,
                "WAREHOUSE_TRANSFER_CANCELLED",
                "warehouse_transfers",
                transferId,
                Map.of("status", "SENT"),
                Map.of("status", "CANCELLED", "itemsReverted", items.size())
        );

        return Map.of("id", transferId, "status", "CANCELLED");
    }
}
