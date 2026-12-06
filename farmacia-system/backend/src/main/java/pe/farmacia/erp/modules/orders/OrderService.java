package pe.farmacia.erp.modules.orders;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.inventory.InventoryFefoService;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Service
public class OrderService {

    private final JdbcClient jdbc;
    private final InventoryFefoService inventoryService;

    public OrderService(JdbcClient jdbc, InventoryFefoService inventoryService) {
        this.jdbc = jdbc;
        this.inventoryService = inventoryService;
    }

    public List<Map<String, Object>> listPendingOrders(Long branchId) {
        return jdbc.sql("""
            SELECT o.id, o.ticket_number, o.order_date, o.total, o.status, o.created_at,
                   COALESCE(c.full_name, 'CLIENTE VARIOS') AS customer_name,
                   COALESCE(c.doc_number, '00000000') AS customer_doc,
                   u.full_name AS seller_name,
                   (SELECT COUNT(*) FROM order_items oi WHERE oi.order_id = o.id) AS item_count
            FROM orders o
            LEFT JOIN customers c ON c.id = o.customer_id
            JOIN users u ON u.id = o.seller_id
            WHERE o.branch_id = :branchId AND o.status = 'PENDING'
            ORDER BY o.id DESC
            """)
                .param("branchId", branchId)
                .query()
                .listOfRows();
    }

    public Map<String, Object> getOrderDetail(Long orderId) {
        return getOrderDetail(orderId, null);
    }

