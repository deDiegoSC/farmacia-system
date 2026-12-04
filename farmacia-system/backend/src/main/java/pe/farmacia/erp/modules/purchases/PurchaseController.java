package pe.farmacia.erp.modules.purchases;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.inventory.InventoryFefoService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/purchases")
@PreAuthorize("hasAuthority('PURCHASES_MANAGE')")
public class PurchaseController {

    private final JdbcClient jdbc;
    private final InventoryFefoService inventoryService;

    public PurchaseController(JdbcClient jdbc, InventoryFefoService inventoryService) {
        this.jdbc = jdbc;
        this.inventoryService = inventoryService;
    }

    public record PurchaseItemReq(
            Long productId,
            Long presentationId,
            String lotCode,
            LocalDate expirationDate,
            Integer quantityPurchased,
            Integer quantityBonus,
            BigDecimal unitPrice,
            BigDecimal discount1Pct,
            BigDecimal discount2Pct
    ) {}

    public record CreatePurchaseReq(
            Long warehouseId,
            Long supplierId,
            String docType, // FACTURA, BOLETA, GUIA
            String series,
            String number,
            LocalDate issueDate,
            String currency,
            BigDecimal exchangeRate,
            Long userId,
            List<PurchaseItemReq> items
    ) {}

    @GetMapping
    public List<Map<String, Object>> listPurchases() {
        return jdbc.sql("""
            SELECT p.id, p.doc_type, p.series, p.number, p.issue_date, p.currency,
                   p.subtotal, p.discount_total, p.igv_total, p.total, p.status, p.created_at,
                   s.business_name AS supplier_name, s.ruc AS supplier_ruc,
                   w.name AS warehouse_name
            FROM purchases p
            JOIN suppliers s ON s.id = p.supplier_id
            JOIN warehouses w ON w.id = p.warehouse_id
            ORDER BY p.id DESC
            LIMIT 50
            """).query().listOfRows();
    }

    @PostMapping
    @Transactional
    public Map<String, Object> registerPurchase(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestBody CreatePurchaseReq req
    ) {
        if (req.items() == null || req.items().isEmpty()) {
            throw new BusinessException("La compra debe incluir al menos un producto.");
        }
        Long whId = req.warehouseId() != null ? req.warehouseId() : 1L;
        Long userId = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;

        BigDecimal totalGross = BigDecimal.ZERO;
        BigDecimal totalDiscount = BigDecimal.ZERO;
        BigDecimal totalNet = BigDecimal.ZERO;

        for (PurchaseItemReq item : req.items()) {
            BigDecimal gross = item.unitPrice().multiply(BigDecimal.valueOf(item.quantityPurchased()))
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal net = MoneyAndTaxCalculator.calculatePurchaseNetLine(
                    item.unitPrice(), item.quantityPurchased(), item.discount1Pct(), item.discount2Pct()
            );
            totalGross = totalGross.add(gross);
            totalNet = totalNet.add(net);
            totalDiscount = totalDiscount.add(gross.subtract(net));
        }

        BigDecimal subtotal = totalNet.divide(new BigDecimal("1.18"), 2, RoundingMode.HALF_UP);
        BigDecimal igv = totalNet.subtract(subtotal);
        String docNum = req.series().trim().toUpperCase() + "-" + req.number().trim();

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
                .param("docType", req.docType())
                .param("series", req.series().trim().toUpperCase())
                .param("num", req.number().trim())
                .param("issueDate", req.issueDate() != null ? req.issueDate() : LocalDate.now())
                .param("curr", req.currency() != null ? req.currency() : "PEN")
                .param("exRate", req.exchangeRate() != null ? req.exchangeRate() : BigDecimal.ONE)
                .param("sub", subtotal)
                .param("disc", totalDiscount)
                .param("igv", igv)
                .param("tot", totalNet)
                .param("userId", userId)
                .query(Long.class)
                .single();

        for (PurchaseItemReq item : req.items()) {
            Integer factorBase = jdbc.sql("SELECT factor_base FROM product_presentations WHERE id = :id")
                    .param("id", item.presentationId())
                    .query(Integer.class)
                    .single();

            int bonus = item.quantityBonus() != null ? item.quantityBonus() : 0;
            int totalQtyBase = (item.quantityPurchased() + bonus) * factorBase;
            if (totalQtyBase <= 0) {
                throw new BusinessException("La cantidad total ingresada (compra + bonificacion) debe ser mayor a 0.");
            }

            BigDecimal d1 = item.discount1Pct() != null ? item.discount1Pct() : BigDecimal.ZERO;
            BigDecimal d2 = item.discount2Pct() != null ? item.discount2Pct() : BigDecimal.ZERO;
            BigDecimal netLine = MoneyAndTaxCalculator.calculatePurchaseNetLine(
                    item.unitPrice(), item.quantityPurchased(), d1, d2
            );

            Map<String, Object> bal = inventoryService.lockOrCreateStockBalance(whId, item.productId());
            int prevStock = ((Number) bal.get("stock_base")).intValue();
            BigDecimal prevAvgCost = (BigDecimal) bal.get("avg_cost");

            // Motor centralizado de COSP (BigDecimal 4 decimales)
            BigDecimal newAvgCost = MoneyAndTaxCalculator.calculateWeightedAverageCost(
                    prevStock, prevAvgCost, totalQtyBase, netLine
            );
            BigDecimal unitCostBase = netLine.divide(BigDecimal.valueOf(totalQtyBase), 4, RoundingMode.HALF_UP);

            Long lotId = inventoryService.addStockToLot(
                    whId,
                    item.productId(),
                    item.lotCode(),
                    item.expirationDate(),
                    totalQtyBase,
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
                    .param("qBon", bonus)
                    .param("totBase", totalQtyBase)
                    .param("uPrice", item.unitPrice())
                    .param("d1", d1)
                    .param("d2", d2)
                    .param("netLine", netLine)
                    .param("prevCost", prevAvgCost)
                    .param("newCost", newAvgCost)
                    .update();
        }

        return Map.of("id", purchaseId, "documentNumber", docNum, "total", totalNet, "status", "CONFIRMED");
    }
}
