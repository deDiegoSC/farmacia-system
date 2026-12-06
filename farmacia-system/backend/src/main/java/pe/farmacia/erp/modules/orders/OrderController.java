package pe.farmacia.erp.modules.orders;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/orders", "/api/v1/orders"})
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    public record OrderItemReq(
            @NotNull(message = "El producto es obligatorio.") Long productId,
            @NotNull(message = "La presentación es obligatoria.") Long presentationId,
            @NotNull(message = "La cantidad es obligatoria.") @Positive(message = "La cantidad debe ser mayor a 0.") Integer quantityDisplay,
            @PositiveOrZero(message = "El descuento no puede ser negativo.") BigDecimal discountAmount
    ) {}

    public record CreateOrderReq(
            Long branchId,
            Long warehouseId,
            Long customerId,
            Long sellerId,
            @NotEmpty(message = "El pedido debe tener al menos un producto.") @Valid List<OrderItemReq> items
    ) {}

    @GetMapping("/pending")
    @PreAuthorize("hasAnyAuthority('POS_ORDER','POS_SELL')")
    public List<Map<String, Object>> listPendingOrders(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestParam(required = false) Long branchId
    ) {
        Long effectiveBranchId = (authUser != null && authUser.branchId() != null)
                ? authUser.branchId()
                : (branchId != null ? branchId : 1L);
        return orderService.listPendingOrders(effectiveBranchId);
    }

    @GetMapping("/{orderId}")
    @PreAuthorize("hasAnyAuthority('POS_ORDER','POS_SELL')")
    public Map<String, Object> getOrderDetail(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long orderId
    ) {
        Long effectiveBranchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : null;
        return orderService.getOrderDetail(orderId, effectiveBranchId);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POS_ORDER')")
    public Map<String, Object> createOrder(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @Valid @RequestBody CreateOrderReq req
    ) {
        return orderService.createOrder(authUser, req);
    }
}