    public Map<String, Object> getOrderDetail(Long orderId, Long actorBranchId) {
        Map<String, Object> header = jdbc.sql("""
            SELECT o.id, o.branch_id, o.warehouse_id, o.ticket_number, o.order_date, o.customer_id,
                   COALESCE(c.full_name, 'CLIENTE VARIOS') AS customer_name,
                   COALESCE(c.doc_type, '0') AS customer_doc_type,
                   COALESCE(c.doc_number, '00000000') AS customer_doc_number,
                   o.seller_id, u.full_name AS seller_name, o.total, o.status
            FROM orders o
            LEFT JOIN customers c ON c.id = o.customer_id
            JOIN users u ON u.id = o.seller_id
            WHERE o.id = :id
            """)
                .param("id", orderId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Pedido no encontrado: " + orderId));
        if (actorBranchId != null && !actorBranchId.equals(((Number) header.get("branch_id")).longValue())) {
            throw new BusinessException("El pedido #" + orderId + " pertenece a otra sucursal.");
        }

        Long whId = ((Number) header.get("warehouse_id")).longValue();
        List<Map<String, Object>> items = jdbc.sql("""
            SELECT oi.id, oi.product_id, p.sku, p.name AS product_name, p.is_psychotropic,
                   oi.presentation_id, u.code AS unit_code,
                   oi.quantity_display, oi.conversion_factor, oi.quantity_base,
                   oi.unit_price_incl_igv, oi.discount_amount, oi.line_total
            FROM order_items oi
            JOIN products p ON p.id = oi.product_id
            JOIN product_presentations pp ON pp.id = oi.presentation_id
            JOIN units_of_measure u ON u.id = pp.unit_id
            WHERE oi.order_id = :orderId
            ORDER BY oi.id
            """)
                .param("orderId", orderId)
                .query()
                .listOfRows();

        List<Map<String, Object>> enrichedItems = items.stream().map(it -> {
            Long prodId = ((Number) it.get("product_id")).longValue();
            int qtyBase = ((Number) it.get("quantity_base")).intValue();
            InventoryFefoService.FefoPreviewResponse fefo = inventoryService.previewFefoAllocation(whId, prodId, qtyBase);
            return Map.<String, Object>of(
                    "item", it,
                    "fefoPreview", fefo
            );
        }).toList();

        return Map.of("order", header, "items", enrichedItems);
    }

    @Transactional
    public Map<String, Object> createOrder(
            AuthenticatedUser authUser,
            OrderController.CreateOrderReq req
    ) {
        if (req.items() == null || req.items().isEmpty()) {
            throw new BusinessException("El pedido debe tener al menos un producto.");
        }
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        Long whId = req.warehouseId() != null ? req.warehouseId() : 1L;
        inventoryService.validateWarehouseInBranch(whId, branchId);
        Long sellerId = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        Long customerId = req.customerId() != null ? req.customerId() : 1L;

        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('order_ticket_' || :bId || '_' || CURRENT_DATE::text))")
                .param("bId", branchId)
                .query(Object.class)
                .single();

        Integer nextNum = jdbc.sql("""
            SELECT COALESCE(MAX(CAST(SUBSTRING(ticket_number FROM '[0-9]+') AS INTEGER)), 0) + 1
            FROM orders
            WHERE branch_id = :branchId AND order_date = CURRENT_DATE
            """)
                .param("branchId", branchId)
                .query(Integer.class)
                .single();

        String ticketNumber = String.format("%04d", nextNum);

        Long orderId = jdbc.sql("""
            INSERT INTO orders (branch_id, warehouse_id, ticket_number, order_date, customer_id, seller_id, total, status)
            VALUES (:bId, :wId, :ticket, CURRENT_DATE, :cId, :sId, 0, 'PENDING')
            RETURNING id
            """)
                .param("bId", branchId)
                .param("wId", whId)
                .param("ticket", ticketNumber)
                .param("cId", customerId)
                .param("sId", sellerId)
                .query(Long.class)
                .single();

        BigDecimal totalOrder = BigDecimal.ZERO;

        for (OrderController.OrderItemReq item : req.items()) {
            if (item.productId() == null || item.presentationId() == null || item.quantityDisplay() == null || item.quantityDisplay() <= 0) {
                throw new BusinessException("Cada ítem del pedido debe tener producto, presentación y cantidad mayor a 0.");
            }
            Map<String, Object> pres = jdbc.sql("""
                SELECT pp.factor_base, pp.price_incl_igv, p.tax_type_code, tt.rate AS tax_rate
                FROM product_presentations pp
                JOIN products p ON p.id = pp.product_id
                JOIN tax_types tt ON tt.code = p.tax_type_code
                WHERE pp.id = :id AND pp.product_id = :prodId AND pp.is_active = TRUE AND p.is_active = TRUE
                """)
                    .param("id", item.presentationId())
                    .param("prodId", item.productId())
                    .query()
                    .listOfRows()
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new BusinessException("Producto o presentación inválida o inactiva."));

            int factor = ((Number) pres.get("factor_base")).intValue();
            BigDecimal price = (BigDecimal) pres.get("price_incl_igv");
            int qtyBase = item.quantityDisplay() * factor;
            MoneyAndTaxCalculator.LineTaxBreakdown lineCalc = MoneyAndTaxCalculator.calculateSaleLine(
                    price,
                    item.quantityDisplay(),
                    item.discountAmount(),
                    String.valueOf(pres.get("tax_type_code")),
                    (BigDecimal) pres.get("tax_rate")
            );
            BigDecimal disc = lineCalc.discountAmount();
            BigDecimal lineTotal = lineCalc.lineTotal();

            totalOrder = totalOrder.add(lineTotal);

            jdbc.sql("""
                INSERT INTO order_items (
                    order_id, product_id, presentation_id,
                    quantity_display, conversion_factor, quantity_base,
                    unit_price_incl_igv, discount_amount, line_total
                ) VALUES (
                    :oId, :pId, :presId,
                    :qDisp, :factor, :qBase,
                    :price, :disc, :lineTot
                )
                """)
                    .param("oId", orderId)
                    .param("pId", item.productId())
                    .param("presId", item.presentationId())
                    .param("qDisp", item.quantityDisplay())
                    .param("factor", factor)
                    .param("qBase", qtyBase)
                    .param("price", price)
                    .param("disc", disc)
                    .param("lineTot", lineTotal)
                    .update();
        }

        jdbc.sql("UPDATE orders SET total = :tot WHERE id = :id")
                .param("tot", totalOrder)
                .param("id", orderId)
                .update();

        return Map.of(
                "id", orderId,
                "ticketNumber", ticketNumber,
                "total", totalOrder,
                "status", "PENDING"
        );
    }
}
