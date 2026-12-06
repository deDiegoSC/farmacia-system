package pe.farmacia.erp.modules.sales;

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
@RequestMapping({"/api/sales", "/api/v1/sales"})
public class SaleController {

    private final SaleService saleService;

    public SaleController(SaleService saleService) {
        this.saleService = saleService;
    }

    public record SaleItemReq(
            @NotNull(message = "El producto es obligatorio.") Long productId,
            @NotNull(message = "La presentación es obligatoria.") Long presentationId,
            @NotNull(message = "La cantidad es obligatoria.") @Positive(message = "La cantidad vendida debe ser mayor a 0.") Integer quantityDisplay,
            @PositiveOrZero(message = "El descuento no puede ser negativo.") BigDecimal discountAmount,
            Long doctorId,
            String prescriptionCode,
            String patientName,
            String patientDocNumber
    ) {}

    public record PaymentReq(
            String paymentMethod, // CASH, YAPE, PLIN, CARD_POS, TRANSFER, CREDIT
            @NotNull(message = "El monto del pago es obligatorio.") @Positive(message = "El monto del pago debe ser mayor a 0.") BigDecimal amount,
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
            @NotEmpty(message = "La venta debe contener al menos un producto.") @Valid List<SaleItemReq> items,
            @Valid List<PaymentReq> payments,
            String supervisorPin,
            String supervisorUsername
    ) {
        public CreateSaleReq(
                Long branchId,
                Long warehouseId,
                Long cashSessionId,
                Long orderId,
                String docType,
                Long customerId,
                Long sellerId,
                Long cashierId,
                String idempotencyKey,
                List<SaleItemReq> items,
                List<PaymentReq> payments
        ) {
            this(branchId, warehouseId, cashSessionId, orderId, docType, customerId, sellerId, cashierId, idempotencyKey, items, payments, null, null);
        }

        public CreateSaleReq(
                Long branchId,
                Long warehouseId,
                Long cashSessionId,
                Long orderId,
                String docType,
                Long customerId,
                Long sellerId,
                Long cashierId,
                String idempotencyKey,
                List<SaleItemReq> items,
                List<PaymentReq> payments,
                String supervisorPin
        ) {
            this(branchId, warehouseId, cashSessionId, orderId, docType, customerId, sellerId, cashierId, idempotencyKey, items, payments, supervisorPin, null);
        }
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('POS_SELL','POS_ORDER','REPORTS_VIEW','SUNAT_MANAGE')")
    public List<Map<String, Object>> listRecentSales(@AuthenticationPrincipal AuthenticatedUser authUser) {
        return saleService.listRecentSales(authUser);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POS_SELL')")
    public Map<String, Object> processSale(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyHeader,
            @Valid @RequestBody CreateSaleReq req
    ) {
        return saleService.processSale(authUser, idempotencyHeader, req);
    }

    /**
     * Emite Nota de Credito / Anulacion devolviendo cada lote exacto desde sale_item_lots.
     * Exige PIN de supervisor y registra en audit_log (Regla #7 sales-transaction-flow).
     */
    @PostMapping("/{saleId}/credit-note")
    @PreAuthorize("hasAuthority('POS_VOID_SALE')")
    public Map<String, Object> issueCreditNote(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long saleId,
            @RequestBody(required = false) Map<String, Object> body
    ) {
        return saleService.issueCreditNote(authUser, saleId, body);
    }

    /**
     * Payload completo para impresión de Ticket Térmico 80 mm (incluye lotes FEFO, pagos y QR SUNAT).
     */
    @GetMapping("/{saleId}/ticket")
    @PreAuthorize("hasAnyAuthority('POS_SELL','POS_ORDER','REPORTS_VIEW','SUNAT_MANAGE')")
    public Map<String, Object> getThermalTicket(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long saleId
    ) {
        return saleService.getThermalTicket(authUser, saleId);
    }
}
