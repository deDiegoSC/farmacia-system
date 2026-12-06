package pe.farmacia.erp.modules.purchases;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/purchases", "/api/v1/purchases"})
@PreAuthorize("hasAuthority('PURCHASES_MANAGE')")
public class PurchaseController {

    private final PurchaseService purchaseService;

    public PurchaseController(PurchaseService purchaseService) {
        this.purchaseService = purchaseService;
    }

    public record PurchaseItemReq(
            @NotNull(message = "El producto es obligatorio.") Long productId,
            @NotNull(message = "La presentación es obligatoria.") Long presentationId,
            String lotCode,
            LocalDate expirationDate,
            @NotNull(message = "La cantidad comprada es obligatoria.") @PositiveOrZero(message = "La cantidad comprada no puede ser negativa.") Integer quantityPurchased,
            @PositiveOrZero(message = "La bonificación no puede ser negativa.") Integer quantityBonus,
            @NotNull(message = "El precio unitario es obligatorio.") @PositiveOrZero(message = "El precio unitario no puede ser negativo.") BigDecimal unitPrice,
            @PositiveOrZero(message = "El descuento 1 no puede ser negativo.") BigDecimal discount1Pct,
            @PositiveOrZero(message = "El descuento 2 no puede ser negativo.") BigDecimal discount2Pct
    ) {}

    public record CreatePurchaseReq(
            Long warehouseId,
            @NotNull(message = "El proveedor es obligatorio.") Long supplierId,
            String docType, // FACTURA, BOLETA, GUIA
            @NotBlank(message = "La serie es obligatoria.") String series,
            @NotBlank(message = "El número es obligatorio.") String number,
            LocalDate issueDate,
            String currency,
            BigDecimal exchangeRate,
            Long userId,
            @NotEmpty(message = "La compra debe incluir al menos un producto.") @Valid List<PurchaseItemReq> items,
            Boolean isCredit
    ) {
        public CreatePurchaseReq(
                Long warehouseId,
                Long supplierId,
                String docType,
                String series,
                String number,
                LocalDate issueDate,
                String currency,
                BigDecimal exchangeRate,
                Long userId,
                List<PurchaseItemReq> items
        ) {
            this(warehouseId, supplierId, docType, series, number, issueDate, currency, exchangeRate, userId, items, null);
        }
    }

    public record PayablePaymentReq(
            @NotNull(message = "El monto es obligatorio.") @Positive(message = "El monto debe ser mayor a 0.") BigDecimal amount,
            String paymentMethod,
            String referenceCode
    ) {}

    @GetMapping
    public List<Map<String, Object>> listPurchases(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        return purchaseService.listPurchases(branchId, page, size);
    }

    @PostMapping
    public Map<String, Object> registerPurchase(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @Valid @RequestBody CreatePurchaseReq req
    ) {
        return purchaseService.registerPurchase(authUser, req);
    }

    @PostMapping("/{purchaseId}/void")
    public Map<String, Object> voidPurchase(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long purchaseId,
            @RequestBody(required = false) Map<String, Object> body
    ) {
        Long uid = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        String pin = (body != null && body.get("supervisorPin") != null) ? String.valueOf(body.get("supervisorPin")) : "";
        String supUser = (body != null && body.get("supervisorUsername") != null) ? String.valueOf(body.get("supervisorUsername")) : null;
        return purchaseService.voidPurchase(purchaseId, uid, branchId, pin, supUser);
    }

    @GetMapping("/payables")
    public List<Map<String, Object>> listPayables(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size
    ) {
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        return purchaseService.listPayables(branchId, status, page, size);
    }

    @PostMapping("/payables/{payableId}/payments")
    public Map<String, Object> registerPayablePayment(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long payableId,
            @Valid @RequestBody PayablePaymentReq req
    ) {
        Long uid = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        return purchaseService.registerPayablePayment(payableId, req.amount(), req.paymentMethod(), req.referenceCode(), uid, branchId);
    }
}
